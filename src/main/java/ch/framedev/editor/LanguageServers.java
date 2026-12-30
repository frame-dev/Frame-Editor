package ch.framedev.editor;

import ch.framedev.config.Platform;
import ch.framedev.config.Runners;
import ch.framedev.config.Yaml;

import org.eclipse.lsp4j.*;
import org.eclipse.lsp4j.jsonrpc.services.JsonNotification;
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
    private record Key(Path root, List<String> command) {}

    private final Map<Key, Session> sessions = new HashMap<>();
    private static final Set<CompletableFuture<Void>> SHUTDOWNS = ConcurrentHashMap.newKeySet();

    public Document connect(
            Path file, Path root, String language, Map<String, List<String>> commands) {
        String id =
                switch (language.toLowerCase(Locale.ROOT)) {
                    case "golang" -> "go";
                    case "cs" -> "csharp";
                    case "unix" -> "shellscript";
                    default -> language.toLowerCase(Locale.ROOT);
                };
        var command = commands.get(id);
        if (file == null || command == null) return null;
        Path workspace = file.startsWith(root) ? root : file.getParent();
        if (id.equals("java")) workspace = javaWorkspace(file, workspace);
        var key = new Key(workspace, command);
        return new Document(
                sessions.computeIfAbsent(key, Session::new), file.toUri().toString(), id);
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
        String gradleHome = Platform.environment("GRADLE_HOME");
        if (gradleHome != null && !gradleHome.isBlank() && Files.isDirectory(Path.of(gradleHome))) gradle.put("home",gradleHome);
        var java =
                Map.of(
                        "import", Map.of("gradle", gradle, "maven", Map.of("enabled", true)),
                        "project", project,
                        "configuration", Map.of("updateBuildConfiguration", "automatic"),
                        "completion", Map.of("maxResults", 150),
                        "autobuild", Map.of("enabled", false));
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
    public void fileSaved(Path file) {
        if (file == null) return;
        Path normalized = file.toAbsolutePath().normalize();
        sessions.values().stream().filter(s -> normalized.startsWith(s.key.root()))
                .forEach(s -> s.refresh(List.of(normalized)));
    }

    public void refreshProject(Path root) {
        Path normalized = root.toAbsolutePath().normalize();
        sessions.values().stream().filter(s -> normalized.startsWith(s.key.root()) || s.key.root().startsWith(normalized))
                .forEach(s -> s.refresh(BUILD_FILES.stream().map(normalized::resolve).filter(Files::isRegularFile).toList()));
    }

    @Override
    public void close() {
        sessions.values().forEach(Session::close);
        sessions.clear();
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
    public CompletableFuture<Void> cleanWorkspace(Path root) {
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

    public static final class Document implements AutoCloseable {
        private final Session session;
        private final String uri, language;
        private volatile int generation;
        private volatile int version;
        private Position end;

        private Document(Session session, String uri, String language) {
            this.session = session;
            this.uri = uri;
            this.language = language;
            session.attached.add(this);
        }

        public int documentVersion() { return version; }

        public boolean available() {
            return !session.stopped;
        }

        private String snapshot;
        private volatile boolean closed;
        private Consumer<List<Diagnostic>> diagnostics;
        private volatile Consumer<String> progressListener;
        public String progress() { return session.progressState; }
        public void listenProgress(Consumer<String> listener) { progressListener = listener; listener.accept(progress()); }

        public void saved(String text) {
            query(text, (service, id) -> {
                service.didSave(new DidSaveTextDocumentParams(id, text));
                return CompletableFuture.completedFuture(null);
            });
        }

        public void listen(Consumer<List<Diagnostic>> listener) {
            diagnostics = listener;
        }

        public <T> CompletableFuture<T> query(
                String text,
                BiFunction<TextDocumentService, TextDocumentIdentifier, CompletableFuture<T>>
                        request) {
            return query(text,request,15);
        }

        public <T> CompletableFuture<T> query(String text,
                BiFunction<TextDocumentService,TextDocumentIdentifier,CompletableFuture<T>> request,
                long timeoutSeconds) {
            var result = new CompletableFuture<T>();
            if (closed || session.stopped)
                return CompletableFuture.failedFuture(
                        new IllegalStateException(
                                "Language server unavailable. Check Code → Language server"
                                        + " manager."));
            session.queue.execute(
                    () -> {
                        try {
                            if (closed || !session.ready(uri) || closed)
                                throw new IllegalStateException(
                                        "Language server unavailable. Check Code → Language server"
                                                + " manager.");
                            var service = session.server.getTextDocumentService();
                            if (!text.equals(snapshot)) {
                                if (version == 0) {
                                    session.open.put(Path.of(java.net.URI.create(uri)), this);
                                    service.didOpen(
                                            new DidOpenTextDocumentParams(
                                                    new TextDocumentItem(
                                                            uri, language, ++version, text)));
                                } else {
                                    var change = new TextDocumentContentChangeEvent(text);
                                    if (session.incremental)
                                        change.setRange(new Range(new Position(0, 0), end));
                                    service.didChange(
                                            new DidChangeTextDocumentParams(
                                                    new VersionedTextDocumentIdentifier(
                                                            uri, ++version),
                                                    List.of(change)));
                                }
                                snapshot = text;
                                end =
                                        new Position(
                                                (int) text.chars().filter(c -> c == '\n').count(),
                                                text.length() - text.lastIndexOf('\n') - 1);
                            }
                            request.apply(service, new TextDocumentIdentifier(uri))
                                    .orTimeout(timeoutSeconds, TimeUnit.SECONDS)
                                    .whenComplete(
                                            (value, error) -> {
                                                if (error != null)
                                                    result.completeExceptionally(error);
                                                else result.complete(value);
                                            });
                        } catch (Exception ex) {
                            result.completeExceptionally(ex);
                        }
                    });
            return result.orTimeout(Math.max(48,timeoutSeconds+35), TimeUnit.SECONDS);
        }

        /** Prepare/validate renames when the server advertises support, then request the semantic edit. */
        public CompletableFuture<WorkspaceEdit> rename(String text, Position position, String newName) {
            return query(text, (service, id) -> {
                if (!session.prepareRename) return service.rename(new RenameParams(id, position, newName));
                return service.prepareRename(new PrepareRenameParams(id, position)).thenCompose(prepared -> {
                    if (prepared == null)
                        return CompletableFuture.failedFuture(new IllegalArgumentException("Selected symbol cannot be renamed"));
                    return service.rename(new RenameParams(id, position, newName));
                });
            }, 45);
        }

        public void sync(String text) {
            if (available()) query(text, (service, id) -> CompletableFuture.completedFuture(null));
        }

        public void request(String text, Position position, Consumer<List<CompletionItem>> display) {
            request(text, position, display, error -> {});
        }

        public CompletableFuture<String> classFileContents(String uri) {
            if (!"jdt".equals(java.net.URI.create(uri).getScheme()) || session.endpoint == null || closed)
                return CompletableFuture.failedFuture(new IllegalArgumentException("External Java source unavailable"));
            return session.endpoint.request("java/classFileContents", new TextDocumentIdentifier(uri))
                    .orTimeout(30, TimeUnit.SECONDS).handleAsync((value,error) -> {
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

        public void request(String text, Position position, Consumer<List<CompletionItem>> display, Consumer<Throwable> failure) {
            int ticket = ++generation;
            query(text, (service, id) -> service.completion(new CompletionParams(id, position)))
                    .whenCompleteAsync((result, error) -> {
                        if (ticket != generation || closed) return;
                        if (error != null) { failure.accept(error); return; }
                        if (result == null) { display.accept(List.of()); return; }
                        var items = result.isLeft() ? result.getLeft() : result.getRight().getItems();
                        display.accept(items == null ? List.of() : items);
                    }, SwingUtilities::invokeLater);
        }

        @Override
        public void close() {
            closed = true;
            session.attached.remove(this);
            session.open.remove(Path.of(java.net.URI.create(uri)), this);
            generation++;
            if (!session.queue.isShutdown())
                session.queue.execute(
                        () -> {
                            if (version > 0 && !session.stopped)
                                session.server
                                        .getTextDocumentService()
                                        .didClose(
                                                new DidCloseTextDocumentParams(
                                                        new TextDocumentIdentifier(uri)));
                        });
        }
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

    private static final class Session implements Client {
        final ExecutorService queue =
                Executors.newSingleThreadExecutor(Thread.ofVirtual().factory());
        final Map<Path, Document> open = new ConcurrentHashMap<>();
        final Set<Document> attached = ConcurrentHashMap.newKeySet();
        final Map<Object, String> jobs = new ConcurrentHashMap<>();
        volatile String progressState = "Starting language server";
        final Key key;
        volatile boolean stopped;
        private volatile Process process;
        private LanguageServer server;
        private org.eclipse.lsp4j.jsonrpc.Endpoint endpoint;
        private boolean incremental;
        private boolean prepareRename;
        private volatile WorkspaceWatcher watcher;
        private final ScheduledExecutorService changes = Executors.newSingleThreadScheduledExecutor(Thread.ofVirtual().factory());
        private final Map<Path, FileChangeType> pendingChanges = new LinkedHashMap<>();
        private ScheduledFuture<?> flush;

        Session(Key key) {
            this.key = key;
        }

        void refresh(List<Path> buildFiles) {
            buildFiles.forEach(file -> changed(file, FileChangeType.Changed));
        }

        private synchronized void changed(Path file, FileChangeType kind) {
            if (stopped || changes.isShutdown() || WorkspaceWatcher.excluded(file)) return;
            pendingChanges.merge(file, kind, (old, next) ->
                    old == FileChangeType.Created && next == FileChangeType.Changed ? old : next);
            // One bounded batch instead of rescanning on every change. Continuous edits
            // cannot postpone the batch indefinitely.
            if (flush == null || flush.isDone())
                flush = changes.schedule(this::flushChanges, 400, TimeUnit.MILLISECONDS);
        }

        private void flushChanges() {
            final Map<Path, FileChangeType> batch;
            synchronized (this) {
                batch = Map.copyOf(pendingChanges);
                pendingChanges.clear();
                flush = null;
            }
            if (batch.isEmpty() || stopped) return;
            try {
                queue.execute(() -> {
                    if (stopped || server == null || endpoint == null) return;
                    var files = batch.entrySet().stream()
                            .map(entry -> new FileEvent(entry.getKey().toUri().toString(), entry.getValue())).toList();
                    server.getWorkspaceService().didChangeWatchedFiles(new DidChangeWatchedFilesParams(files));
                    boolean jdt = key.command().getFirst().toLowerCase(Locale.ROOT).matches(".*jdtls(\\.(bat|cmd|exe))?");
                    var descriptors = batch.keySet().stream().filter(p -> BUILD_FILES.contains(p.getFileName().toString())).toList();
                    if (!jdt || descriptors.isEmpty()) return;
                    var identifiers = new LinkedHashSet<TextDocumentIdentifier>();
                    for (Document doc : open.values())
                        if ("java".equals(doc.language)) identifiers.add(new TextDocumentIdentifier(doc.uri));
                    for (Path file : descriptors) identifiers.add(new TextDocumentIdentifier(file.toUri().toString()));
                    if (!identifiers.isEmpty()) {
                        state("Refreshing Java project");
                        endpoint.notify("java/projectConfigurationsUpdate", Map.of("identifiers", List.copyOf(identifiers)));
                    }
                });
            } catch (RejectedExecutionException ignored) { /* workspace already closed */ }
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

        private boolean ready(String firstFile) {
            if (stopped) return false;
            if (server != null) return process.isAlive();
            try {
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
                            .put("PATH", executable.getParent() + File.pathSeparator + Platform.path());
                }
                // Stderr is kept separate from JSON-RPC; bounded tail is available for diagnostics.
                process = builder.start();
                Process started = process;
                Thread.startVirtualThread(() -> {
                    try (var stream = started.getErrorStream()) {
                        byte[] bytes = new byte[4096];
                        while (stream.read(bytes) >= 0) { /* drain to prevent server blocking */ }
                    } catch (java.io.IOException ignored) {}
                });
                if (stopped) {
                    process.destroyForcibly();
                    return false;
                }
                process.onExit().thenRun(() -> { if (!stopped) state("Language server stopped"); stopped = true; });
                var launcher =
                        LSPLauncher.createClientLauncher(
                                this,
                                process.getInputStream(),
                                process.getOutputStream(),
                                Executors.newVirtualThreadPerTaskExecutor(),
                                consumer -> consumer);
                server = launcher.getRemoteProxy();
                endpoint = launcher.getRemoteEndpoint();
                launcher.startListening();
                var params = new InitializeParams();
                params.setProcessId((int) ProcessHandle.current().pid());
                String root = key.root().toUri().toString();
                params.setRootUri(root);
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
                text.setCompletion(new CompletionCapabilities(completionItem));
                var actions = new CodeActionCapabilities();
                actions.setCodeActionLiteralSupport(
                        new CodeActionLiteralSupportCapabilities(
                                new CodeActionKindCapabilities(
                                        List.of(
                                                "quickfix",
                                                "source.organizeImports",
                                                "refactor"))));
                text.setCodeAction(actions);
                text.setPublishDiagnostics(new PublishDiagnosticsCapabilities());
                var rename = new RenameCapabilities();
                rename.setPrepareSupport(true);
                text.setRename(rename);
                var workspace = new WorkspaceClientCapabilities();
                var workspaceEdit = new WorkspaceEditCapabilities(true);
                // JDT LS checks all three operations together, even for its rename response.
                // Frame validates each returned operation before preview/apply and rejects
                // unsupported create/delete, so a server cannot silently change the filesystem.
                workspaceEdit.setResourceOperations(jdt ? List.of("create", "rename", "delete") : List.of("rename"));
                workspace.setWorkspaceEdit(workspaceEdit);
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
                var serverCapabilities = server.initialize(params).get(30, TimeUnit.SECONDS).getCapabilities();
                var renameProvider = serverCapabilities.getRenameProvider();
                prepareRename = renameProvider != null && renameProvider.isRight()
                        && Boolean.TRUE.equals(renameProvider.getRight().getPrepareProvider());
                var sync = serverCapabilities.getTextDocumentSync();
                if (sync != null)
                    incremental =
                            (sync.isLeft() ? sync.getLeft() : sync.getRight().getChange())
                                    == TextDocumentSyncKind.Incremental;
                server.initialized(new InitializedParams());
                if (progressState.equals("Starting language server")) state("Connected");
                if (!stopped) try { watcher = new WorkspaceWatcher(key.root(), this::changed); if (stopped) watcher.close(); } catch (java.io.IOException ignored) {}
                return !stopped;
            } catch (Exception e) {
                fail(e);
                return false;
            }
        }

        void fail(Exception e) {
            state("Error: " + Objects.toString(e.getMessage(), e.getClass().getSimpleName()));
            if (!stopped && !(e instanceof NoSuchFileException))
                System.err.println(key.command().getFirst() + ": " + e);
            stopped = true;
            if (process != null) process.destroyForcibly();
        }

        void close() {
            stopped = true;
            changes.shutdownNow();
            if (watcher != null) watcher.close();
            queue.shutdownNow();
            Runnable shutdown = () -> {
                try { queue.awaitTermination(5, TimeUnit.SECONDS); }
                catch (InterruptedException ex) { Thread.currentThread().interrupt(); }
                Process child = process;
                if (child == null || !child.isAlive()) return;
                try {
                    if (server != null) {
                        server.shutdown().get(1, TimeUnit.SECONDS);
                        server.exit();
                    }
                    child.waitFor(1, TimeUnit.SECONDS);
                } catch (Exception ignored) {
                    // A server may have exited before receiving shutdown.
                } finally {
                    if (child.isAlive()) child.destroyForcibly();
                    try {
                        child.waitFor(2, TimeUnit.SECONDS);
                    } catch (InterruptedException ex) {
                        Thread.currentThread().interrupt();
                    }
                }
            };
            if (SwingUtilities.isEventDispatchThread()) {
                var finished = new CompletableFuture<Void>();
                SHUTDOWNS.add(finished);
                Thread.startVirtualThread(() -> {
                    try { shutdown.run(); finished.complete(null); }
                    catch (Throwable ex) { finished.completeExceptionally(ex); }
                    finally { SHUTDOWNS.remove(finished); }
                });
            } else shutdown.run();
        }

        @Override
        public void telemetryEvent(Object event) {}

        @Override
        public void publishDiagnostics(PublishDiagnosticsParams params) {
            var uri = java.net.URI.create(params.getUri());
            if (!"file".equals(uri.getScheme())) return;
            var doc = open.get(Path.of(uri));
            if (doc == null) return;
            SwingUtilities.invokeLater(
                    () -> {
                        if (!doc.closed
                                && doc.diagnostics != null
                                && (params.getVersion() == null
                                        || params.getVersion() == doc.version))
                            doc.diagnostics.accept(params.getDiagnostics());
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
            return CompletableFuture.completedFuture(
                    Collections.nCopies(params.getItems().size(), null));
        }
    }
}
