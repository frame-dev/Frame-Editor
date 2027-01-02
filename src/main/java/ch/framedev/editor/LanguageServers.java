package ch.framedev.editor;

import ch.framedev.config.Platform;
import ch.framedev.config.PythonInterpreters;
import ch.framedev.config.Runners;
import ch.framedev.config.Yaml;

import org.eclipse.lsp4j.*;
import org.eclipse.lsp4j.jsonrpc.services.JsonNotification;
import org.eclipse.lsp4j.jsonrpc.services.JsonRequest;
import org.eclipse.lsp4j.launch.LSPLauncher;
import org.eclipse.lsp4j.services.LanguageClient;
import org.eclipse.lsp4j.services.LanguageServer;
import org.eclipse.lsp4j.services.TextDocumentService;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.BiFunction;
import java.util.function.Consumer;

import javax.swing.SwingUtilities;

/** Shares one stdio server per workspace and command. All protocol calls run off the EDT. */
public final class LanguageServers implements AutoCloseable {
    private record Key(Path root, List<String> command, String language) {}
    private static String displayServerName(List<String> command) {
        String executable=command.getFirst();
        try {
            String name=Path.of(executable).getFileName().toString();
            int jar=command.indexOf("-jar");
            if((name.equalsIgnoreCase("java")||name.equalsIgnoreCase("java.exe"))&&jar>=0&&jar+1<command.size()){
                String file=Path.of(command.get(jar+1)).getFileName().toString();
                if(file.startsWith("lemminx-")&&file.endsWith(".jar"))return "lemminx";
            }
            return name;
        }catch(RuntimeException invalid){return executable;}
    }

    public record Failure(String server, Path workspace, String detail, boolean retrying, int attempt) {}
    record CompletionReply(List<CompletionItem> items,boolean incomplete) {}
    public enum JavaInspection { FAILED, SUCCEED, WITH_ERROR, CANCELLED, UNKNOWN;
        static JavaInspection decode(com.google.gson.JsonElement result){
            if(result==null || !result.isJsonPrimitive())return UNKNOWN;
            return switch(result.getAsString()){
                case "0","FAILED" -> FAILED;
                case "1","SUCCEED" -> SUCCEED;
                case "2","WITH_ERROR" -> WITH_ERROR;
                case "3","CANCELLED" -> CANCELLED;
                default -> UNKNOWN;
            };
        }
    }
    private volatile Consumer<Failure> failureListener = ignored -> {};
    public void listenFailures(Consumer<Failure> listener) { failureListener = Objects.requireNonNull(listener); }

    private final Map<Key, Session> sessions = new HashMap<>();
    private final Map<Path, CompletableFuture<Void>> closing = new HashMap<>();
    private static final Set<CompletableFuture<Void>> SHUTDOWNS = ConcurrentHashMap.newKeySet();

    public synchronized Document connect(
            Path file, Path root, String language, Map<String, List<String>> commands) {
        String id =
                switch (language.toLowerCase(Locale.ROOT)) {
                    case "golang" -> "go";
                    case "cs" -> "csharp";
                    case "unix" -> "shellscript";
                    default -> language.toLowerCase(Locale.ROOT);
                };
        var command = commands.get(id);
        if (file == null || command == null || command.isEmpty()) return null;
        Path workspace = root != null && file.startsWith(root) ? root : file.getParent();
        if (id.equals("java")) workspace = javaWorkspace(file, workspace);
        if (Set.of("csharp","swift","c","cpp","kotlin","rust","go","dart","zig").contains(id)) workspace = nativeProjectWorkspace(file, workspace, id);
        if (Set.of("c","cpp").contains(id)) command=clangdProjectCommand(command,workspace);
        if (id.equals("python")) workspace = PythonInterpreters.workspace(workspace, file);
        var key = new Key(workspace, List.copyOf(command), id.equals("python") ? id : "");
        return new Document(this,
                sessions.computeIfAbsent(key, k -> new Session(k, event -> failureListener.accept(event),
                        closing.get(k.root()))),
                file.toUri().toString(), id);
    }

    /** Find the actual package/model root; never walk outside an explicitly opened ancestor workspace. */
    static Path nativeProjectWorkspace(Path file, Path workspace, String language) {
        if(language.equals("csharp") && nativeManifest(workspace,language,true))return workspace;
        if(Set.of("c","cpp","kotlin").contains(language)&&nativeManifest(workspace,language,true))return workspace;
        Path parent=file.getParent(), nearest=null;
        for(int depth=0;parent!=null&&depth<32;depth++,parent=parent.getParent()) {
            if(!language.equals("csharp")&&nativeManifest(parent,language,true))return parent;
            if(nearest==null&&nativeManifest(parent,language,false)){nearest=parent;if(language.equals("csharp"))return nearest;}
            if(parent.equals(workspace)&&!workspace.equals(file.getParent()))break;
        }
        return nearest==null?workspace:nearest;
    }
    private static boolean nativeManifest(Path root,String language,boolean preferredOnly) {
        if(root==null||!Files.isDirectory(root))return false;
        if(language.equals("csharp")){
            try(var files=Files.list(root)){
                return files.filter(Files::isRegularFile).anyMatch(p->{String name=p.getFileName().toString().toLowerCase(Locale.ROOT);return name.endsWith(".sln")||name.endsWith(".slnx")||(!preferredOnly&&name.endsWith(".csproj"));});
            }catch(java.io.IOException ignored){return false;}
        }
        List<String> markers=switch(language){
            case "swift" -> List.of("Package.swift");
            case "kotlin" -> preferredOnly?List.of("settings.gradle","settings.gradle.kts"):List.of("pom.xml","build.gradle","build.gradle.kts");
            case "c","cpp" -> preferredOnly?List.of("compile_commands.json","build/frame-editor/compile_commands.json","build/compile_commands.json"):List.of("CMakeLists.txt","Makefile",".clangd");
            case "rust" -> List.of("Cargo.toml");
            case "go" -> preferredOnly?List.of("go.work"):List.of("go.mod");
            case "dart" -> List.of("pubspec.yaml");
            case "zig" -> List.of("build.zig");
            default -> List.of();
        };
        return markers.stream().anyMatch(name->Files.isRegularFile(root.resolve(name)));
    }

    /** Use a known CMake compilation database without overriding a user-supplied clangd argument. */
    static List<String> clangdProjectCommand(List<String> command,Path workspace){
        if(command.stream().anyMatch(arg->arg.startsWith("--compile-commands-dir")||arg.startsWith("-compile-commands-dir")))return command;
        String executable;
        try{executable=Path.of(command.getFirst()).getFileName().toString().toLowerCase(Locale.ROOT);}catch(RuntimeException invalid){return command;}
        if(!Set.of("clangd","clangd.exe").contains(executable)||Files.isRegularFile(workspace.resolve("compile_commands.json")))return command;
        for(String directory:List.of("build/frame-editor","build")){
            Path candidate=workspace.resolve(directory);
            if(Files.isRegularFile(candidate.resolve("compile_commands.json"))){
                var result=new ArrayList<>(command);result.add("--compile-commands-dir="+candidate);return List.copyOf(result);
            }
        }
        return command;
    }
    // Opening a source file directly can leave the explorer inside its package or in another
    // project.
    static Path javaWorkspace(Path file, Path workspace) {
        // Respect an explicitly opened Maven/Gradle project, even with a nested package.
        if (file.startsWith(workspace) && buildRoot(workspace)) return workspace;
        for (Path dir = file.getParent(); dir != null; dir = dir.getParent())
            if (buildRoot(dir)) return dir;
        for (Path dir = file.getParent(); dir != null; dir = dir.getParent()) {
            if (dir.endsWith("src/main/java") || dir.endsWith("src/test/java")) {
                Path project = dir.getParent().getParent().getParent();
                if (project != null && project.getParent() != null && workspace.startsWith(dir))
                    return project;
                break;
            }
        }
        return workspace;
    }

    private static boolean buildRoot(Path directory) {
        return List.of("pom.xml", "build.gradle", "build.gradle.kts", "settings.gradle", "settings.gradle.kts")
                .stream().anyMatch(name -> Files.isRegularFile(directory.resolve(name)));
    }

