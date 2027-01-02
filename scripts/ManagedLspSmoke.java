import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import ch.framedev.config.*;
import ch.framedev.editor.*;
import org.eclipse.lsp4j.*;

/** Native CI smoke tests: an isolated installation must provide real LSP completion. */
public class ManagedLspSmoke {
    public static void main(String[] args) throws Exception {
        if (args.length == 2 && args[0].equals("offline-reuse")) {
            Path home = Path.of(args[1]).toRealPath();
            System.setProperty("user.home", home.toString());
            if (!"true".equalsIgnoreCase(System.getenv("npm_config_offline")))
                throw new IllegalStateException("Expected enforced npm offline mode");
            verifyOffline(home);
            return;
        }
        Path home = Files.createTempDirectory("frame-managed-lsp-ci-").toRealPath();
        System.setProperty("user.home", home.toString());
        Yaml.install();
        if (args.length == 1 && args[0].equals("offline-only")) {
            ensureIsolated(home, "python", List.of("pyright-langserver", "--stdio"), "pyright@1.1.414");
            runOfflineChild(home);
            return;
        }
        verifyStructured(home,"json","vscode-json-language-server","vscode-langservers-extracted@4.10.0");
        verifyStructured(home,"yaml","yaml-language-server","yaml-language-server@2.0.0");
        if (args.length > 0 && args[0].equals("structured-only")) return;
        String[][] cases = {
            {"python", "pyright-langserver", "pyright@1.1.414", "main.py",
                "from helper import Helper\nHelper().managed_smoke_m", "managed_smoke_method"},
            {"php", "intelephense", "intelephense@1.18.5", "main.php",
                "<?php\nfunction frameManagedMethod(): string { return 'ok'; }\nframeManagedM", "frameManagedMethod"},
            {"html", "vscode-html-language-server", "vscode-langservers-extracted@4.10.0", "index.html", "<but", "button"},
            {"css", "vscode-css-language-server", "vscode-langservers-extracted@4.10.0", "style.css", "body { displ", "display"}
        };
        // Different language IDs have isolated install roots and process owners.
        // Bound concurrency to two to avoid exhausting Windows/macOS CI runners.
        try (var pool = Executors.newFixedThreadPool(2)) {
            var tasks = new ArrayList<Future<?>>();
            for (var c : cases) tasks.add(pool.submit(() -> { verifyCase(home, c); return null; }));
            for (var task : tasks) task.get();
        }

        // Verify upgrading from a real previous install leaves the old executable in place.
        Path root = home.resolve(".framedev/tools/managed-lsp/python");
        Path old = Files.createDirectory(root.resolve("server-old"));
        Process npm = Platform.process(List.of("npm", "install", "--prefix", old.toString(), "--ignore-scripts",
                "--no-audit", "--no-fund", "--save-exact", "pyright@1.1.410")).inheritIO().start();
        if (!npm.waitFor(120, TimeUnit.SECONDS)) { npm.destroyForcibly(); throw new IllegalStateException("Old npm install timed out"); }
        if (npm.exitValue() != 0) throw new IllegalStateException("Old npm install failed");
        Files.writeString(root.resolve("active"), "server-old");
        var declared = List.of("pyright-langserver", "--stdio");
        var previous = ManagedLanguageServers.command("python", declared);
        if (!previous.getFirst().contains("server-old")) throw new IllegalStateException("Old version not active");
        if (!ManagedLanguageServers.update("python", declared, List.of("pyright@1.1.414")))
            throw new IllegalStateException("Managed update did not switch versions");
        var current = ManagedLanguageServers.command("python", declared);
        if (previous.equals(current) || !Files.exists(Path.of(previous.getFirst())))
            throw new IllegalStateException("Old server was not retained");
        System.out.println("MANAGED VERSION SWITCH VERIFIED");
        runOfflineChild(home);
        String formatted = SourceFormatter.pythonFormat("class Example:\n def total(self,x,y):\n  return x+y\n",true);
        if (!formatted.contains("    def total(self, x, y):") || !formatted.contains("        return x + y")) throw new IllegalStateException("Python formatting failed");
        System.out.println("PYTHON FORMATTING VERIFIED");
    }

