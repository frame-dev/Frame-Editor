import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import ch.framedev.config.*;
import ch.framedev.editor.*;
import org.eclipse.lsp4j.*;

/** Native CI smoke tests: an isolated installation must provide real LSP completion. */
public class ManagedLspSmoke {
    public static void main(String[] args) throws Exception {
        Path home = Files.createTempDirectory("frame-managed-lsp-ci-").toRealPath();
        System.setProperty("user.home", home.toString());
        Yaml.install();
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
        String formatted = SourceFormatter.pythonFormat("class Example:\n def total(self,x,y):\n  return x+y\n",true);
        if (!formatted.contains("    def total(self, x, y):") || !formatted.contains("        return x + y")) throw new IllegalStateException("Python formatting failed");
        System.out.println("PYTHON FORMATTING VERIFIED");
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