    static Map<String, Object> javaOptions(String root, String firstFile) {
        // JDT LS uses the first file's package declaration to infer unmanaged source roots.
        var project = Map.of("referencedLibraries", List.of("libs/**/*.jar", "libs/*.jar"));
        var gradle = new LinkedHashMap<String,Object>(); gradle.put("enabled",true);
        boolean gradleApt=GradleAnnotationPolicy.enabled(root);
        if(gradleApt)gradle.put("annotationProcessing",Map.of("enabled",true));
        String gradleHome = Platform.environment("GRADLE_HOME");
        if (gradleHome != null && !gradleHome.isBlank() && Files.isDirectory(Path.of(gradleHome))) gradle.put("home",gradleHome);
        var java =
                Map.of(
                        "import", Map.of("gradle", gradle, "maven", Map.of("enabled", true)),
                        "project", project,
                        "configuration", Map.of("updateBuildConfiguration", "automatic","runtimes",ch.framedev.config.JdkHomes.projectRuntimes()),
                        "completion", Map.of("maxResults", 150),
                        "signatureHelp", Map.of("enabled", true),
                        "autobuild", Map.of("enabled", MavenAnnotationPolicy.enabled(root)||gradleApt));
        return Map.of(
                "workspaceFolders",
                List.of(root),
                "triggerFiles",
                List.of(firstFile),
                "extendedClientCapabilities", Map.of("classFileContentsSupport", true),
                "settings",
                Map.of("java", java));
    }

    public static Optional<Path> findJdtHome() {
        String configured = Platform.environment("FRAME_JDTLS_HOME");
        if (configured != null && !configured.isBlank()) {
            Path home = Path.of(configured);
            if (Files.isDirectory(home.resolve("plugins"))) return Optional.of(home);
        }
        if (Files.isDirectory(BundledJdt.home().resolve("plugins"))) return Optional.of(BundledJdt.home());
        Path installed = Yaml.HOME.resolveSibling("tools").resolve("jdtls");
        if (Files.isDirectory(installed.resolve("plugins"))) return Optional.of(installed);
        // Reuse an already installed Java extension's server, never modify its configuration.
        for (String folder : List.of(".vscode/extensions", ".vscode-insiders/extensions")) {
            Path extensions = Path.of(System.getProperty("user.home")).resolve(folder);
            if (!Files.isDirectory(extensions)) continue;
            try (var dirs = Files.list(extensions)) {
                var found = dirs.filter(p -> p.getFileName().toString().startsWith("redhat.java-"))
                        .sorted(Comparator.reverseOrder()).map(p -> p.resolve("server"))
                        .filter(p -> Files.isDirectory(p.resolve("plugins"))).findFirst();
                if (found.isPresent()) return found;
            } catch (java.io.IOException ignored) {}
        }
        return Optional.empty();
    }

    static List<String> bundledJdtCommand(Path home, Path cache, String os) throws java.io.IOException {
        String config = os.startsWith("Windows") ? "config_win" : os.startsWith("Mac") ? "config_mac" : "config_linux";
        String arch = System.getProperty("os.arch", "");
        if (!os.startsWith("Windows") && (arch.equals("aarch64") || arch.equals("arm64")) && Files.isDirectory(home.resolve(config+"_arm"))) config += "_arm";
        Path launcher;
        try (var plugins = Files.list(home.resolve("plugins"))) {
            launcher = plugins.filter(p -> p.getFileName().toString().matches("org\\.eclipse\\.equinox\\.launcher(?:_.*)?\\.jar"))
                    .filter(Files::isRegularFile).sorted(Comparator.reverseOrder()).findFirst()
                    .orElseThrow(() -> new java.io.IOException("JDT LS launcher not found. Reinstall in Language server manager."));
        }
        Path platformConfig = home.resolve(config);
        if (!Files.isDirectory(platformConfig)) throw new java.io.IOException("JDT LS has no " + config);
        return List.of("java", "-Declipse.application=org.eclipse.jdt.ls.core.id1",
                "-Dosgi.bundles.defaultStartLevel=4", "-Declipse.product=org.eclipse.jdt.ls.core.product",
                "-Djava.import.generatesMetadataFilesAtProjectRoot=false", "-Xmx1G",
                "-Dosgi.checkConfiguration=true", "-Dosgi.sharedConfiguration.area=" + platformConfig,
                "-Dosgi.sharedConfiguration.area.readOnly=true", "-Dosgi.configuration.cascaded=true",
                "--add-modules=ALL-SYSTEM", "--add-opens", "java.base/java.util=ALL-UNNAMED",
                "--add-opens", "java.base/java.lang=ALL-UNNAMED", "-jar", launcher.toString(),
                "-configuration", cache.resolve("configuration").toString(), "-data", cache.resolve("workspace").toString());
    }

    private static final Set<String> BUILD_FILES = Set.of("pom.xml", "build.gradle", "build.gradle.kts",
            "settings.gradle", "settings.gradle.kts", "gradle.properties", "libs.versions.toml");

    /** Notify all active language servers of on-disk changes, including dependency manifests. */
    public synchronized void fileSaved(Path file) {
        if (file == null) return;
        Path normalized = file.toAbsolutePath().normalize();
        sessions.values().stream().filter(s -> normalized.startsWith(s.key.root()))
                .forEach(s -> s.refresh(List.of(normalized)));
    }

    public synchronized void refreshProject(Path root) {
        Path normalized = root.toAbsolutePath().normalize();
        sessions.values().stream().filter(s -> normalized.startsWith(s.key.root()) || s.key.root().startsWith(normalized))
                .forEach(s -> s.refresh(BUILD_FILES.stream().map(normalized::resolve).filter(Files::isRegularFile).toList()));
    }

    @Override
    public synchronized void close() {
        var old = List.copyOf(sessions.values());
        sessions.clear();
        old.forEach(this::retireSession);
    }

    /** Stop unused language servers, rather than retain every process until the project closes. */
    private synchronized void release(Session session) {
        if (!session.attached.isEmpty() || !sessions.remove(session.key, session)) return;
        retireSession(session);
    }

    private void retireSession(Session session) {
        Path root = session.key.root();
        var barrier = closing.merge(root, session.close(), CompletableFuture::allOf);
        barrier.whenComplete((value,error) -> {
            if (error == null) synchronized (LanguageServers.this) { closing.remove(root, barrier); }
        });
    }

    static Path indexCache(Path cacheRoot, Path workspace) {
        var id = UUID.nameUUIDFromBytes(workspace.toString().getBytes(StandardCharsets.UTF_8));
        return cacheRoot.resolve(id.toString());
    }

    static void clearIndexCache(Path cacheRoot, Path workspace) throws java.io.IOException {
        Path cache = indexCache(cacheRoot.toAbsolutePath().normalize(), workspace);
        if (!cache.getParent().equals(cacheRoot.toAbsolutePath().normalize()))
            throw new java.io.IOException("Invalid workspace cache location");
        if (!Files.exists(cache, LinkOption.NOFOLLOW_LINKS)) return;
        // Do not follow symbolic links or remove any unrelated cache or project file.
        try (var entries = Files.walk(cache)) {
            for (Path path : entries.sorted(Comparator.reverseOrder()).toList()) Files.deleteIfExists(path);
        }
    }

    /** Close all connections; remove only Frame-owned indexes related to the selected root. */
    public synchronized CompletableFuture<Void> cleanWorkspace(Path root) {
        Path selected = root.toAbsolutePath().normalize();
        var workspaces = new LinkedHashSet<Path>();
        workspaces.add(selected);
        for (Key key : sessions.keySet())
            if (key.root().startsWith(selected) || selected.startsWith(key.root())) workspaces.add(key.root());
        close();
        return CompletableFuture.runAsync(() -> {
            try {
                awaitShutdowns();
                for (Path workspace : workspaces) {
                    clearIndexCache(Yaml.HOME.resolveSibling("jdtls-cache"), workspace);
                    clearIndexCache(Yaml.HOME.resolveSibling("php-index-cache"), workspace);
                }
            } catch (Exception ex) { throw new CompletionException(ex); }
        });
    }

    /** Await asynchronous server shutdown before deleting workspace files (e.g. test fixtures). */
    public static void awaitShutdowns() throws Exception {
        CompletableFuture.allOf(SHUTDOWNS.toArray(CompletableFuture[]::new)).get(20, TimeUnit.SECONDS);
    }