    /** Use an empty npm cache and explicit offline mode in a fresh JVM, without changing global networking. */
    private static void runOfflineChild(Path home) throws Exception {
        String java = Path.of(System.getProperty("java.home"), "bin",
                ManagedToolDownloads.os().equals("windows") ? "java.exe" : "java").toString();
        Path cache = Files.createDirectory(home.resolve("empty-offline-npm-cache"));
        Path userConfig = Files.createFile(home.resolve("offline-user.npmrc"));
        Path globalConfig = Files.createFile(home.resolve("offline-global.npmrc"));
        var builder = new ProcessBuilder(java, "-cp", System.getProperty("java.class.path"),
                Path.of("scripts/ManagedLspSmoke.java").toAbsolutePath().toString(), "offline-reuse", home.toString())
                .inheritIO();
        var env = builder.environment();
        env.keySet().removeIf(key -> key.equalsIgnoreCase("npm_config_offline")
                || key.equalsIgnoreCase("npm_config_cache") || key.equalsIgnoreCase("npm_config_userconfig")
                || key.equalsIgnoreCase("npm_config_globalconfig"));
        env.put("npm_config_offline", "true");
        env.put("npm_config_cache", cache.toString());
        env.put("npm_config_userconfig", userConfig.toString());
        env.put("npm_config_globalconfig", globalConfig.toString());
        Process child = builder.start();
        try {
            if (!child.waitFor(90, TimeUnit.SECONDS)) throw new IllegalStateException("Offline verification timed out");
            if (child.exitValue() != 0) throw new IllegalStateException("Offline verification failed");
        } finally {
            if (child.isAlive()) {
                child.descendants().forEach(ProcessHandle::destroyForcibly);
                child.destroyForcibly();
                child.waitFor(5, TimeUnit.SECONDS);
            }
        }
    }

    private static void verifyOffline(Path home) throws Exception {
        var command = List.of("pyright-langserver", "--stdio");
        var pin = List.of("pyright@1.1.414");
        Path root = home.resolve(".framedev/tools/managed-lsp/python");
        Path pointer = root.resolve("active");
        String before = Files.readString(pointer);
        List<String> active = ManagedLanguageServers.command("python", command);
        if (active.equals(command) || !Path.of(active.getFirst()).toRealPath().startsWith(home))
            throw new IllegalStateException("Offline test did not resolve the previously provisioned server");
        if (!ManagedLanguageServers.due("python", command, pin))
            throw new IllegalStateException("Expected initial update check in a fresh process");
        if (ManagedLanguageServers.update("python", command, pin) || !before.equals(Files.readString(pointer)))
            throw new IllegalStateException("Offline metadata check replaced the working compatible installation");
        List<String> stagesBefore;
        try (var files = Files.list(root)) {
            stagesBefore = files.filter(p -> p.getFileName().toString().startsWith("server-"))
                    .map(p -> p.getFileName().toString()).sorted().toList();
        }
        // A different pinned major cannot be satisfied by the existing installation or the empty offline cache.
        var missing = List.of("pyright@99.99.99");
        if (!ManagedLanguageServers.due("python", command, missing))
            throw new IllegalStateException("New pin did not get a separate update check");
        try {
            ManagedLanguageServers.update("python", command, missing);
            throw new IllegalStateException("Unavailable offline package was unexpectedly installed");
        } catch (java.io.IOException expected) {
            // Error propagated; active version must survive, and no immediate background retry.
        }
        if (ManagedLanguageServers.due("python", command, missing))
            throw new IllegalStateException("Failed install retry was not throttled");
        if (!active.equals(ManagedLanguageServers.command("python", command)) || !before.equals(Files.readString(pointer)))
            throw new IllegalStateException("Failed installation changed the active server");
        try (var files = Files.list(root)) {
            if (!stagesBefore.equals(files.filter(p -> p.getFileName().toString().startsWith("server-"))
                    .map(p -> p.getFileName().toString()).sorted().toList()))
                throw new IllegalStateException("Failed install retained an incomplete stage");
        }
        // Manual retry with the supported pin is possible despite the earlier failed request.
        if (ManagedLanguageServers.update("python", command, pin))
            throw new IllegalStateException("Manual retry replaced the intact offline installation");
        Path project = Files.createTempDirectory(home, "offline-project-");
        Files.writeString(project.resolve("helper.py"), "class Helper:\n    def offline_reuse_method(self):\n        return 42\n");
        String source = "from helper import Helper\nHelper().offline_reuse_m";
        Path file = Files.writeString(project.resolve("main.py"), source);
        boolean completed = false;
        try (var servers = new LanguageServers();
                var doc = servers.connect(file, project, "python", Map.of("python", active))) {
            for (int attempt = 0; attempt < 8 && !completed; attempt++) {
                var reply = doc.query(source, (service, identifier) -> service.completion(
                        new CompletionParams(identifier, new Position(1, "Helper().offline_reuse_m".length()))))
                        .get(35, TimeUnit.SECONDS);
                if (reply != null) {
                    var items = reply.isLeft() ? reply.getLeft() : reply.getRight().getItems();
                    completed = items != null && items.stream().anyMatch(item -> item.getLabel().contains("offline_reuse_method"));
                }
                if (!completed) Thread.sleep(500);
            }
        }
        LanguageServers.awaitShutdowns();
        if (!completed) throw new IllegalStateException("Real offline completion missing after failed update");
        var live = ProcessHandle.current().descendants().filter(ProcessHandle::isAlive).toList();
        // Windows may attach its own console host to the smoke JVM even after
        // all managed tools have exited. Never terminate an OS console host.
        // Recognize only the actual System32 executable, not an arbitrary process
        // named conhost.exe; unknown paths and all other descendants still fail.
        var consoleHosts = live.stream().filter(ManagedLspSmoke::systemConsoleHost).toList();
        if (!consoleHosts.isEmpty())
            System.out.println("Windows OS console host(s), not managed tools: "
                    + consoleHosts.stream().map(ProcessHandle::pid).toList());
        var retained = live.stream().filter(handle -> !systemConsoleHost(handle))
                .map(handle -> handle.pid() + ":" + handle.info().command()
                        .map(commandPath -> Path.of(commandPath).getFileName().toString()).orElse("unknown"))
                .toList();
        if (!retained.isEmpty())
            throw new IllegalStateException("Offline validation retained an owned child process: " + retained);
        // A user-selected executable must take precedence over the cached managed server.
        // Use a distinct existing executable only to verify resolution; do not launch it as an LSP.
        Path explicit = Path.of(System.getProperty("java.home"), "bin",
                ManagedToolDownloads.os().equals("windows") ? "java.exe" : "java").toRealPath();
        Path settings = Yaml.HOME.resolve("executables.yml");
        String original = Files.readString(settings);
        try {
            var configuration = new com.google.gson.JsonObject();
            configuration.addProperty(command.getFirst(), explicit.toString());
            Files.writeString(settings, configuration.toString());
            if (!ManagedLanguageServers.command("python", command).equals(command)
                    || !Runners.executable(command.getFirst()).toRealPath().equals(explicit)
                    || ManagedLanguageServers.update("python", command, missing)
                    || !before.equals(Files.readString(pointer)))
                throw new IllegalStateException("Explicit executable override was not respected");
        } finally { Files.writeString(settings, original); }
        System.out.println("MANAGED OFFLINE REUSE, FAILED INSTALL ROLLBACK, RETRY, COMPLETION AND EXPLICIT OVERRIDE VERIFIED");
    }

