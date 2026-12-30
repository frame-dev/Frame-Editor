package ch.framedev.ui;

import ch.framedev.config.Yaml;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

import javax.swing.*;
import java.awt.*;
import java.nio.file.*;
import java.util.List;
import java.util.concurrent.*;
import static org.junit.jupiter.api.Assertions.*;

class SettingsDialogTest {
    @TempDir static Path home;

    @BeforeAll static void isolatedConfiguration() throws Exception {
        String original = System.getProperty("user.home");
        try {
            System.setProperty("user.home", home.toString());
            Yaml.install();
        } finally {
            System.setProperty("user.home", original);
        }
    }

    @BeforeEach void reset() throws Exception {
        for (String file : List.of("settings", "layout", "keybindings", "runners")) {
            try (var resource = Yaml.openResource(file + ".yml")) {
                Files.copy(resource, Yaml.HOME.resolve(file + ".yml"), StandardCopyOption.REPLACE_EXISTING);
            }
        }
        var prefs = Yaml.read(Yaml.HOME.resolve("settings.yml"));
        prefs.data().put("autoUpdateLanguageServers", false);
        prefs.data().put("languageServers", false);
        prefs.save(Yaml.HOME.resolve("settings.yml"));
    }

    private static <T> T edt(Callable<T> task) throws Exception {
        var future = new FutureTask<>(task);
        SwingUtilities.invokeAndWait(future);
        return future.get(15, TimeUnit.SECONDS);
    }

    private static <T extends JComponent> T component(Container parent, Class<T> type, String accessibleName) {
        for (var child : parent.getComponents()) {
            if (type.isInstance(child)) {
                var candidate = type.cast(child);
                if (accessibleName.equals(candidate.getAccessibleContext().getAccessibleName())) return candidate;
            }
            if (child instanceof Container container) {
                var nested = component(container, type, accessibleName);
                if (nested != null) return nested;
            }
        }
        return null;
    }

    private static JButton button(Container parent, String text) {
        for (var child : parent.getComponents()) {
            if (child instanceof JButton b && text.equals(b.getText())) return b;
            if (child instanceof Container container) {
                var nested = button(container, text);
                if (nested != null) return nested;
            }
        }
        return null;
    }

    @Test void searchMatchesMultipleTermsCaseInsensitively() {
        assertTrue(SettingsDialog.matches("Language Server automatic updates", "server UPDATE"));
        assertFalse(SettingsDialog.matches("Window width", "height width"));
    }

    @Test void searchableSettingsValidateBeforeSavingAndApplyCustomLayout() throws Exception {
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless());
        var editor = edt(() -> new Editor(new String[0]));
        try {
            edt(() -> {
                var dialog = new SettingsDialog(editor);
                try {
                    JTextField search = component(dialog.getContentPane(), JTextField.class, "Search settings");
                    var categories = component(dialog.getContentPane(), JList.class, "Settings categories");
                    assertNotNull(search);
                    assertNotNull(categories);
                    search.setText("autoComplete");
                    assertEquals(1, categories.getModel().getSize());
                    assertEquals("Editor", categories.getModel().getElementAt(0));
                    search.setText("");
                    assertTrue(categories.getModel().getSize() >= 10);

                    var groups = component(dialog.getContentPane(), JList.class, "Toolbar, activity bar and menu groups");
                    var entries = component(dialog.getContentPane(), JList.class, "Ordered commands");
                    groups.setSelectedIndex(1);
                    assertEquals("Activity Bar", groups.getSelectedValue());
                    var expected = new java.util.ArrayList<String>(editor.config.layout.list("activityBar"));
                    assertTrue(expected.size() > 1);
                    String removed = expected.removeFirst();
                    entries.setSelectedIndex(0);
                    var layoutEditor = (Container) SwingUtilities.getAncestorOfClass(WorkbenchLayoutEditor.class, entries);
                    assertNotNull(layoutEditor);
                    // The first Remove is for menu groups, so locate the list controls rather than the group controls.
                    var remove = findEntryRemove(layoutEditor);
                    assertNotNull(remove);
                    remove.doClick();

                    var runner = component(dialog.getContentPane(), JTextArea.class, "File runners YAML");
                    assertNotNull(runner);
                    var file = Yaml.HOME.resolve("runners.yml");
                    String original = Files.readString(file);
                    runner.setText("bad: [");
                    assertThrows(IllegalArgumentException.class, dialog::save);
                    assertEquals(original, Files.readString(file));
                    assertNotEquals(expected, Yaml.read(Yaml.HOME.resolve("layout.yml")).list("activityBar"));
                    var genericIndent = component(dialog.getContentPane(), JSpinner.class, "Tab size");
                    var javaIndent = component(dialog.getContentPane(), JSpinner.class, "Java tab size");
                    genericIndent.setValue(3);
                    javaIndent.setValue(2);
                    var yamlIndent = component(dialog.getContentPane(), JSpinner.class, "YAML indentation (spaces)");
                    assertEquals(2,yamlIndent.getValue()); yamlIndent.setValue(3);
                    component(dialog.getContentPane(), JCheckBox.class, "Insert spaces instead of tabs").doClick();
                    component(dialog.getContentPane(), JCheckBox.class, "Java: insert spaces instead of tabs").doClick();
                    String custom = "# custom comments stay intact\ntxt: [echo]\n";
                    runner.setText(custom);
                    dialog.save();
                    assertEquals(custom, Files.readString(file));
                    assertEquals(List.of("echo"), editor.config.runners.forFile(Path.of("sample.txt")));
                    assertEquals(expected, editor.config.layout.list("activityBar"));
                    assertFalse(editor.config.layout.list("activityBar").contains(removed));
                    assertTrue(Yaml.read(Yaml.HOME.resolve("layout.yml")).flag("workbenchCustomized"));
                    Path project = Files.createDirectories(home.resolve("indent-project"));
                    var textFile = Files.writeString(project.resolve("sample.txt"), "text");
                    var javaFile = Files.writeString(project.resolve("Sample.java"), "class Sample {}");
                    editor.open(textFile);
                    assertEquals(3, editor.current().area.getTabSize());
                    assertTrue(editor.current().area.getTabsEmulated());
                    editor.open(javaFile);
                    assertEquals(2, editor.current().area.getTabSize());
                    assertFalse(editor.current().area.getTabsEmulated());
                    var yamlFile=Files.writeString(project.resolve("sample.yaml"),"root: true");
                    editor.open(yamlFile); assertEquals(3,editor.current().area.getTabSize()); assertTrue(editor.current().area.getTabsEmulated());
                } finally { dialog.dispose(); }
                return null;
            });
        } finally {
            edt(() -> { editor.dispose(); return null; });
            ch.framedev.editor.LanguageServers.awaitShutdowns();
        }
    }

    private static JButton findEntryRemove(Container layoutEditor) {
        // Find the Remove button in the same control row as Move down.
        for (var child : layoutEditor.getComponents()) {
            if (!(child instanceof Container nested)) continue;
            var siblings = nested.getComponents();
            boolean move = java.util.Arrays.stream(siblings).anyMatch(c -> c instanceof JButton b && "Move down".equals(b.getText()));
            if (move) return button(nested, "Remove");
            var found = findEntryRemove(nested);
            if (found != null) return found;
        }
        return null;
    }
}