    /** Read-only palette eligibility based on the current transport's advertised server support. */
    public enum SemanticOperation { DEFINITION, DECLARATION, TYPE_DEFINITION, IMPLEMENTATION, REFERENCES, RENAME, CODE_ACTION, COMPLETION, DOCUMENT_SYMBOLS, WORKSPACE_SYMBOLS, FORMATTING }
    private static boolean advertised(org.eclipse.lsp4j.jsonrpc.messages.Either<Boolean,?> capability){
        return capability!=null&&(capability.isRight()?capability.getRight()!=null:Boolean.TRUE.equals(capability.getLeft()));
    }
    static Set<SemanticOperation> advertisedOperations(ServerCapabilities caps){
        var result=EnumSet.noneOf(SemanticOperation.class);
        if(advertised(caps.getDefinitionProvider()))result.add(SemanticOperation.DEFINITION);
        if(advertised(caps.getDeclarationProvider()))result.add(SemanticOperation.DECLARATION);
        if(advertised(caps.getTypeDefinitionProvider()))result.add(SemanticOperation.TYPE_DEFINITION);
        if(advertised(caps.getImplementationProvider()))result.add(SemanticOperation.IMPLEMENTATION);
        if(advertised(caps.getReferencesProvider()))result.add(SemanticOperation.REFERENCES);
        if(advertised(caps.getRenameProvider()))result.add(SemanticOperation.RENAME);
        if(advertised(caps.getCodeActionProvider()))result.add(SemanticOperation.CODE_ACTION);
        if(caps.getCompletionProvider()!=null)result.add(SemanticOperation.COMPLETION);
        if(advertised(caps.getDocumentSymbolProvider()))result.add(SemanticOperation.DOCUMENT_SYMBOLS);
        if(advertised(caps.getWorkspaceSymbolProvider()))result.add(SemanticOperation.WORKSPACE_SYMBOLS);
        if(advertised(caps.getDocumentFormattingProvider()))result.add(SemanticOperation.FORMATTING);
        return Set.copyOf(result);
    }

    public static final class Document implements AutoCloseable {
        private final LanguageServers owner;
        private final Session session;
        private final String uri, language;
        private final Path path;
        private volatile int generation, version;
        private volatile long transportGeneration = -1;
        private volatile long observedDiagnosticGeneration=-1;
        private volatile int observedDiagnosticVersion=-1;
        private Position end;
        private volatile String snapshot;
        private volatile String latestText;
        private volatile boolean closed;
        private volatile Consumer<List<Diagnostic>> diagnostics;
        private volatile Consumer<String> progressListener;
        private final Set<CompletableFuture<?>> pending = ConcurrentHashMap.newKeySet();
        private final java.util.concurrent.atomic.AtomicBoolean syncQueued = new java.util.concurrent.atomic.AtomicBoolean();
        private CompletableFuture<?> completion;

        private Document(LanguageServers owner, Session session, String uri, String language) {
            this.owner = owner;
            this.session = session;
            this.uri = uri;
            this.language = language;
            path = Path.of(java.net.URI.create(uri));
            session.attached.add(this);
        }

        public int documentVersion() { return transportGeneration == connectionGeneration() ? version : -1; }
        /** A debounce may still be armed after another command already sent the latest buffer. */
        public boolean diagnosticsMatch(String editorText) {
            return !closed && documentVersion()>0 && Objects.equals(snapshot,editorText) && Objects.equals(snapshot,latestText);
        }
        public long connectionGeneration() {
            var current = session.connection;
            return current == null || !current.ready ? -1 : current.generation;
        }
        public boolean available() { return !closed && !session.stopped; }
        public boolean supports(SemanticOperation operation){
            var connection=session.connection;
            return available()&&connection!=null&&connection.ready&&connection.semanticOperations.contains(operation);
        }
        /** The current transport's immutable, explicitly advertised initialization capabilities. */
        public Set<SemanticOperation> advertisedOperations(){
            var connection=session.connection;
            return available()&&connection!=null&&connection.ready?connection.semanticOperations:Set.of();
        }
        /** Additional initialize capabilities reported separately from the public extension command contract. */
        public Set<String> additionalAdvertisedCapabilities(){var c=session.connection;return available()&&c!=null&&c.ready?c.additionalCapabilities:Set.of();}
        /** A push diagnostic notification (possibly empty) was accepted for this exact current version. */
        public boolean diagnosticsObserved(String text){
            return observedDiagnosticGeneration==connectionGeneration()&&observedDiagnosticVersion==documentVersion()&&diagnosticsMatch(text);
        }
        boolean smartCompletionContexts(){return session.jdt();}
        Set<String> completionTriggers(){
            var connection=session.connection;
            return connection!=null&&connection.ready?connection.completionTriggers:Set.of();
        }
        public boolean supportsCodeActionResolve(){
            var connection=session.connection;
            return connection!=null && connection.ready && connection.resolveCodeActions;
        }
        public String progress() { return session.progressState; }
        public String serverName() {
            return displayServerName(session.key.command());
        }
        public void listenProgress(Consumer<String> listener) { progressListener = listener; listener.accept(progress()); }

        public void saved(String text) {
            query(text, (service, id) -> {
                service.didSave(new DidSaveTextDocumentParams(id, text));
                return CompletableFuture.completedFuture(null);
            });
        }

        public void listen(Consumer<List<Diagnostic>> listener) { diagnostics = listener; }

        /** All calls (including transport writes) happen on the session queue. */
        private void sendText(Connection connection, String text) {
            if (closed || !session.isCurrent(connection) || text == null) return;
            if (transportGeneration != connection.generation) {
                transportGeneration = connection.generation;
                version = 0;
                snapshot = null;
                end = null;
            }
            if (text.equals(snapshot)) return;
            var service = connection.server.getTextDocumentService();
            if (version == 0) {
                session.open.put(path, this);
                if ("java".equals(language)) try { session.removeClosedProblems(path.toRealPath()); } catch (java.io.IOException | SecurityException ignored) {}
                ++version;
                snapshot = text;
                service.didOpen(new DidOpenTextDocumentParams(new TextDocumentItem(uri, language, version, text)));
            } else {
                var change = new TextDocumentContentChangeEvent(text);
                if (connection.incremental) change.setRange(new Range(new Position(0, 0), end));
                ++version;
                snapshot = text;
                service.didChange(new DidChangeTextDocumentParams(new VersionedTextDocumentIdentifier(uri, version), List.of(change)));
            }
            end = new Position((int) text.chars().filter(c -> c == '\n').count(),
                    text.length() - text.lastIndexOf('\n') - 1);
        }

        public <T> CompletableFuture<T> query(String text,
                BiFunction<TextDocumentService, TextDocumentIdentifier, CompletableFuture<T>> request) {
            return query(text,request,15);
        }

        public <T> CompletableFuture<T> query(String text,
                BiFunction<TextDocumentService,TextDocumentIdentifier,CompletableFuture<T>> request,
                long timeoutSeconds) {
            latestText = text;
            var result = new CompletableFuture<T>();
            if (closed || !session.track(result)) return CompletableFuture.failedFuture(session.unavailable());
            pending.add(result);
            result.whenComplete((value,error) -> pending.remove(result));
            if (!session.execute(() -> {
                if (result.isDone() || closed) { result.cancel(false); return; }
                try {
                    Connection connection = session.ready(uri);
                    if (connection == null || closed || !session.isCurrent(connection))
                        throw session.unavailable();
                    if (result.isDone()) return;
                    sendText(connection, text);
                    if (!session.isCurrent(connection) || result.isDone()) return;
                    CompletableFuture<T> wire = request.apply(connection.server.getTextDocumentService(), new TextDocumentIdentifier(uri));
                    // Cancel transport requests only on the worker queue; cancellation can write to the pipe.
                    result.whenComplete((value,error) -> {
                        if (error != null && !wire.isDone())
                            session.execute(() -> { if (session.isCurrent(connection)) wire.cancel(true); });
                    });
                    ScheduledFuture<?> timeout = session.changes.schedule(() ->
                            result.completeExceptionally(new TimeoutException("Language server request timed out")),
                            timeoutSeconds, TimeUnit.SECONDS);
                    result.whenComplete((value,error) -> timeout.cancel(false));
                    wire.whenComplete((value,error) -> {
                        if (!session.isCurrent(connection) || closed)
                            result.completeExceptionally(session.unavailable());
                        else if (error != null) result.completeExceptionally(error);
                        else result.complete(value);
                    });
                } catch (Exception ex) { result.completeExceptionally(ex); }
            })) result.completeExceptionally(session.unavailable());
            return result.orTimeout(Math.max(48,timeoutSeconds+35), TimeUnit.SECONDS);
        }

        /** Prepare/validate renames when the server advertises support, then request the semantic edit. */
        public CompletableFuture<WorkspaceEdit> rename(String text, Position position, String newName) {
            return rename(text, position, newName, ignored -> {});
        }

        public CompletableFuture<WorkspaceEdit> rename(String text, Position position, String newName,
                java.util.function.LongConsumer onSend) {
            return query(text, (service, id) -> {
                var connection = session.connection;
                onSend.accept(connectionGeneration());
                if (connection == null || !connection.prepareRename)
                    return service.rename(new RenameParams(id, position, newName));
                return service.prepareRename(new PrepareRenameParams(id, position)).thenCompose(prepared -> {
                    if (prepared == null || !session.isCurrent(connection))
                        return CompletableFuture.failedFuture(new IllegalArgumentException("Selected symbol cannot be renamed"));
                    return service.rename(new RenameParams(id, position, newName));
                });
            }, 45);
        }

