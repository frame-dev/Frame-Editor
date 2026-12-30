package ch.framedev.ui;

import ch.framedev.config.Yaml;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import javax.swing.*;
import java.awt.GraphicsEnvironment;
import java.nio.file.Path;
import static org.junit.jupiter.api.Assertions.*;

class StartupDeferredTest {
    @TempDir static Path home;
    @BeforeAll static void configuration() throws Exception {
        String old = System.getProperty("user.home");
        try {
            System.setProperty("user.home", home.toString());
            Yaml.install();
            var path = Yaml.HOME.resolve("settings.yml");
            var settings = Yaml.read(path);
            settings.data().put("languageServers", false);
            settings.data().put("autoUpdateLanguageServers", false);
            settings.save(path);
        } finally { System.setProperty("user.home", old); }
    }

    @Test void hiddenOutlineIsDeferredAndFirstUseKeepsCurrentTheme() throws Exception {
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless());
        SwingUtilities.invokeAndWait(() -> {
            Editor editor = null;
            try {
                editor = new Editor(new String[0]);
                assertFalse(editor.navigation.structureInitialized());
                editor.open(null);
                editor.current().area.setText("class Sample {}");
                assertFalse(editor.navigation.structureInitialized());
                var light = editor.config.themes.get("Light");
                editor.config.theme = light;
                editor.apply(light);
                assertFalse(editor.navigation.structureInitialized());
                editor.actions.get("structure").actionPerformed(null);
                assertTrue(editor.navigation.structureInitialized());
                var panel = editor.navigation.structurePanel();
                assertEquals(light.color("sidebar"), panel.getBackground());
                assertTrue(editor.navigation.structureVisible());
                editor.actions.get("structure").actionPerformed(null);
                assertFalse(editor.navigation.structureVisible());
                editor.actions.get("structure").actionPerformed(null);
                assertSame(panel, editor.navigation.structurePanel());
                assertTrue(editor.navigation.structureVisible());
            } catch (Exception ex) { throw new AssertionError(ex); }
            finally { if (editor != null) editor.dispose(); }
        });
    }
}
