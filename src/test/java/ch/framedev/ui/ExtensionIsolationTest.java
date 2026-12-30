package ch.framedev.ui;

import ch.framedev.config.Yaml;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

import javax.swing.*;
import javax.tools.ToolProvider;
import java.awt.GraphicsEnvironment;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.FutureTask;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;

import static org.junit.jupiter.api.Assertions.*;

class ExtensionIsolationTest {
    @TempDir static Path home;

    @BeforeAll static void config() throws IOException {
        String original = System.getProperty("user.home");
        try {
            System.setProperty("user.home", home.toString());
            Yaml.install();
            Path settings = Yaml.HOME.resolve("settings.yml");
            Files.writeString(settings, Files.readString(settings).replace("autoUpdateLanguageServers: true",
                    "autoUpdateLanguageServers: false"));
        } finally { System.setProperty("user.home", original); }
    }

    private static Path pack(Path root, Path directory, String name, String source) throws Exception {
        var compiler = ToolProvider.getSystemJavaCompiler();
        Assumptions.assumeTrue(compiler != null);
        Path java = Files.writeString(root.resolve(name + ".java"), source);
        Path classes = Files.createDirectory(root.resolve(name + "-classes"));
        assertEquals(0, compiler.run(null, null, null, "--release", "25", "-cp",
                System.getProperty("java.class.path"), "-d", classes.toString(), java.toString()));
        Path jar = directory.resolve(name + ".jar");
        try (var archive = new JarOutputStream(Files.newOutputStream(jar)); var paths = Files.walk(classes)) {
            for (Path compiled : paths.filter(Files::isRegularFile).toList()) {
                archive.putNextEntry(new JarEntry(classes.relativize(compiled).toString().replace('\\', '/')));
                Files.copy(compiled, archive); archive.closeEntry();
            }
            archive.putNextEntry(new JarEntry("META-INF/services/ch.framedev.extensions.FrameExtension"));
            archive.write(("sample." + name).getBytes(StandardCharsets.UTF_8));
            archive.closeEntry();
        }
        return jar;
    }

    @Test void failingExtensionsCannotPreventHealthyStartupOrCleanup(@TempDir Path root) throws Exception {
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless());
        Path dir = Files.createDirectory(root.resolve("extensions"));
        Path broken = pack(root,dir,"Broken", """
                package sample;
                import ch.framedev.extensions.*;
                public class Broken implements FrameExtension {
                    public String id() { return "broken"; }
                    public String name() { return "Broken"; }
                    public void activate(ExtensionContext c) {
                        System.setProperty("frame.test.broken.attempts", String.valueOf(Integer.parseInt(System.getProperty("frame.test.broken.attempts","0"))+1));
                        c.registerCommand("partial", "Partial", () -> {});
                        c.registerFormatter("broken", "Broken", (source,width)->source);
                        c.registerLanguageServer("broken", java.util.List.of("broken-server"));
                        throw new AssertionError("activation bug");
                    }
                    public void close() { throw new NoClassDefFoundError("missing cleanup class"); }
                }
                """);
        Path badClose = pack(root,dir,"BadClose", """
                package sample;
                import ch.framedev.extensions.*;
                public class BadClose implements FrameExtension {
                    ExtensionContext context;
                    public String id() { return "badclose"; }
                    public String name() { return "Bad close"; }
                    public void activate(ExtensionContext c) {
                        context = c;
                        c.registerCommand("work", "Work", () -> {});
                        c.registerFormatter("badclose", "Bad close", (source,width)->source);
                        c.registerLanguageServer("badclose", java.util.List.of("bad-server"));
                    }
                    public void close() {
                        context.registerCommand("zombie", "Late command", () -> {});
                        throw new AssertionError("cleanup bug");
                    }
                }
                """);
        Path healthy = pack(root,dir,"Healthy", """
                package sample;
                import ch.framedev.extensions.*;
                public class Healthy implements FrameExtension {
                    public String id() { return "healthy"; }
                    public String name() { return "Healthy"; }
                    public void activate(ExtensionContext c) throws Exception {
                        c.registerCommand("hello", "Hello", () -> c.replaceSelection("healthy"));
                        c.registerFormatter("healthy", "Healthy", (source,width)->source.strip());
                        c.registerLanguageServer("healthy", java.util.List.of("healthy-server"));
                    }
                }
                """);
        var profiles = ExtensionProfiles.open(dir);
        for (Path jar : List.of(broken,badClose,healthy))
            profiles.enable(jar.getFileName().toString(), ExtensionHost.digest(jar));