        // Retain only the latest pending edit while a server imports or restarts.
        public void sync(String text) {
            latestText = text;
            if (!available() || !syncQueued.compareAndSet(false, true)) return;
            if (!session.execute(() -> {
                syncQueued.set(false);
                if (!available()) return;
                try {
                    var connection = session.ready(uri);
                    if (connection != null) sendText(connection, latestText);
                } catch (Exception ignored) { /* the next retry replays latestText */ }
            })) syncQueued.set(false);
        }

        public void request(String text, Position position, Consumer<List<CompletionItem>> display) {
            request(text, position, display, error -> {});
        }

        /** Query the real workspace index for this document's server; null means unavailable. */
        public CompletableFuture<org.eclipse.lsp4j.jsonrpc.messages.Either<List<? extends SymbolInformation>,List<? extends WorkspaceSymbol>>> workspaceSymbols(String text,String name) {
            return query(text,(service,id)->{
                var connection=session.connection;
                if(connection==null||!connection.workspaceSymbols)return CompletableFuture.completedFuture(null);
                return connection.server.getWorkspaceService().symbol(new WorkspaceSymbolParams(name));
            },12);
        }
        private record LevelSnapshot(long generation,String level){}
        private volatile LevelSnapshot lastJavaLevel;
        public String knownJavaProjectLevel(){
            var previous=lastJavaLevel;long generation=connectionGeneration();return generation>=0&&previous!=null&&previous.generation()==generation?previous.level():"";
        }
        /** Read the actual project compliance from the fixed JDT settings command. */
        public CompletableFuture<String> javaProjectLevel(String text){
            if(!session.jdt())return CompletableFuture.completedFuture("");
            String option="org.eclipse.jdt.core.compiler.compliance";
            return query(text,(service,id)->session.connection.server.getWorkspaceService().executeCommand(
                    new ExecuteCommandParams("java.project.getSettings",List.of(id.getUri(),List.of(option)))),15).thenApply(value->{
                try{var result=new com.google.gson.Gson().toJsonTree(value).getAsJsonObject().get(option);
                    String level=result==null?"":result.getAsString();if(!level.matches("[0-9]+(\\.[0-9]+)?"))return "";
                    long generation=connectionGeneration();if(generation>=0)lastJavaLevel=new LevelSnapshot(generation,level);return level;
                }catch(RuntimeException invalid){return "";}
            });
        }
        /** Request an incremental Java workspace build explicitly, not on every keystroke. */
        public CompletableFuture<JavaInspection> inspectJavaWorkspace(String text) {
            if (!"java".equals(language) || !session.jdt())
                return CompletableFuture.failedFuture(new IllegalStateException("JDT LS required"));
            return query(text, (service,id) -> session.inspectJava(session.connection), 90).thenApply(JavaInspection::decode);
        }

        /** Latest server-reported diagnostics for files not open in the editor. */
        public Map<Path,List<Diagnostic>> workspaceProblems() {
            return "java".equals(language) && !closed ? session.workspaceProblems() : Map.of();
        }
        public Path workspaceRoot() { return session.key.root(); }
        public boolean workspaceProblemsTruncated() { return "java".equals(language) && !closed && session.workspaceProblemsTruncated(); }

        public CompletableFuture<String> classFileContents(String uri) {
            if (!"jdt".equals(java.net.URI.create(uri).getScheme()) || closed || latestText == null)
                return CompletableFuture.failedFuture(new IllegalArgumentException("External Java source unavailable"));
            return query(latestText, (service,id) ->
                    session.connection.endpoint.request("java/classFileContents", new TextDocumentIdentifier(uri)), 30)
                    .handleAsync((value,error) -> {
                        String content = value instanceof String string ? string : value instanceof com.google.gson.JsonPrimitive primitive
                                ? primitive.getAsString() : value == null ? "" : value.toString();
                        if (error == null && !content.isBlank() && !content.toLowerCase(Locale.ROOT).contains("source not found")
                                && (content.contains("class ") || content.contains("interface ") || content.contains("enum "))) return content;
                        try {
                            String fallback = JavaLibrarySource.read(uri,session.key.root());
                            return fallback.isBlank() ? content : fallback;
                        } catch (java.io.IOException ignored) { return content; }
                    });
        }

        public synchronized void cancelCompletion() {
            generation++;
            if (completion != null) { completion.cancel(false); completion = null; }
        }

        public synchronized void request(String text, Position position, Consumer<List<CompletionItem>> display, Consumer<Throwable> failure) {
            request(text, position, false, display, failure);
        }

        synchronized void request(String text, Position position, boolean explicit,
                Consumer<List<CompletionItem>> display, Consumer<Throwable> failure) {
            requestDetailed(text,position,explicit?new CompletionContext(CompletionTriggerKind.Invoked):null,reply->display.accept(reply.items()),failure);
        }

        synchronized void requestDetailed(String text,Position position,CompletionContext context,
                Consumer<CompletionReply> display,Consumer<Throwable> failure){
            cancelCompletion();
            int ticket = generation;
            var epoch = new java.util.concurrent.atomic.AtomicLong(-1);
            var requested = query(text, (service, id) -> {
                var current = session.connection;
                if (current == null) return CompletableFuture.failedFuture(session.unavailable());
                epoch.set(current.generation);
                if(!current.semanticOperations.contains(SemanticOperation.COMPLETION))return CompletableFuture.completedFuture(null);
                var params = new CompletionParams(id, position);
                if(context!=null)params.setContext(context);
                return service.completion(params);
            });
            completion = requested;
            requested.whenCompleteAsync((result, error) -> {
                if (ticket != generation || closed) return;
                if (error != null) { failure.accept(error); return; }
                if (epoch.get() != connectionGeneration()) return;
                if (result == null) { display.accept(new CompletionReply(List.of(),false)); return; }
                var list=result.isRight()?result.getRight():null;
                var items=result.isLeft()?result.getLeft():list==null?null:list.getItems();
                display.accept(new CompletionReply(items==null?List.of():items,list!=null&&list.isIncomplete()));
            }, SwingUtilities::invokeLater);
        }

        private synchronized boolean dispose() {
            if (closed) return false;
            closed = true;
            diagnostics = null;
            progressListener = null;
            latestText = null;
            cancelCompletion();
            pending.forEach(result -> result.cancel(false));
            pending.clear();
            return true;
        }

        @Override
        public void close() {
            if (!dispose()) return;
            session.attached.remove(this);
            session.execute(() -> {
                var connection = session.connection;
                if (session.open.remove(path, this) && connection != null && connection.ready
                        && transportGeneration == connection.generation)
                    connection.server.getTextDocumentService().didClose(new DidCloseTextDocumentParams(new TextDocumentIdentifier(uri)));
                snapshot = null;
                end = null;
            });
            owner.release(session);
        }
    }


    public interface JavaServer extends LanguageServer {
        @JsonRequest("java/buildWorkspace")
        CompletableFuture<com.google.gson.JsonElement> buildWorkspace(boolean force);
    }

    public interface Client extends LanguageClient {
        @JsonNotification("language/status")
        default void javaStatus(Object message) {}

        // JDT LS and Intelephense send advisory UI/indexing events in addition to standard LSP.
        @JsonNotification("language/eventNotification")
        default void javaEvent(Object message) {}
        @JsonNotification("indexingStarted")
        default void indexingStarted(Object message) {}
        @JsonNotification("indexingEnded")
        default void indexingEnded(Object message) {}

        @JsonNotification("$/typescriptVersion")
        default void typescriptVersion(Object message) {}
    }

    /** One transport generation. A killed child can never signal a newer transport. */
    private static final class Connection {
        final long generation;
        final Process process;
        final long started = System.nanoTime();
        final ExecutorService rpc = Executors.newVirtualThreadPerTaskExecutor();
        final CompletableFuture<Void> dead = new CompletableFuture<>();
        final Set<ProcessHandle> knownChildren = ConcurrentHashMap.newKeySet();
        volatile LanguageServer server;
        volatile org.eclipse.lsp4j.jsonrpc.Endpoint endpoint;
        volatile Future<?> listening;
        volatile boolean ready;
        boolean incremental, prepareRename, workspaceSymbols, resolveCodeActions;
        Set<String> completionTriggers=Set.of();
        Set<SemanticOperation> semanticOperations=Set.of();
        Set<String> additionalCapabilities=Set.of();