    private static boolean systemConsoleHost(ProcessHandle handle) {
        if (!ManagedToolDownloads.os().equals("windows")) return false;
        String systemRoot = System.getenv("SystemRoot");
        if (systemRoot == null || systemRoot.isBlank()) return false;
        return handle.info().command().map(command -> {
            try {
                return Files.isSameFile(Path.of(command), Path.of(systemRoot, "System32", "conhost.exe"));
            } catch (Exception unavailable) { return false; }
        }).orElse(false);
    }

    /** A schema-only property/enum proves these are independent, real LSPs rather than syntax markers. */
    private static void verifyStructured(Path home,String id,String program,String pkg)throws Exception {
        var declared=List.of(program,"--stdio");
        var command=ensureIsolated(home,id,declared,pkg);
        if(command.equals(declared)||!Path.of(command.getFirst()).startsWith(home))throw new IllegalStateException("No isolated "+id+" install");
        Path project=Files.createTempDirectory(home,id+"-schema-");
        Path schema=Files.writeString(project.resolve("schema.json"),"""
                {"$schema":"http://json-schema.org/draft-07/schema#","type":"object",
                 "properties":{"mode":{"type":"string","enum":["frameManagedSchemaValue"]},"count":{"type":"integer"}},
                 "required":["count","mode"]}
                """);
        String text=id.equals("json")?"{\"$schema\":\""+schema.toUri()+"\",\"count\":\"bad\",\"mode\":\"frame\"}":"# yaml-language-server: $schema="+schema.toUri()+"\ncount: bad\nmode: frame\n";
        Path file=Files.writeString(project.resolve(id.equals("json")?"sample.json":"sample.yaml"),text);
        Position cursor=id.equals("json")?new Position(0,text.lastIndexOf("frame")+5):new Position(2,"mode: frame".length());
        var diagnostics=new java.util.concurrent.atomic.AtomicReference<List<Diagnostic>>(List.of());
        try(var servers=new LanguageServers();var doc=servers.connect(file,project,id,Map.of(id,command))){
            doc.listen(diagnostics::set);
            boolean completed=false;
            for(int attempt=0;attempt<10&&!completed;attempt++){
                var reply=doc.query(text,(svc,identifier)->svc.completion(new CompletionParams(identifier,cursor))).get(35,TimeUnit.SECONDS);
                if(reply!=null){var choices=reply.isLeft()?reply.getLeft():reply.getRight().getItems();completed=choices!=null&&choices.stream().anyMatch(item->item.getLabel().contains("frameManagedSchemaValue"));}
                if(!completed)Thread.sleep(500);
            }
            if(!completed||!doc.serverName().contains(program))throw new IllegalStateException(id+" schema completion missing");
            long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(20);
            boolean validated=false;
            do{validated=diagnostics.get().stream().anyMatch(d->d.getMessage().toLowerCase(Locale.ROOT).contains("integer")||d.getMessage().toLowerCase(Locale.ROOT).contains("type"));if(!validated)Thread.sleep(100);}while(!validated&&System.nanoTime()<deadline);
            if(!validated)throw new IllegalStateException(id+" schema diagnostic missing: "+diagnostics.get());
            System.out.println("MANAGED "+id+" SCHEMA COMPLETION AND DIAGNOSTICS VERIFIED ("+doc.serverName()+")");
        }
    }
    private static List<String> ensureIsolated(Path home,String id,List<String> declared,String pkg)throws Exception {
        Path external=null;
        try{external=Runners.executable(declared.getFirst());}catch(java.io.IOException missing){}
        if(external!=null&&!external.toRealPath().startsWith(home)){
            // Test the real managed repair path when a fixture PATH already contains a global server.
            Path base=ManagedToolDownloads.toolsRoot().resolve("managed-lsp").resolve(id);
            Files.createDirectories(base.resolve("server-repair-fixture"));
            Files.writeString(base.resolve("active"),"server-repair-fixture");
        }
        ManagedLanguageServers.update(id,declared,List.of(pkg));
        var command=ManagedLanguageServers.command(id,declared);
        if(command.equals(declared)||!Path.of(command.getFirst()).toRealPath().startsWith(home))
            throw new IllegalStateException("Expected isolated server "+id+": "+command);
        return command;
    }
    private static void verifyCase(Path home, String[] c) throws Exception {
        var declared = List.of(c[1], "--stdio");
        var command = ensureIsolated(home,c[0],declared,c[2]);
        if (command.equals(declared)) throw new IllegalStateException("No isolated installation for " + c[0]);
        Path root = Files.createTempDirectory(home, c[0] + "-");
        if (c[0].equals("python")) Files.writeString(root.resolve("helper.py"),
                "class Helper:\n    def managed_smoke_method(self):\n        return 42\n");
        Path file = Files.writeString(root.resolve(c[3]), c[4]);
        String text = c[4];
        int line = (int) text.chars().filter(ch -> ch == 10).count();
        int column = text.length() - text.lastIndexOf(10) - 1;
        boolean found = false;
        try (var servers = new LanguageServers();
                var doc = servers.connect(file, root, c[0], Map.of(c[0], command))) {
            for (int i = 0; i < 8; i++) {
                var reply = doc.query(text, (svc, id) -> svc.completion(
                        new CompletionParams(id, new Position(line, column)))).get(48, TimeUnit.SECONDS);
                if (reply != null) {
                    var choices = reply.isLeft() ? reply.getLeft() : reply.getRight().getItems();
                    if (choices != null && choices.stream().anyMatch(item -> item.getLabel().contains(c[5]))) {
                        found = true;
                        break;
                    }
                }
                Thread.sleep(900);
            }
            if (found && c[0].equals("python")) {
                // Change an unopened source file on disk. No manual refresh or server restart.
                Files.writeString(root.resolve("helper.py"), "class Helper:\n    def new_indexed_method(self):\n        return 43\n");
                String revised = "from helper import Helper\nHelper().new_indexed_m";
                boolean indexed = false;
                for (int attempt = 0; attempt < 15 && !indexed; attempt++) {
                    var response = doc.query(revised, (svc, id) -> svc.completion(
                            new CompletionParams(id, new Position(1, "Helper().new_indexed_m".length())))).get(48, TimeUnit.SECONDS);
                    if (response != null) {
                        var items = response.isLeft() ? response.getLeft() : response.getRight().getItems();
                        indexed = items != null && items.stream().anyMatch(item -> item.getLabel().contains("new_indexed_method"));
                    }
                    if (!indexed) Thread.sleep(600);
                }
                if (!indexed) throw new IllegalStateException("Python external file reindex failed");
                System.out.println("PYTHON EXTERNAL FILE LIVE REINDEX VERIFIED");
            }
        }
        if (!found) throw new IllegalStateException("Missing completion " + c[0]);
        System.out.println("MANAGED " + c[0] + " COMPLETION VERIFIED");
    }
}
