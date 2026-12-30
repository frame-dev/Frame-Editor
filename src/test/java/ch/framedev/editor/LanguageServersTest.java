package ch.framedev.editor;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import org.eclipse.lsp4j.Position;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;

import javax.swing.SwingUtilities;

class LanguageServersTest {
    private static void requireServer(boolean available, String message) {
        if ("true".equalsIgnoreCase(System.getenv("FRAME_REQUIRE_LSP_TESTS")))
            assertTrue(available, message);
        else assumeTrue(available, message);
    }

    private static void requireExecutable(String name) {
        try {
            ch.framedev.config.Runners.executable(name);
        } catch (java.io.IOException missing) {
            requireServer(false, "Install " + name + ": " + missing.getMessage());
        }
    }

    @Test
    void javaPackageInitialization(@TempDir Path project) throws Exception {
        Path folder = Files.createDirectories(project.resolve("src/main/java/ch/framedev"));
        Path file =
                Files.writeString(
                        folder.resolve("Main.java"), "package ch.framedev; public class Main {}");
        assertEquals(project, LanguageServers.javaWorkspace(file, folder));
        assertEquals(project, LanguageServers.javaWorkspace(file, project));
        String root = project.toUri().toString();
        String uri = file.toUri().toString();
        var options = LanguageServers.javaOptions(root, uri);
        assertEquals(List.of(root), options.get("workspaceFolders"));
        assertEquals(List.of(uri), options.get("triggerFiles"));
    }

    @Test
    void bundledJdtUsesNativePlatformConfig(@TempDir Path home) throws Exception {
        Path plugins = Files.createDirectory(home.resolve("plugins"));
        Path launcher = Files.writeString(plugins.resolve("org.eclipse.equinox.launcher_1.8.jar"), "");
        for (String os : List.of("Windows 11", "Mac OS X", "Linux")) {
            String name = os.startsWith("Windows") ? "config_win" : os.startsWith("Mac") ? "config_mac" : "config_linux";
            Path configuration = Files.createDirectory(home.resolve(name));
            Path cache = home.resolve("workspace");
            var cmd = LanguageServers.bundledJdtCommand(home, cache, os);
            assertEquals("java", cmd.getFirst());
            assertEquals(launcher.toString(), cmd.get(cmd.indexOf("-jar") + 1));
            assertTrue(cmd.contains("-Dosgi.sharedConfiguration.area=" + configuration));
            assertEquals(cache.resolve("configuration").toString(), cmd.get(cmd.indexOf("-configuration") + 1));
            assertEquals(cache.resolve("workspace").toString(), cmd.getLast());
        }
    }

    @Test
    void realJdtSuggestsProjectAndLibraryMethods(@TempDir Path root) throws Exception {
        requireServer(BundledJdt.available() || LanguageServers.findJdtHome().isPresent(), "No installed JDT LS");
        var src = Files.createDirectories(root.resolve("src/demo"));
        Files.writeString(src.resolve("Helper.java"),
                "package demo; public class Helper { public String customProjectMethod() { return \"ok\"; } }");
        String text = "package demo; class Main { void ownMethod() {} void run() { new Helper().customPro } }";
        Path file = Files.writeString(src.resolve("Main.java"), text);
        try (var servers = new LanguageServers(); var doc = servers.connect(file, root, "Java", Map.of("java", List.of("jdtls")))) {
            assertNotNull(doc);
            for (String[] scenario : new String[][] {
                    {text, "customPro", "customProjectMethod"},
                    {"package demo; class Main { void ownMethod() {} void run() { this.ownM } }", "ownM", "ownMethod"},
                    {"package demo; class Main { void run() { String value = \"abc\"; value.subs } }", "subs", "substring"}}) {
                int caret = scenario[0].lastIndexOf(scenario[1]) + scenario[1].length();
                boolean found = false;
                for (int attempt = 0; attempt < 8 && !found; attempt++) {
                    var response = doc.query(scenario[0], (service, id) -> service.completion(
                            new org.eclipse.lsp4j.CompletionParams(id, new Position(0, caret))))
                            .get(55, TimeUnit.SECONDS);
                    var items = response == null ? List.<org.eclipse.lsp4j.CompletionItem>of()
                            : response.isLeft() ? response.getLeft() : response.getRight().getItems();
                    found = items.stream().anyMatch(item -> item.getLabel().contains(scenario[2]));
                    if (!found) Thread.sleep(1000);
                }
                assertTrue(found, "Real JDT LS did not suggest " + scenario[2]);
            }
        }
    }