        Connection(long generation, Process process) {
            this.generation = generation;
            this.process = process;
        }
    }

    /** Scope every notification to the child that emitted it. */
    // Older language servers still consume rootUri even when workspaceFolders is present.
    @SuppressWarnings("deprecation")
    private static void legacyRootUri(InitializeParams params, String root) {
        params.setRootUri(root);
    }

    private record ClientRelay(Session owner, Connection connection) implements Client {
        private boolean current() { return owner.isCurrent(connection); }
        @Override public void publishDiagnostics(PublishDiagnosticsParams value) {
            if (current()) owner.publishDiagnostics(connection, value);
        }
        @Override public void notifyProgress(ProgressParams value) { synchronized(owner) { if (current()) owner.notifyProgress(value); } }
        @Override public void javaStatus(Object value) { synchronized(owner) { if (current()) owner.javaStatus(value); } }
        @Override public void javaEvent(Object value) { synchronized(owner) { if(current()) owner.javaEvent(value); } }
        @Override public void indexingStarted(Object value) { synchronized(owner) { if (current()) owner.indexingStarted(value); } }
        @Override public void indexingEnded(Object value) { synchronized(owner) { if (current()) owner.indexingEnded(value); } }
        @Override public void telemetryEvent(Object value) {}
        @Override public void logMessage(MessageParams value) {}
        @Override public void showMessage(MessageParams value) {}
        @Override public CompletableFuture<MessageActionItem> showMessageRequest(ShowMessageRequestParams value) {
            return CompletableFuture.completedFuture(null);
        }
        @Override public CompletableFuture<Void> createProgress(WorkDoneProgressCreateParams value) {
            return CompletableFuture.completedFuture(null);
        }
        @Override public CompletableFuture<List<Object>> configuration(ConfigurationParams value) {
            return owner.configuration(value);
        }
    }

    private static ScheduledThreadPoolExecutor scheduler() {
        var executor = new ScheduledThreadPoolExecutor(1, Thread.ofVirtual().factory());
        executor.setRemoveOnCancelPolicy(true);
        return executor;
    }

    private static final class Session implements Client {
        private volatile PythonInterpreters.Selection python;
        final ExecutorService queue =
                Executors.newSingleThreadExecutor(Thread.ofVirtual().factory());
        final Map<Path, Document> open = new ConcurrentHashMap<>();
        // Bound closed-file markers per session; the live open-buffer diagnostics are separate.
        private final Map<Path,List<Diagnostic>> closedProblems = new LinkedHashMap<>();
        private Map<Path,List<Diagnostic>> closedSnapshot=Map.of();
        private int closedProblemCount;
        private boolean closedProblemLimit;
        private long javaChangeSequence, inspectedJavaSequence;
        final Set<Document> attached = ConcurrentHashMap.newKeySet();
        final Map<Object, String> jobs = new ConcurrentHashMap<>();
        volatile String progressState = "Starting language server";
        final Key key;
        volatile boolean stopped;
        volatile boolean explicitlyClosed;
        volatile Connection connection;
        private long nextGeneration;
        private int failures;
        private long restartAfter;
        private ScheduledFuture<?> restart;
        private volatile CompletableFuture<Void> retired = CompletableFuture.completedFuture(null);
        private CompletableFuture<Void> closeCompletion;
        private final Consumer<Failure> failureListener;
        private final Set<CompletableFuture<?>> pending = ConcurrentHashMap.newKeySet();
        private volatile WorkspaceWatcher watcher;
        private final ScheduledExecutorService changes = scheduler();
        private final Map<Path, FileChangeType> pendingChanges = new LinkedHashMap<>();
        private ScheduledFuture<?> flush;

        Session(Key key, Consumer<Failure> listener, CompletableFuture<Void> previousShutdown) {
            this.key = key;
            failureListener = listener;
            if (previousShutdown != null) retired = previousShutdown;
        }

        boolean isCurrent(Connection value) { return !stopped && value != null && connection == value; }
        boolean jdt() { return key.command().getFirst().toLowerCase(Locale.ROOT).matches(".*jdtls(\\.(bat|cmd|exe))?"); }

        synchronized Map<Path,List<Diagnostic>> workspaceProblems() {
            if(stopped)return Map.of();
            if(closedSnapshot==null)closedSnapshot=Map.copyOf(closedProblems);
            return closedSnapshot;
        }
        synchronized boolean workspaceProblemsTruncated() { return closedProblemLimit && !stopped; }
        synchronized void removeClosedProblems(Path path) {
            var previous=closedProblems.remove(path);
            if(previous!=null){closedProblemCount-=previous.size();closedSnapshot=null;}
        }
        synchronized void clearClosedProblems() {
            closedProblems.clear();closedSnapshot=Map.of();closedProblemCount=0;closedProblemLimit=false;
        }
        void reportClosedProblems(Connection active, Path path, PublishDiagnosticsParams params) {
            if (!jdt() || params.getVersion()!=null || !path.toString().toLowerCase(Locale.ROOT).endsWith(".java")) return;
            final Path real;
            try {
                real=path.toRealPath();
                Path root=key.root().toRealPath();
                if(!real.startsWith(root) || !Files.isRegularFile(real))return;
                for(Path part:root.relativize(real)) if(WorkspaceWatcher.excluded(part)) return;
            }catch(java.io.IOException | SecurityException ignored){return;}
            var values=params.getDiagnostics().stream().filter(d->d!=null && d.getMessage()!=null
                    && d.getRange()!=null && d.getRange().getStart()!=null && d.getRange().getEnd()!=null).limit(5000).toList();
            synchronized(this){
                if(!isCurrent(active) || open.containsKey(path) || open.containsKey(real) || openDocument(real)!=null) return;
                removeClosedProblems(real);
                if(values.isEmpty())return;
                if(params.getDiagnostics().size()>5000)closedProblemLimit=true;
                if(closedProblems.size()>=1000 || closedProblemCount+values.size()>10000){closedProblemLimit=true;return;}
                closedProblems.put(real,values);closedProblemCount+=values.size();closedSnapshot=null;
            }
        }

        synchronized boolean track(CompletableFuture<?> result) {
            if (stopped) return false;
            pending.add(result);
            result.whenComplete((v,e) -> pending.remove(result));
            return true;
        }

        boolean execute(Runnable work) {
            try { queue.execute(work); return true; }
            catch (RejectedExecutionException closed) { return false; }
        }

        IllegalStateException unavailable() {
            return new IllegalStateException(stopped ? "Language server unavailable; reconnect in the Language server manager."
                    : "Language server is reconnecting or unavailable; retry shortly.");
        }

        void refresh(List<Path> buildFiles) {
            buildFiles.forEach(file -> changed(file, FileChangeType.Changed));
        }

        private synchronized void changed(Path file, FileChangeType kind) {
            if (stopped || changes.isShutdown() || WorkspaceWatcher.excluded(file)) return;
            if(jdt() && (BUILD_FILES.contains(file.getFileName().toString()) || file.toString().toLowerCase(Locale.ROOT).endsWith(".java")))
                javaChangeSequence++;
            if(BUILD_FILES.contains(file.getFileName().toString()))clearClosedProblems();
            else if(file.toString().toLowerCase(Locale.ROOT).endsWith(".java")){
                removeClosedProblems(file.toAbsolutePath().normalize());
                try{removeClosedProblems(file.toRealPath());}catch(java.io.IOException|SecurityException ignored){}
            }
            pendingChanges.merge(file, kind, (old, next) ->
                    old == FileChangeType.Created && next == FileChangeType.Changed ? old : next);
            // One bounded batch instead of rescanning on every change. Continuous edits
            // cannot postpone the batch indefinitely.
            if (flush == null || flush.isDone())
                flush = changes.schedule(this::flushChanges, 400, TimeUnit.MILLISECONDS);
        }

        CompletableFuture<com.google.gson.JsonElement> inspectJava(Connection active) {
            var result=new CompletableFuture<com.google.gson.JsonElement>();
            final int retries;
            synchronized(this){
                retries=javaChangeSequence!=inspectedJavaSequence?2:0;
                inspectedJavaSequence=javaChangeSequence;
            }
            inspectJavaAttempt(active,result,retries);
            return result;
        }

