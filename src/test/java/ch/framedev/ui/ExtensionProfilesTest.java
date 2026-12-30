package ch.framedev.ui;

import ch.framedev.config.Yaml;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

import javax.swing.SwingUtilities;
import java.awt.GraphicsEnvironment;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.List;
import java.util.Map;
import java.util.concurrent.FutureTask;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import javax.tools.ToolProvider;

import static org.junit.jupiter.api.Assertions.*;

class ExtensionProfilesTest {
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

    @Test void migratesLegacyAndPersistsIndependentCustomProfiles(@TempDir Path root) throws Exception {
        String hash = "a".repeat(64);
        String old = "python.jar\t" + hash + "\n../untrusted.jar\t" + hash + "\n";
        Path legacy = Files.writeString(root.resolve("enabled.txt"), old);
        var profiles = ExtensionProfiles.open(root);
        assertEquals("Default", profiles.active());
        assertEquals(Map.of("python.jar", hash), profiles.enabled());
        assertEquals(old, Files.readString(legacy));
        profiles.create("My web tools", false);
        assertTrue(profiles.enabled().isEmpty());
        profiles.enable("web.jar", "b".repeat(64));
        profiles.create("My copy", true);
        profiles.disable("web.jar");
        assertTrue(profiles.enabled().isEmpty());
        profiles.rename("Custom tooling");
        profiles.select("Default");
        assertEquals(Map.of("python.jar", hash), profiles.enabled());
        var reloaded = ExtensionProfiles.open(root);
        assertEquals("Default", reloaded.active());
        assertEquals(List.of("Default", "My web tools", "Custom tooling"), reloaded.names());
        reloaded.select("My web tools");
        assertEquals(Map.of("web.jar", "b".repeat(64)), reloaded.enabled());
        assertThrows(IllegalArgumentException.class, () -> reloaded.create("default", true));
        reloaded.deleteActive();
        assertEquals("Default", reloaded.active());
        assertEquals(List.of("Default", "Custom tooling"), ExtensionProfiles.open(root).names());
    }

    @Test void invalidManifestDoesNotFallBackToStaleLegacyTrust(@TempDir Path root) throws IOException {
        Files.writeString(root.resolve("enabled.txt"), "old.jar\t" + "a".repeat(64));
        Path current = Files.writeString(root.resolve("profiles.json"), "{\"schema\":1,\"profiles\":{}}");
        assertThrows(IOException.class, () -> ExtensionProfiles.open(root));
        assertEquals("{\"schema\":1,\"profiles\":{}}", Files.readString(current));
    }