        FutureTask<Void> task = new FutureTask<>(() -> {
            var editor = new Editor(new String[0]);
            try (var host = new ExtensionHost(editor,dir)) {
                long start=System.nanoTime();
                assertDoesNotThrow(host::start);
                System.out.printf("Extension startup (three compiled JARs): %.2f ms%n",(System.nanoTime()-start)/1e6);
                assertFalse(editor.actions.containsKey("extension.broken.partial"));
                assertTrue(host.formatters("broken").isEmpty());
                assertFalse(host.languageEnabled("broken"));
                assertTrue(host.languageEnabled("healthy"));
                assertTrue(host.languageEnabled("badclose"));
                var staleFormatter=host.formatters("badclose").getFirst().formatter();
                editor.open(null);
                editor.actions.get("extension.healthy.hello").actionPerformed(null);
                assertEquals("healthy",editor.current().area.getText());
                start=System.nanoTime();
                assertDoesNotThrow(() -> host.createProfile("Empty",false));
                System.out.printf("Profile cleanup (two active JARs): %.2f ms%n",(System.nanoTime()-start)/1e6);
                assertFalse(editor.actions.containsKey("extension.badclose.zombie"));
                assertFalse(editor.actions.containsKey("extension.badclose.work"));
                assertFalse(editor.actions.containsKey("extension.healthy.hello"));
                assertFalse(host.languageEnabled("healthy"));
                assertFalse(host.languageEnabled("badclose"));
                assertTrue(host.formatters("healthy").isEmpty());
                assertThrows(IllegalStateException.class,()->staleFormatter.format("late",4));
                start=System.nanoTime();
                assertDoesNotThrow(() -> host.selectProfile("Default"));
                System.out.printf("Profile reload (three compiled JARs): %.2f ms%n",(System.nanoTime()-start)/1e6);
                assertEquals("1",System.getProperty("frame.test.broken.attempts"),"Broken plugin repeatedly activated on unrelated profile switch");
                assertDoesNotThrow(()->host.enableExtension("Broken.jar"));
                assertEquals("2",System.getProperty("frame.test.broken.attempts"),"Explicit Enable did not retry");
                assertTrue(host.languageEnabled("healthy"));
            } finally { editor.dispose(); }
            return null;
        });
        SwingUtilities.invokeAndWait(task);
        task.get();
    }

    @Test void manifestReadBenchmark(@TempDir Path root) throws Exception {
        // Construct one realistic stress manifest in a single write, not 2,000 file mutations.
        var manifest = new com.google.gson.JsonObject();
        for(int i=0;i<2000;i++) manifest.addProperty("extension-"+i+".jar","a".repeat(64));
        var names=new com.google.gson.JsonObject();names.add("Default",manifest);
        var doc=new com.google.gson.JsonObject();
        doc.addProperty("schema",1);doc.addProperty("active","Default");doc.add("profiles",names);
        Files.writeString(root.resolve("profiles.json"),doc.toString());
        var profiles=ExtensionProfiles.open(root);
        for(int i=0;i<100;i++) assertTrue(profiles.enabled().containsKey("extension-"+i+".jar"));
        long start=System.nanoTime();
        int found=0;
        for(int i=0;i<2000;i++) if(profiles.enabled().containsKey("extension-"+i+".jar")) found++;
        assertEquals(2000,found);
        System.out.printf("2000 extension-row lookups (2000 trusted JARs): %.2f ms%n",(System.nanoTime()-start)/1e6);
    }
    @Test void missingExtensionsForPreviouslyOmittedLanguagesAreActionable(@TempDir Path project) throws Exception {
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless());
        for(String language:List.of("csharp","dart","kotlin","lua","markdown","ruby","swift","zig"))
            assertTrue(ch.framedev.config.LanguagePacks.forLanguage(language).isPresent(),language);
        Path file=Files.writeString(project.resolve("Missing.kt"),"fun main() {}");
        FutureTask<Void> task=new FutureTask<>(()->{
            var editor=new Editor(new String[0]);
            try {
                editor.openPath(file);
                assertTrue(editor.notifications.history().stream().anyMatch(n->n.title().equals("Kotlin language support") && "Extensions".equals(n.actionLabel())));
                assertNull(editor.current().server);
            } finally {editor.dispose();}
            return null;
        });
        SwingUtilities.invokeAndWait(task);task.get();
    }
}