        private void inspectJavaAttempt(Connection active,CompletableFuture<com.google.gson.JsonElement> result,int retries){
            if(result.isDone())return;
            if(!isCurrent(active)){result.completeExceptionally(unavailable());return;}
            deliverPendingChanges();
            var wire=((JavaServer)active.server).buildWorkspace(false);
            result.whenComplete((v,error)->{
                if(error!=null&&!wire.isDone())execute(()->{if(isCurrent(active))wire.cancel(true);});
            });
            wire.whenComplete((value,error)->{
                if(result.isDone())return;
                if(error!=null){result.completeExceptionally(error);return;}
                if(!isCurrent(active)){result.completeExceptionally(unavailable());return;}
                // JDT handles watched file notifications on a separate asynchronous
                // event thread. Only a recent change plus WITH_ERROR justifies a
                // bounded incremental recheck, never a clean build or endless loop.
                if(retries>0 && JavaInspection.decode(value)==JavaInspection.WITH_ERROR){
                    try{
                        var later=changes.schedule(()->{
                            if(!execute(()->inspectJavaAttempt(active,result,retries-1)))
                                result.completeExceptionally(unavailable());
                        },retries==2?300:800,TimeUnit.MILLISECONDS);
                        result.whenComplete((v,e)->later.cancel(false));
                    }catch(RejectedExecutionException closed){result.completeExceptionally(unavailable());}
                }else result.complete(value);
            });
        }

        private void flushChanges() {
            // Drain on the transport queue, so an explicit inspection cannot overtake
            // file events the scheduler has extracted but not yet delivered.
            execute(this::deliverPendingChanges);
        }

        private void deliverPendingChanges() {
            final Map<Path, FileChangeType> batch;
            synchronized (this) {
                batch = Map.copyOf(pendingChanges);
                pendingChanges.clear();
                if(flush!=null)flush.cancel(false);
                flush = null;
            }
            if (batch.isEmpty() || stopped) return;
            var active = connection;
            if (!isCurrent(active) || !active.ready) return;
            var files = batch.entrySet().stream()
                    .map(entry -> new FileEvent(entry.getKey().toUri().toString(), entry.getValue())).toList();
            active.server.getWorkspaceService().didChangeWatchedFiles(new DidChangeWatchedFilesParams(files));
            var descriptors = batch.keySet().stream().filter(p -> BUILD_FILES.contains(p.getFileName().toString())).toList();
            if (!jdt() || descriptors.isEmpty()) return;
            var identifiers = new LinkedHashSet<TextDocumentIdentifier>();
            for (Document doc : open.values())
                if ("java".equals(doc.language)) identifiers.add(new TextDocumentIdentifier(doc.uri));
            for (Path file : descriptors) identifiers.add(new TextDocumentIdentifier(file.toUri().toString()));
            if (!identifiers.isEmpty()) {
                state("Refreshing Java project");
                active.endpoint.notify("java/projectConfigurationsUpdate", Map.of("identifiers", List.copyOf(identifiers)));
            }
        }

        void state(String next) {
            if (next == null || next.isBlank() || next.equals(progressState)) return;
            progressState = next;
            SwingUtilities.invokeLater(() -> {
                for (Document doc : attached)
                    if (!doc.closed && doc.progressListener != null) doc.progressListener.accept(progressState);
            });
        }

        @Override public CompletableFuture<Void> createProgress(WorkDoneProgressCreateParams params) {
            return CompletableFuture.completedFuture(null);
        }

        @Override public void notifyProgress(ProgressParams params) {
            if (params.getValue() == null || !params.getValue().isLeft()) return;
            Object token = params.getToken();
            var value = params.getValue().getLeft();
            if (value instanceof WorkDoneProgressBegin begin) {
                String title = Objects.toString(begin.getTitle(), "Working");
                jobs.put(token, title);
                state(title + (begin.getPercentage() == null ? "" : " " + begin.getPercentage() + "%"));
            } else if (value instanceof WorkDoneProgressReport report) {
                String title = jobs.getOrDefault(token, "Working");
                state(title + (report.getPercentage() == null ? "" : " " + report.getPercentage() + "%"));
            } else if (value instanceof WorkDoneProgressEnd) {
                jobs.remove(token);
                state(jobs.isEmpty() ? "Ready" : jobs.values().iterator().next());
            }
        }

        @Override public void javaStatus(Object message) {
            try {
                var value = new com.google.gson.Gson().toJsonTree(message).getAsJsonObject();
                String type = value.has("type") ? value.get("type").getAsString() : "";
                String detail = value.has("message") ? value.get("message").getAsString() : "";
                switch (type.toLowerCase(Locale.ROOT)) {
                    case "serviceready", "ready", "started" -> state("Ready");
                    case "starting", "progress" -> state(detail.isBlank() ? "Indexing project" : detail);
                    case "error" -> state("Error: " + detail);
                    default -> { if (detail.toLowerCase(Locale.ROOT).contains("index")) state(detail); }
                }
            } catch (RuntimeException ignored) {}
        }
        @Override public void indexingStarted(Object message) { state("Indexing project"); }
        @Override public void indexingEnded(Object message) { state("Ready"); }