    @Test void profileSwitchUnloadsAndRestoresRealExtensionContributions(@TempDir Path root) throws Exception {
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless());
        var compiler = ToolProvider.getSystemJavaCompiler();
        Assumptions.assumeTrue(compiler != null);
        Path directory = Files.createDirectory(root.resolve("extensions"));
        Path source = Files.writeString(root.resolve("ProfilePlugin.java"), """
                package sample;
                import ch.framedev.extensions.*;
                public class ProfilePlugin implements FrameExtension {
                    public String id() { return "profiletest"; }
                    public String name() { return "Profile test"; }
                    public void activate(ExtensionContext context) {
                        context.registerCommand("hello", "Hello", () -> context.replaceSelection("hello profile"));
                        context.registerFormatter("profile-test","Test formatter",(text,width)->text.strip());
                        context.registerNpmLanguageServer("profile-test", java.util.List.of("test-server"),
                            java.util.List.of("test-server@1.0.0"));
                    }
                }
                """);
        Path classes = Files.createDirectory(root.resolve("classes"));
        assertEquals(0, compiler.run(null, null, null, "--release", "25", "-cp",
                System.getProperty("java.class.path"), "-d", classes.toString(), source.toString()));
        Path jar = directory.resolve("profile.jar");
        try (var archive = new JarOutputStream(Files.newOutputStream(jar))) {
            archive.putNextEntry(new JarEntry("sample/ProfilePlugin.class"));
            Files.copy(classes.resolve("sample/ProfilePlugin.class"), archive);
            archive.closeEntry();
            archive.putNextEntry(new JarEntry("META-INF/services/ch.framedev.extensions.FrameExtension"));
            archive.write("sample.ProfilePlugin".getBytes(StandardCharsets.UTF_8));
            archive.closeEntry();
        }
        FutureTask<Void> task = new FutureTask<>(() -> {
            var editor = new Editor(new String[0]);
            try (var host = new ExtensionHost(editor, directory)) {
                host.start();
                host.enableExtension("profile.jar");
                assertEquals("Default", host.activeProfile());
                assertTrue(host.languageEnabled("profile-test"));
                assertEquals(List.of("test-server@1.0.0"), host.languageServerPackages("profile-test"));
                assertEquals(List.of("test-server"), editor.config.servers.get("profile-test"));
                assertEquals(1, host.formatters("profile-test").size());
                var firstAction = editor.actions.get("extension.profiletest.hello");
                assertNotNull(firstAction);
                editor.open(null);
                firstAction.actionPerformed(null);
                assertEquals("hello profile", editor.current().area.getText());
                host.createProfile("Same", true);
                assertSame(firstAction, editor.actions.get("extension.profiletest.hello"));
                host.createProfile("No extensions", false);
                assertFalse(host.languageEnabled("profile-test"));
                assertTrue(host.formatters("profile-test").isEmpty());
                assertFalse(editor.config.servers.containsKey("profile-test"));
                assertFalse(editor.actions.containsKey("extension.profiletest.hello"));
                assertFalse(firstAction.isEnabled());
                // Exercise the actual modal Extensions panel and its profile selector.
                var uiError = new java.util.concurrent.atomic.AtomicReference<Throwable>();
                var switcher = new javax.swing.Timer(100, event -> {
                    for (var window : editor.getOwnedWindows()) {
                        if (window instanceof javax.swing.JDialog dialog && dialog.isShowing()
                                && dialog.getTitle().equals("Extensions")) {
                            try {
                                var selector = findProfileSelector(dialog);
                                assertNotNull(selector);
                                selector.setSelectedItem("Default");
                            } catch (Throwable error) { uiError.set(error); }
                            finally { dialog.dispose(); }
                        }
                    }
                });
                switcher.setRepeats(false);
                switcher.start();
                host.show();
                assertNull(uiError.get());
                assertEquals("Default", host.activeProfile());

                assertTrue(host.languageEnabled("profile-test"));
                assertNotNull(editor.actions.get("extension.profiletest.hello"));
                host.disableExtension("profile.jar");
                host.selectProfile("Same");
                assertTrue(host.languageEnabled("profile-test"));
                assertTrue(Files.isRegularFile(jar));
                host.selectProfile("No extensions");
                // Changed bytes invalidate previously granted profile-specific trust.
                Files.writeString(jar, "changed", StandardOpenOption.APPEND);
                host.selectProfile("Same");
                assertFalse(host.languageEnabled("profile-test"));
                assertFalse(editor.actions.containsKey("extension.profiletest.hello"));
                assertTrue(ExtensionProfiles.open(directory).enabled().containsKey("profile.jar"));
            } finally { editor.dispose(); }
            return null;
        });
        SwingUtilities.invokeAndWait(task);
        task.get();
    }
    private static javax.swing.JComboBox<?> findProfileSelector(java.awt.Container component) {
        for (var child : component.getComponents()) {
            if (child instanceof javax.swing.JComboBox<?> combo
                    && "Active extension profile".equals(combo.getAccessibleContext().getAccessibleName())) return combo;
            if (child instanceof java.awt.Container nested) {
                var result = findProfileSelector(nested);
                if (result != null) return result;
            }
        }
        return null;
    }
}