    @Test
    void realPythonAndJavaScriptMethods(@TempDir Path root) throws Exception {
        for (String[] example : new String[][] {
                {"python", "pyright-langserver", "py", "value = 'abc'" + (char)10 + "value.uppe", "upper"},
                {"javascript", "typescript-language-server", "js", "const value = 'abc'; value.subs", "substring"}}) {
            requireExecutable(example[1]);
            Path project = Files.createDirectories(root.resolve(example[0]));
            String text = example[3];
            Path file = Files.writeString(project.resolve("main." + example[2]),text);
            int line = (int) text.chars().filter(c -> c == 10).count(), character = text.length()-text.lastIndexOf(10)-1;
            try (var servers=new LanguageServers();var doc=servers.connect(file,project,example[0],Map.of(example[0],List.of(example[1],"--stdio")))) {
                boolean found=false;
                for(int attempt=0;attempt<5&&!found;attempt++){
                    var response=doc.query(text,(service,id)->service.completion(new org.eclipse.lsp4j.CompletionParams(id,new Position(line,character))))
                        .get(48,TimeUnit.SECONDS);
                    var items=response==null?List.<org.eclipse.lsp4j.CompletionItem>of():response.isLeft()?response.getLeft():response.getRight().getItems();
                    found=items.stream().anyMatch(item->item.getLabel().contains(example[4]));
                    if(!found)Thread.sleep(900);
                }
                assertTrue(found,"Expected "+example[4]+" from "+example[1]);
            }
        }
    }


    @Test
    void realPythonHtmlCssAndPhpExtensions(@TempDir Path root) throws Exception {
        var cases = List.of(
            new String[]{"python","pyright-langserver","py","from helper import Helper\nHelper().custom_frame_m","custom_frame_method"},
            new String[]{"html","vscode-html-language-server","html","<bu","button"},
            new String[]{"css","vscode-css-language-server","css","body { displ","display"},
            new String[]{"php","intelephense","php","<?php\nfunction customFrameMethod(): string { return 'ok'; }\ncustomFrameM","customFrameMethod"}
        );
        for (String[] example : cases) {
            requireExecutable(example[1]);
            Path project = Files.createDirectories(root.resolve(example[0]));
            if (example[0].equals("python")) Files.writeString(project.resolve("helper.py"),
                "class Helper:\n    def custom_frame_method(self) -> str:\n        return 'ok'\n");
            String text = example[3];
            Path file = Files.writeString(project.resolve("main." + example[2]),text);
            int line = (int) text.chars().filter(c -> c == 10).count(), character = text.length()-text.lastIndexOf(10)-1;
            try (var servers=new LanguageServers();var doc=servers.connect(file,project,example[0],Map.of(example[0],List.of(example[1],"--stdio")))) {
                boolean found=false;
                for(int attempt=0;attempt<6&&!found;attempt++){
                    var response=doc.query(text,(service,id)->service.completion(new org.eclipse.lsp4j.CompletionParams(id,new Position(line,character))))
                        .get(48,TimeUnit.SECONDS);
                    var items=response==null?List.<org.eclipse.lsp4j.CompletionItem>of():response.isLeft()?response.getLeft():response.getRight().getItems();
                    found=items.stream().anyMatch(item->item.getLabel().contains(example[4]));
                    if(!found)Thread.sleep(900);
                }
                assertTrue(found,"Expected "+example[4]+" from "+example[1]);
                System.out.println("LSP VERIFIED: "+example[0]+" -> "+example[4]);
            }
        }
    }


