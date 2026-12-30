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
        var java =
                Map.of(
                        "import", Map.of("gradle", Map.of("enabled", true), "maven", Map.of("enabled", true)),
                        "project", project,
                        "completion", Map.of("maxResults", 150),
                        "autobuild", Map.of("enabled", false));
        return Map.of(
                "workspaceFolders",
                List.of(root),
                "triggerFiles",
                List.of(firstFile),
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

    @Override
    public void close() {
        sessions.values().forEach(Session::close);
        sessions.clear();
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
        }

        public boolean available() {
            return !session.stopped;
        }

        private String snapshot;
        private volatile boolean closed;
        private Consumer<List<Diagnostic>> diagnostics;

        public void listen(Consumer<List<Diagnostic>> listener) {
            diagnostics = listener;
        }

        public <T> CompletableFuture<T> query(
                String text,
                BiFunction<TextDocumentService, TextDocumentIdentifier, CompletableFuture<T>>
                        request) {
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
                                    .orTimeout(15, TimeUnit.SECONDS)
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
            return result.orTimeout(48, TimeUnit.SECONDS);
        }

        public void sync(String text) {
            if (available()) query(text, (service, id) -> CompletableFuture.completedFuture(null));
        }

        public void request(String text, Position position, Consumer<List<CompletionItem>> display) {
            request(text, position, display, error -> {});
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
        final Key key;
        volatile boolean stopped;
        private volatile Process process;
        private LanguageServer server;
        private boolean incremental;

        Session(Key key) {
            this.key = key;
        }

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
                var id = UUID.nameUUIDFromBytes(key.root().toString().getBytes(StandardCharsets.UTF_8));
                Path cache = Yaml.HOME.resolveSibling("jdtls-cache").resolve(id.toString());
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
                if (executable.getParent().equals(Runners.NODE_BIN)) {
                    builder.environment()
                            .put("PATH", Runners.NODE_BIN + File.pathSeparator + Platform.path());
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
                process.onExit().thenRun(() -> stopped = true);
                var launcher =
                        LSPLauncher.createClientLauncher(
                                this,
                                process.getInputStream(),
                                process.getOutputStream(),
                                Executors.newVirtualThreadPerTaskExecutor(),
                                consumer -> consumer);
                server = launcher.getRemoteProxy();
                launcher.startListening();
                var params = new InitializeParams();
                params.setProcessId((int) ProcessHandle.current().pid());
                String root = key.root().toUri().toString();
                params.setRootUri(root);
                params.setWorkspaceFolders(
                        List.of(new WorkspaceFolder(root, key.root().toString())));
                var caps = new ClientCapabilities();
                var text = new TextDocumentClientCapabilities();
                var symbols=new DocumentSymbolCapabilities();
                symbols.setHierarchicalDocumentSymbolSupport(true);
                text.setDocumentSymbol(symbols);
                text.setCompletion(
                        new CompletionCapabilities(new CompletionItemCapabilities(true)));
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
                text.setRename(new RenameCapabilities());
                text.setFormatting(new FormattingCapabilities());
                caps.setTextDocument(text);
                params.setCapabilities(caps);
                if (jdt) {
                    params.setInitializationOptions(javaOptions(root, firstFile));
                }
                var sync =
                        server.initialize(params)
                                .get(30, TimeUnit.SECONDS)
                                .getCapabilities()
                                .getTextDocumentSync();
                if (sync != null)
                    incremental =
                            (sync.isLeft() ? sync.getLeft() : sync.getRight().getChange())
                                    == TextDocumentSyncKind.Incremental;
                server.initialized(new InitializedParams());
                return !stopped;
            } catch (Exception e) {
                fail(e);
                return false;
            }
        }

        void fail(Exception e) {
            if (!stopped && !(e instanceof NoSuchFileException))
                System.err.println(key.command().getFirst() + ": " + e);
            stopped = true;
            if (process != null) process.destroyForcibly();
        }

        void close() {
            stopped = true;
            queue.shutdownNow();
            Process child = process;
            if (child == null || !child.isAlive()) return;
            Runnable shutdown = () -> {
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
            if (SwingUtilities.isEventDispatchThread()) Thread.startVirtualThread(shutdown);
            else shutdown.run();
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