        private Connection ready(String firstFile) {
            if (stopped || attached.isEmpty()) return null;
            var existing = connection;
            if (existing != null) {
                if (existing.ready && existing.process.isAlive()) return existing;
                if (!existing.process.isAlive()) lost(existing, "Process exited");
                return null;
            }
            if (System.nanoTime() < restartAfter) return null;
            Connection active = null;
            try {
                // A previous process must release workspace locks before a new one starts.
                retired.get(12, TimeUnit.SECONDS);
                if (stopped) return null;
                state("Starting language server");
                if (key.language().equals("python")) python = PythonInterpreters.resolve(key.root(), null);
                var command = new ArrayList<>(key.command());
                boolean jdt = key.command().getFirst().toLowerCase(Locale.ROOT).matches(".*jdtls(\\.(bat|cmd|exe))?");
                Path installed = null;
                if (command.equals(List.of("jdtls"))) {
                    String supplied=Platform.environment("FRAME_JDTLS_HOME");
                    if (supplied != null && !supplied.isBlank() && Files.isDirectory(Path.of(supplied).resolve("plugins")))
                        installed=Path.of(supplied);
                    else if (BundledJdt.available()) installed=BundledJdt.ensure();
                    else installed=findJdtHome().orElse(null);
                }
                Path cache = indexCache(Yaml.HOME.resolveSibling("jdtls-cache"), key.root());
                Path executable;
                if (command.equals(List.of("jdtls")) && installed != null) {
                    // Launch the bundled Eclipse server directly, including on Windows without Python wrappers.
                    command = new ArrayList<>(bundledJdtCommand(installed, cache, System.getProperty("os.name")));
                    Path javaHome;
                    try { javaHome = ch.framedev.config.JdkHomes.choose(25, 25, "FRAME_LSP_JAVA_HOME"); }
                    catch (java.io.IOException missing25) {
                        javaHome = ch.framedev.config.JdkHomes.choose(25, 27, "FRAME_LSP_JAVA_HOME");
                    }
                    executable = ch.framedev.config.JdkHomes.javaExecutable(javaHome);
                    command.set(0, executable.toString());
                } else {
                    executable = Runners.executable(command.getFirst());
                    command.set(0, executable.toString());
                    if (jdt && !command.contains("-data")) {
                        command.add("--jvm-arg=-Djava.import.generatesMetadataFilesAtProjectRoot=false");
                        command.add("-data");
                        command.add(cache.toString());
                    }
                }
                var builder = Platform.process(command).directory(key.root().toFile());
                // JDT LS otherwise switches to socket mode when these variables are inherited.
                if (jdt) {
                    builder.environment().remove("CLIENT_PORT");
                    builder.environment().remove("CLIENT_HOST");
                }
                if (executable.getParent().equals(Runners.NODE_BIN) || executable.toString().contains("managed-lsp")) {
                    builder.environment()
                            .put("PATH", executable.getParent() + File.pathSeparator + builder.environment().getOrDefault("PATH", Platform.path()));
                }
                // Stderr is kept separate from JSON-RPC.
                if (stopped || attached.isEmpty()) return null;
                Process started = builder.start();
                active = new Connection(++nextGeneration, started);
                final Connection child = active;
                synchronized (this) {
                    if (stopped) { retired = retire(child, false); return null; }
                    connection = child;
                }
                Thread.startVirtualThread(() -> {
                    try (var stream = started.getErrorStream()) {
                        byte[] bytes = new byte[4096];
                        while (stream.read(bytes) >= 0) { /* drain to prevent server blocking */ }
                    } catch (java.io.IOException ignored) {}
                });
                started.onExit().thenRun(() -> lost(child, "Process exited (" + started.exitValue() + ")"));
                var launcher = jdt ? new LSPLauncher.Builder<JavaServer>()
                        .setLocalService(new ClientRelay(this,child)).setRemoteInterface(JavaServer.class)
                        .setInput(started.getInputStream()).setOutput(started.getOutputStream())
                        .setExecutorService(child.rpc).create()
                        : LSPLauncher.createClientLauncher(new ClientRelay(this,child),started.getInputStream(),started.getOutputStream(),child.rpc,consumer->consumer);
                child.server = launcher.getRemoteProxy();
                child.endpoint = launcher.getRemoteEndpoint();
                child.listening = launcher.startListening();
                Thread.startVirtualThread(() -> {
                    try { child.listening.get(); } catch (Exception ignored) {}
                    lost(child, "Language server connection closed (EOF)");
                });
                var params = new InitializeParams();
                params.setProcessId((int) ProcessHandle.current().pid());
                String root = key.root().toUri().toString();
                legacyRootUri(params, root);
                params.setWorkspaceFolders(
                        List.of(new WorkspaceFolder(root, key.root().toString())));
                var caps = new ClientCapabilities();
                var window = new WindowClientCapabilities(); window.setWorkDoneProgress(true); caps.setWindow(window);
                var text = new TextDocumentClientCapabilities();
                var symbols=new DocumentSymbolCapabilities();
                symbols.setHierarchicalDocumentSymbolSupport(true);
                text.setDocumentSymbol(symbols);
                var completionItem = new CompletionItemCapabilities(true);
                completionItem.setDocumentationFormat(List.of(MarkupKind.MARKDOWN, MarkupKind.PLAINTEXT));
                completionItem.setResolveSupport(new CompletionItemResolveSupportCapabilities(List.of("documentation","detail","additionalTextEdits")));
                var completionCapabilities=new CompletionCapabilities(completionItem);
                if(jdt)completionCapabilities.setContextSupport(true);
                text.setCompletion(completionCapabilities);
                var signature = new SignatureHelpCapabilities();
                var signatureInformation = new SignatureInformationCapabilities();
                signatureInformation.setDocumentationFormat(List.of(MarkupKind.PLAINTEXT));
                signature.setSignatureInformation(signatureInformation);
                text.setSignatureHelp(signature);
                var hover = new HoverCapabilities();
                hover.setContentFormat(List.of(MarkupKind.PLAINTEXT, MarkupKind.MARKDOWN));
                text.setHover(hover);
                var actions = new CodeActionCapabilities();
                actions.setCodeActionLiteralSupport(
                        new CodeActionLiteralSupportCapabilities(
                                new CodeActionKindCapabilities(
                                        List.of(
                                                "quickfix",
                                                "source.organizeImports",
                                                "refactor"))));
                if(jdt){
                    actions.setIsPreferredSupport(true);
                    actions.setDisabledSupport(true);
                    actions.setDataSupport(true);
                    actions.setResolveSupport(new CodeActionResolveSupportCapabilities(List.of("edit")));
                }
                text.setCodeAction(actions);
                text.setPublishDiagnostics(new PublishDiagnosticsCapabilities());
                var rename = new RenameCapabilities();
                rename.setPrepareSupport(true);
                text.setRename(rename);
                var workspace = new WorkspaceClientCapabilities();
                var workspaceEdit = new WorkspaceEditCapabilities();
                workspaceEdit.setDocumentChanges(true);
                // JDT LS checks all three operations together, even for its rename response.
                // Frame validates each returned operation before preview/apply and rejects
                // unsupported create/delete, so a server cannot silently change the filesystem.
                workspaceEdit.setResourceOperations(jdt ? List.of("create", "rename", "delete") : List.of("rename"));
                workspace.setWorkspaceEdit(workspaceEdit);
                if (key.language().equals("python")) workspace.setConfiguration(true);
                caps.setWorkspace(workspace);
                text.setFormatting(new FormattingCapabilities());
                caps.setTextDocument(text);
                params.setCapabilities(caps);
                if (jdt) {
                    params.setInitializationOptions(javaOptions(root, firstFile));
                } else if (key.command().getFirst().toLowerCase(Locale.ROOT).matches(".*intelephense(\\.(bat|cmd|exe))?")) {
                    Path phpCache = indexCache(Yaml.HOME.resolveSibling("php-index-cache"), key.root());
                    Files.createDirectories(phpCache);
                    params.setInitializationOptions(Map.of("storagePath", phpCache.toString()));
                }
                var initialize = child.server.initialize(params);
                CompletableFuture.anyOf(initialize, child.dead).get(30, TimeUnit.SECONDS);
                if (!isCurrent(child)) return null;
                var capabilities = initialize.get().getCapabilities();
                child.semanticOperations=advertisedOperations(capabilities);
                var additional=new TreeSet<String>();if(advertised(capabilities.getHoverProvider()))additional.add("hover");if(capabilities.getSignatureHelpProvider()!=null)additional.add("signature help");if(capabilities.getDiagnosticProvider()!=null)additional.add("pull diagnostics");child.additionalCapabilities=Set.copyOf(additional);
                var completionOptions=capabilities.getCompletionProvider();
                if(jdt && completionOptions!=null && completionOptions.getTriggerCharacters()!=null)
                    child.completionTriggers=Set.copyOf(completionOptions.getTriggerCharacters());
                var codeActions=capabilities.getCodeActionProvider();
                child.resolveCodeActions=jdt && codeActions!=null && codeActions.isRight()
                        && Boolean.TRUE.equals(codeActions.getRight().getResolveProvider());
                var renameProvider = capabilities.getRenameProvider();
                child.prepareRename = renameProvider != null && renameProvider.isRight()
                        && Boolean.TRUE.equals(renameProvider.getRight().getPrepareProvider());
                var symbolProvider=capabilities.getWorkspaceSymbolProvider();
                child.workspaceSymbols=symbolProvider!=null&&(symbolProvider.isRight()||Boolean.TRUE.equals(symbolProvider.getLeft()));
                var sync = capabilities.getTextDocumentSync();
                if (sync != null)
                    child.incremental = (sync.isLeft() ? sync.getLeft() : sync.getRight().getChange()) == TextDocumentSyncKind.Incremental;
                child.server.initialized(new InitializedParams());
                if (key.language().equals("python")) child.server.getWorkspaceService().didChangeConfiguration(
                        new DidChangeConfigurationParams(Map.of("python", PythonInterpreters.pythonSettings(python))));
                // Reconstruct all open documents, including unsaved text, before serving requests.
                for (var document : attached) document.sendText(child, document.latestText);
                if (!isCurrent(child)) return null;
                child.ready = true;
                started.descendants().forEach(child.knownChildren::add);
                if (progressState.equals("Starting language server")) state("Connected");
                if (python != null && !python.usable()) state("Interpreter needs attention: " + python.problem());
                if (watcher == null && !stopped) try {
                    watcher = new WorkspaceWatcher(key.root(), this::changed);
                    if (stopped) watcher.close();
                } catch (java.io.IOException ignored) {}
                return child;
            } catch (Exception error) {
                if (active != null) lost(active, Objects.toString(error.getMessage(), error.getClass().getSimpleName()));
                else startupFailed(error);
                return null;
            }
        }

        private static final long[] BACKOFF_MILLIS = {250, 1000, 3000};

        private void lost(Connection gone, String reason) {
            final List<CompletableFuture<?>> waiting;
            final boolean retry;
            final int attempt;
            synchronized (this) {
                if (connection != gone || explicitlyClosed || stopped) return;
                connection = null;
                gone.dead.completeExceptionally(new IllegalStateException(reason));
                open.clear();
                clearClosedProblems();
                jobs.clear();
                if (gone.ready && System.nanoTime() - gone.started > TimeUnit.SECONDS.toNanos(30)) failures = 0;
                attempt = ++failures;
                retry = !attached.isEmpty() && attempt <= BACKOFF_MILLIS.length;
                waiting = List.copyOf(pending);
                retired = retire(gone, false);
                if (retry) {
                    long delay = BACKOFF_MILLIS[attempt - 1];
                    restartAfter = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(delay);
                    // Schedule rather than loop on the event thread. Typing cannot shorten this delay.
                    restart = changes.schedule(() -> execute(() -> {
                        if (stopped || connection != null) return;
                        var first = attached.stream().findFirst().orElse(null);
                        if (first != null) ready(first.uri);
                    }), delay, TimeUnit.MILLISECONDS);
                } else if (!attached.isEmpty()) {
                    stopped = true;
                    if (watcher != null) watcher.close();
                }
            }
            var failure = new IllegalStateException(reason + (retry ? "; reconnecting" : "; automatic recovery stopped"));
            waiting.forEach(result -> result.completeExceptionally(failure));
            state(retry ? "Language server restarting (" + attempt + "/" + BACKOFF_MILLIS.length + ")"
                    : "Language server stopped: " + reason);
            SwingUtilities.invokeLater(() -> {
                if (connection != null || explicitlyClosed) return;
                for (var doc : attached)
                    if (!doc.closed && doc.diagnostics != null) doc.diagnostics.accept(List.of());
            });
            // At most a first-loss and exhausted-retry toast for a crash sequence.
            if (attempt == 1 || !retry) report(reason,retry,attempt);
        }