    @Test
    void realPyrightReturnsHierarchicalDocumentSymbols(@TempDir Path root) throws Exception {
        requireExecutable("pyright-langserver");
        String text="class Helper:\n    def custom_method(self) -> str:\n        return 'ok'\n";
        Path file=Files.writeString(root.resolve("main.py"),text);
        try (var servers=new LanguageServers();var doc=servers.connect(file,root,"python",Map.of("python",List.of("pyright-langserver","--stdio")))){
            boolean found=false;
            for(int attempt=0;attempt<5&&!found;attempt++){
                var symbols=doc.query(text,(service,id)->service.documentSymbol(new org.eclipse.lsp4j.DocumentSymbolParams(id))).get(30,TimeUnit.SECONDS);
                if(symbols!=null)for(var symbol:symbols)if(symbol.isRight()&&"Helper".equals(symbol.getRight().getName())){
                    var children=symbol.getRight().getChildren();
                    found=children!=null&&children.stream().anyMatch(child->child.getName().equals("custom_method"));
                }
                if(!found)Thread.sleep(500);
            }
            assertTrue(found,"Pyright should return class with nested method");
        }
    }

    @Test
    void completionUsesCurrentTextAndUtf16Positions(@TempDir Path root) throws Exception {
        Path python;
        try { python = ch.framedev.config.Runners.executable("python3"); }
        catch (java.io.IOException ex) {
            try { python = ch.framedev.config.Runners.executable("python"); }
            catch (java.io.IOException missing) { requireServer(false, "Python not installed"); return; }
        }
        // A small stdio peer makes this test independent of the user's installed servers.
        var script =
                Files.writeString(
                        root.resolve("mock server.py"),
                        """
                        import sys, json
                        stream = sys.stdin.buffer
                        while True:
                            header = stream.readline()
                            if not header:
                                break
                            size = int(header.split(b':')[1])
                            while stream.readline().strip():
                                pass
                            msg = json.loads(stream.read(size))
                            method = msg['method']
                            result = None
                            if method == 'initialize':
                                result = {'capabilities': {'textDocumentSync': 2, 'completionProvider': {}}}
                            elif method == 'textDocument/didOpen':
                                text = msg['params']['textDocument']['text']
                            elif method == 'textDocument/didChange':
                                change = msg['params']['contentChanges'][0]
                                assert change['range']['end'] == {'line': 1, 'character': 3}
                                text = change['text']
                            elif method == 'textDocument/completion':
                                pos = msg['params']['position']
                                result = [{'label': text + str(pos['character'])}]
                            elif method == 'exit':
                                break
                            if 'id' in msg:
                                data = json.dumps({'jsonrpc':'2.0','id':msg['id'],'result':result})
                                sys.stdout.write(f'Content-Length: {len(data)}\\r\\n\\r\\n{data}')
                                sys.stdout.flush()
                        """);
        var commands = Map.of("example", List.of(python.toString(), script.toString()));
        var file = Files.writeString(root.resolve("source.exm"), "saved");
        try (var servers = new LanguageServers();
                var document = servers.connect(file, root, "Example", commands)) {
            var responses = new LinkedBlockingQueue<String>();
            for (String text : List.of("a\n😀.", "b\n😀.")) {
                document.request(
                        text,
                        new Position(1, 3),
                        items -> {
                            if (SwingUtilities.isEventDispatchThread())
                                responses.add(items.getFirst().getLabel());
                        });
                assertEquals(text + "3", responses.poll(6, TimeUnit.SECONDS));
            }
            assertEquals("saved", Files.readString(file));
        }
    }
}
