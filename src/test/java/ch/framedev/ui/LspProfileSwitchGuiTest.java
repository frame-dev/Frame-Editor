package ch.framedev.ui;

import ch.framedev.config.Yaml;
import ch.framedev.editor.LanguageServers;
import org.eclipse.lsp4j.CompletionParams;
import org.eclipse.lsp4j.Position;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.io.TempDir;

import javax.swing.SwingUtilities;
import javax.tools.ToolProvider;
import java.awt.GraphicsEnvironment;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.List;
import java.util.concurrent.*;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;

import static org.junit.jupiter.api.Assertions.*;

class LspProfileSwitchGuiTest {
    @TempDir Path home;
    private static <T> T edt(Callable<T> task) throws Exception {
        var future = new FutureTask<T>(task);
        SwingUtilities.invokeAndWait(future);
        return future.get();
    }

    @Test void profileSwitchRetiresOldTransportAndPreservesUnsavedBuffer() throws Exception {
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless());
        var compiler = ToolProvider.getSystemJavaCompiler();
        Assumptions.assumeTrue(compiler != null);
        String original = System.getProperty("user.home");
        try {
            System.setProperty("user.home", home.toString());
            Yaml.install();
        } finally { System.setProperty("user.home", original); }
        Path settings = Yaml.HOME.resolve("settings.yml");
        Files.writeString(settings, Files.readString(settings).replace("autoUpdateLanguageServers: true", "autoUpdateLanguageServers: false"));
        Path servers = Yaml.HOME.resolve("servers.yml");
        // Exercise Windows-style line endings on every platform. The original
        // text replacement missed CRLF, leaving the real Pyright command in the
        // fixture and preventing the contributed server from being selected.
        Files.writeString(servers, Files.readString(servers).replace("\r\n", "\n").replace("\n", "\r\n"));
        var serverConfig = new java.util.LinkedHashMap<>(Yaml.read(servers).data());
        assertEquals(List.of("pyright-langserver", "--stdio"), serverConfig.remove("python"));
        Files.writeString(servers, new com.google.gson.Gson().toJson(serverConfig));
        assertFalse(Yaml.read(servers).data().containsKey("python"));
        Path directory = Files.createDirectories(Yaml.HOME.resolve("extensions"));
        Path classes = Files.createDirectory(home.resolve("classes"));
        Path project = Files.createDirectory(home.resolve("project"));
        Path log = project.resolve("launch.log");
        Path source = Files.writeString(project.resolve("demo.py"), "# saved\n");
        Path plugin = Files.writeString(home.resolve("LspProfileFixture.java"), """
                package sample;
                import ch.framedev.extensions.*;
                public class LspProfileFixture implements FrameExtension {
                    public String id() { return "test.lsp.profile"; }
                    public String name() { return "LSP profile fixture"; }
                    public void activate(ExtensionContext context) {
                        context.registerLanguageServer("python", java.util.List.of(
                            System.getProperty("frame.test.profile.java"), "-cp",
                            System.getProperty("surefire.test.class.path", System.getProperty("java.class.path")),
                            "ch.framedev.editor.CrashLspFixture", System.getProperty("frame.test.profile.log"),
                            "completionCancellation"));
                    }
                }
                """);
        assertEquals(0, compiler.run(null, null, null, "--release", "25", "-cp",
                System.getProperty("java.class.path"), "-d", classes.toString(), plugin.toString()));
        try (var jar = new JarOutputStream(Files.newOutputStream(directory.resolve("lsp-profile-fixture.jar")))) {
            jar.putNextEntry(new JarEntry("sample/LspProfileFixture.class"));
            Files.copy(classes.resolve("sample/LspProfileFixture.class"), jar);
            jar.closeEntry();
            jar.putNextEntry(new JarEntry("META-INF/services/ch.framedev.extensions.FrameExtension"));
            jar.write("sample.LspProfileFixture".getBytes(StandardCharsets.UTF_8));
            jar.closeEntry();
        }
        System.setProperty("frame.test.profile.java", Path.of(System.getProperty("java.home"), "bin",
                System.getProperty("os.name").startsWith("Windows") ? "java.exe" : "java").toString());
        System.setProperty("frame.test.profile.log", log.toString());
        Editor editor = edt(() -> { var e = new Editor(new String[0]); e.setVisible(true); return e; });
        try {
            var field = Editor.class.getDeclaredField("extensions");
            field.setAccessible(true);
            var host = (ExtensionHost) field.get(editor);
            var tab = edt(() -> {
                editor.folder(project);
                editor.config.settings.data().put("autoComplete", false);
                host.enableExtension("lsp-profile-fixture.jar");
                assertEquals(List.of(System.getProperty("frame.test.profile.java"), "-cp",
                        System.getProperty("surefire.test.class.path", System.getProperty("java.class.path")),
                        "ch.framedev.editor.CrashLspFixture", log.toString(), "completionCancellation"),
                        editor.config.servers.get("python"), "Test must use the contributed fixture, not a host LSP");
                editor.open(source);
                return editor.current();
            });
            var first = edt(() -> tab.server);
            assertNotNull(first);
            var initial = first.query("# initial", (svc, id) -> svc.completion(
                    new CompletionParams(id, new Position(0, 4)))).get(15, TimeUnit.SECONDS);
            assertNotNull(initial);
            assertTrue(initial.isLeft(), "Fixture must return its expected wire completion list");
            assertTrue(initial.getLeft().stream().anyMatch(i -> i.getLabel().equals("launch1")));
            long firstPid = Long.parseLong(Files.readAllLines(log).getFirst());
            String unsaved = "# unsaved slowResponse";
            var callbacks = new CopyOnWriteArrayList<String>();
            edt(() -> {
                tab.area.setText(unsaved);
                first.request(unsaved, new Position(0, unsaved.length()), items -> callbacks.add("stale"), error -> callbacks.add("stale error"));
                return null;
            });
            Path events = log.resolveSibling("launch.log.events");
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
            while (!Files.exists(events) || !Files.readString(events).contains("start:" + unsaved)) {
                assertTrue(System.nanoTime() < deadline, "Slow request did not start before profile switch");
                Thread.sleep(30);
            }
            edt(() -> {
                host.createProfile("No LSP extension", false);
                assertEquals("No LSP extension", host.activeProfile());
                assertFalse(host.languageEnabled("python"));
                assertNull(tab.server);
                assertEquals(unsaved, tab.area.getText());
                return null;
            });
            LanguageServers.awaitShutdowns();
            assertFalse(ProcessHandle.of(firstPid).map(ProcessHandle::isAlive).orElse(false));
            assertFalse(first.available());
            edt(() -> { host.selectProfile("Default"); return null; });
            var second = edt(() -> tab.server);
            assertNotNull(second);
            assertNotSame(first, second);
            assertEquals(unsaved, edt(() -> tab.area.getText()));
            String revised = "# still unsaved";
            edt(() -> { tab.area.setText(revised); return null; });
            var reply = second.query(revised, (svc, id) -> svc.completion(
                    new CompletionParams(id, new Position(0, revised.length())))).get(15, TimeUnit.SECONDS);
            assertNotNull(reply);
            assertTrue(reply.isLeft(), "Reactivated fixture must return its expected wire completion list");
            assertEquals(List.of("launch2", "docs:" + revised), reply.getLeft().stream().map(i -> i.getLabel()).toList());
            edt(() -> null);
            assertTrue(callbacks.isEmpty(), "Old profile response or error reached the editor: " + callbacks);
            assertEquals("# saved\n", Files.readString(source));
            assertEquals(2, Files.readAllLines(log).size());
        } finally {
            edt(() -> { editor.dispose(); return null; });
            LanguageServers.awaitShutdowns();
            System.clearProperty("frame.test.profile.java");
            System.clearProperty("frame.test.profile.log");
        }
        for (String pid : Files.readAllLines(log))
            assertFalse(ProcessHandle.of(Long.parseLong(pid)).map(ProcessHandle::isAlive).orElse(false));
        System.out.println("LSP PROFILE SWITCH VERIFIED: two owned server launches retired, stale request rejected, unsaved text preserved");
    }
}