        private void startupFailed(Exception error) {
            final List<CompletableFuture<?>> waiting;
            String message = Objects.toString(error.getMessage(), error.getClass().getSimpleName());
            synchronized (this) {
                if (stopped || explicitlyClosed) return;
                stopped = true;
                waiting = List.copyOf(pending);
                if (watcher != null) watcher.close();
            }
            waiting.forEach(result -> result.completeExceptionally(error));
            state("Error: " + message);
            report(message,false,failures);
        }

        private void report(String message, boolean retry, int attempt) {
            String serverName = displayServerName(key.command());
            var event = new Failure(serverName,key.root(),message,retry,attempt);
            SwingUtilities.invokeLater(() -> {
                if (!explicitlyClosed && !attached.isEmpty()) failureListener.accept(event);
            });
        }

        private static CompletableFuture<Void> retire(Connection old, boolean graceful) {
            var finished = new CompletableFuture<Void>();
            SHUTDOWNS.add(finished);
            Thread.startVirtualThread(() -> {
                try {
                    Process child = old.process;
                    var descendants = new LinkedHashSet<>(old.knownChildren);
                    child.descendants().forEach(descendants::add);
                    if (graceful && child.isAlive() && old.ready && old.server != null) {
                        try {
                            old.server.shutdown().get(1, TimeUnit.SECONDS);
                            old.server.exit();
                            child.waitFor(1, TimeUnit.SECONDS);
                        } catch (Exception ignored) {}
                    }
                    // The process may be a cmd/node wrapper. Capture late descendants before
                    // stopping it; keep the handles of children whose wrapper already exited.
                    child.descendants().forEach(descendants::add);
                    for (var handle : List.copyOf(descendants))
                        if (handle.isAlive()) handle.descendants().forEach(descendants::add);
                    descendants.forEach(handle -> { if (handle.isAlive()) handle.destroyForcibly(); });
                    if (child.isAlive()) child.destroyForcibly();
                    long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3);
                    if (!child.waitFor(3, TimeUnit.SECONDS))
                        throw new IllegalStateException("Language server process did not terminate: " + child.pid());
                    // ProcessHandle.destroyForcibly is asynchronous (notably on Windows).
                    // A successful retirement must mean every owned descendant is gone too.
                    for (var handle : descendants) {
                        if (!handle.isAlive()) continue;
                        long remaining = deadline - System.nanoTime();
                        if (remaining > 0) {
                            try { handle.onExit().get(remaining, TimeUnit.NANOSECONDS); }
                            catch (TimeoutException ignored) { /* Verify the actual process state below. */ }
                        }
                        if (handle.isAlive())
                            throw new IllegalStateException("Language server descendant did not terminate: " + handle.pid());
                    }
                    if (old.listening != null) old.listening.cancel(true);
                    old.rpc.shutdownNow();
                    try { child.getInputStream().close(); } catch (java.io.IOException ignored) {}
                    try { child.getOutputStream().close(); } catch (java.io.IOException ignored) {}
                    try { child.getErrorStream().close(); } catch (java.io.IOException ignored) {}
                    if (!old.rpc.awaitTermination(2, TimeUnit.SECONDS))
                        throw new TimeoutException("Language server protocol worker did not stop");
                    finished.complete(null);
                } catch (Exception error) { finished.completeExceptionally(error); }
                finally {
                    if (old.listening != null) old.listening.cancel(true);
                    old.rpc.shutdownNow();
                    SHUTDOWNS.remove(finished);
                }
            });
            return finished;
        }

        CompletableFuture<Void> close() {
            final Connection child;
            final List<CompletableFuture<?>> waiting;
            final List<Document> documents;
            final CompletableFuture<Void> completion;
            synchronized (this) {
                if (explicitlyClosed) return closeCompletion;
                completion = closeCompletion = new CompletableFuture<>();
                explicitlyClosed = true;
                stopped = true;
                child = connection;
                connection = null;
                if (child != null) child.dead.completeExceptionally(unavailable());
                waiting = List.copyOf(pending);
                pending.clear();
                documents = List.copyOf(attached);
                attached.clear();
                jobs.clear();
                open.clear();
                clearClosedProblems();
                pendingChanges.clear();
                if (restart != null) restart.cancel(false);
                changes.shutdownNow();
                if (watcher != null) watcher.close();
                queue.shutdownNow();
            }
            waiting.forEach(result -> result.completeExceptionally(unavailable()));
            documents.forEach(Document::dispose);
            if (child != null) retired = retire(child,true);
            // Wait for an interrupted startup too, so cache cleanup cannot race a late child.
            SHUTDOWNS.add(completion);
            Runnable shutdown = () -> {
                try {
                    if (!queue.awaitTermination(10, TimeUnit.SECONDS))
                        throw new TimeoutException("Language server worker did not stop");
                    retired.get(8, TimeUnit.SECONDS);
                    // Closing WatchService does not wait for an in-progress directory scan.
                    // On Windows that scan can retain the workspace directory handle.
                    WorkspaceWatcher closedWatcher = watcher;
                    if (closedWatcher != null) closedWatcher.awaitClosed();
                    completion.complete(null);
                } catch (Exception error) { completion.completeExceptionally(error); }
                finally { SHUTDOWNS.remove(completion); }
            };
            if (SwingUtilities.isEventDispatchThread()) Thread.startVirtualThread(shutdown);
            else shutdown.run();
            return completion;
        }

        @Override public void telemetryEvent(Object event) {}
        @Override public void publishDiagnostics(PublishDiagnosticsParams params) {
            publishDiagnostics(connection, params);
        }

        // JDT LS and other providers can canonicalize file URIs (e.g. a symlinked
        // workspace or /var versus /private/var on macOS). Match an exact open
        // document first; only resolve real paths on a miss. Ambiguous aliases
        // must never attach diagnostics to a different buffer.
        private Document openDocument(Path path) {
            var exact = open.get(path);
            if (exact != null) return exact;
            final Path real;
            try { real = path.toRealPath(); }
            catch (java.io.IOException | SecurityException unavailable) { return null; }
            Document match = null;
            for (var entry : open.entrySet()) {
                try {
                    if (!real.equals(entry.getKey().toRealPath())) continue;
                    if (match != null && match != entry.getValue()) return null;
                    match = entry.getValue();
                } catch (java.io.IOException | SecurityException unavailable) { /* Unresolvable alias. */ }
            }
            return match;
        }

        void publishDiagnostics(Connection active, PublishDiagnosticsParams params) {
            if (!isCurrent(active) || params == null || params.getUri() == null || params.getDiagnostics() == null) return;
            Path path;
            try {
                var uri = java.net.URI.create(params.getUri());
                if (!"file".equalsIgnoreCase(uri.getScheme())) return;
                path = Path.of(uri);
            } catch (RuntimeException invalid) { return; }
            var doc = openDocument(path);
            if (doc == null) { reportClosedProblems(active,path,params); return; }
            SwingUtilities.invokeLater(() -> {
                if (isCurrent(active) && !doc.closed && doc.diagnostics != null
                        && doc.transportGeneration == active.generation
                        && Objects.equals(doc.snapshot,doc.latestText)
                        && (params.getVersion() == null || params.getVersion() == doc.version)){
                    doc.observedDiagnosticGeneration=active.generation;doc.observedDiagnosticVersion=doc.version;
                    doc.diagnostics.accept(params.getDiagnostics());
                }
            });
        }


        @Override
        public void logMessage(MessageParams params) {}

        @Override
        public void showMessage(MessageParams params) {}

        @Override
        public CompletableFuture<MessageActionItem> showMessageRequest(
                ShowMessageRequestParams params) {
            return CompletableFuture.completedFuture(null);
        }

        @Override
        public CompletableFuture<List<Object>> configuration(ConfigurationParams params) {
            if (key.language().equals("python")) {
                List<Object> result = new ArrayList<>();
                for (ConfigurationItem item : params.getItems()) {
                    String section = item.getSection();
                    result.add("python".equals(section) ? PythonInterpreters.pythonSettings(python) : Map.of());
                }
                return CompletableFuture.completedFuture(result);
            }
            return CompletableFuture.completedFuture(Collections.nCopies(params.getItems().size(), null));
        }
    }
}
