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

    @Test void profilePreferencesApplyToActualEditorAndSurviveRestartWithoutChangingGlobalYaml()throws Exception {
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless());
        Path settings=Yaml.HOME.resolve("settings.yml"),keys=Yaml.HOME.resolve("keybindings.yml"),
                layout=Yaml.HOME.resolve("layout.yml"),runners=Yaml.HOME.resolve("runners.yml");
        var before=new java.util.LinkedHashMap<Path,byte[]>();
        for(Path path:List.of(settings,keys,layout,runners))before.put(path,Files.readAllBytes(path));
        var editor=edt(()->new Editor(new String[0]));
        String profile="Profile settings fixture";
        KeyStroke replacement=KeyStroke.getKeyStroke("ctrl alt shift pressed F12");
        KeyStroke sharedKey=edt(()->(KeyStroke)editor.actions.get("complete").getValue(Action.ACCELERATOR_KEY));
        boolean sharedWrap=Yaml.read(settings).flag("wordWrap");
        String sharedTheme=Yaml.read(settings).str("theme");
        String profileTheme=sharedTheme.equals("Light")?"Shades of Purple":"Light";
        try{
            edt(()->{
                var host=host(editor);
                host.createProfile(profile,false);
                assertEquals(ch.framedev.config.ProfilePreferences.EMPTY,editor.profilePreferences());
                var globalSettings=new SettingsDialog(editor);
                try{
                    var search=component(globalSettings.getContentPane(),JTextField.class,"Search settings");
                    search.setText("profile shortcuts");
                    assertNotNull(button(globalSettings.getContentPane(),"Edit profile preferences..."));
                    assertTrue(button(globalSettings.getContentPane(),"Edit profile preferences...").isShowing()||
                            ((JList<?>)component(globalSettings.getContentPane(),JList.class,"Settings categories")).getModel().getSize()>0);
                    button(globalSettings.getContentPane(),"Clear").doClick();
                    assertEquals("",search.getText());
                }finally{globalSettings.dispose();}
                var dialog=new ProfilePreferencesDialog(editor);
                try{
                    var wrap=(JComboBox<?>)named(dialog.getContentPane(),"profileSetting.wordWrap");
                    wrap.setSelectedIndex(sharedWrap?2:1);
                    var theme=(JComboBox<?>)named(dialog.getContentPane(),"profileTheme");
                    theme.setSelectedItem(profileTheme);
                    var custom=(JCheckBox)named(dialog.getContentPane(),"profileCustomShortcuts");
                    assertFalse(custom.isSelected());
                    custom.doClick();
                    var filter=(JTextField)named(dialog.getContentPane(),"profileShortcutSearch");filter.setText("complete");
                    var table=(JTable)named(dialog.getContentPane(),"profileShortcutTable");
                    int row=-1;
                    for(int i=0;i<table.getRowCount();i++)if(table.getValueAt(i,0).equals(editor.actions.get("complete").getValue(Action.NAME))){row=i;break;}
                    assertTrue(row>=0,"Completion command is discoverable");
                    table.setRowSelectionInterval(row,row);
                    var capture=(JTextField)named(dialog.getContentPane(),"profileShortcutCapture");
                    var press=new java.awt.event.KeyEvent(capture,java.awt.event.KeyEvent.KEY_PRESSED,System.currentTimeMillis(),
                            java.awt.event.InputEvent.CTRL_DOWN_MASK|java.awt.event.InputEvent.ALT_DOWN_MASK|java.awt.event.InputEvent.SHIFT_DOWN_MASK,
                            java.awt.event.KeyEvent.VK_F12,java.awt.event.KeyEvent.CHAR_UNDEFINED);
                    for(var listener:capture.getKeyListeners())listener.keyPressed(press);
                    assertEquals(replacement,ch.framedev.config.Platform.shortcut(dialog.draft().shortcuts().get("complete")));
                    dialog.save();
                }finally{dialog.dispose();}
                assertEquals(!sharedWrap,editor.config.settings.flag("wordWrap"));
                assertEquals(profileTheme,editor.config.theme.name());
                assertEquals(replacement,editor.actions.get("complete").getValue(Action.ACCELERATOR_KEY));
                assertEquals("complete",editor.getRootPane().getInputMap(JComponent.WHEN_IN_FOCUSED_WINDOW).get(replacement));
                Path document=Files.writeString(home.resolve("profile-shortcut-fixture.txt"),"profile fixture");
                editor.open(document);
                assertEquals("editor.complete",editor.current().area.getInputMap(JComponent.WHEN_FOCUSED).get(replacement));
                for(var entry:before.entrySet())assertArrayEquals(entry.getValue(),Files.readAllBytes(entry.getKey()),entry.getKey().toString());
                host.selectProfile("Default");
                assertEquals(sharedWrap,editor.config.settings.flag("wordWrap"));
                assertEquals(sharedTheme,editor.config.theme.name());
                assertEquals(sharedKey,editor.actions.get("complete").getValue(Action.ACCELERATOR_KEY));
                host.selectProfile(profile);
                assertEquals(!sharedWrap,editor.config.settings.flag("wordWrap"));
                assertEquals(profileTheme,editor.config.theme.name());
                assertEquals(replacement,editor.actions.get("complete").getValue(Action.ACCELERATOR_KEY));
                return null;
            });
        }finally{edt(()->{editor.dispose();return null;});}
        var reopened=edt(()->new Editor(new String[0]));
        try{
            edt(()->{
                assertEquals(profile,reopened.profileName());
                assertEquals(!sharedWrap,reopened.config.settings.flag("wordWrap"));
                assertEquals(profileTheme,reopened.config.theme.name());
                var backup=Yaml.read(Yaml.HOME.resolve("last-good.yml"));
                assertEquals(sharedWrap,backup.group("settings").flag("wordWrap"));
                assertEquals(sharedTheme,backup.group("settings").str("theme"));
                assertEquals(replacement,reopened.actions.get("complete").getValue(Action.ACCELERATOR_KEY));
                for(var entry:before.entrySet())assertArrayEquals(entry.getValue(),Files.readAllBytes(entry.getKey()));
                var host=host(reopened);
                var original=reopened.profilePreferences();
                assertThrows(IllegalArgumentException.class,()->reopened.saveProfilePreferences(profile,original,
                        new ch.framedev.config.ProfilePreferences(java.util.Map.of(),java.util.Map.of("save","ctrl pressed S","complete","ctrl pressed S"))));
                assertEquals(original,reopened.profilePreferences());
                // Explicitly reset profile preferences to shared values.
                reopened.saveProfilePreferences(profile,original,ch.framedev.config.ProfilePreferences.EMPTY);
                assertEquals(sharedKey,reopened.actions.get("complete").getValue(Action.ACCELERATOR_KEY));
                assertEquals(sharedWrap,reopened.config.settings.flag("wordWrap"));
                host.deleteProfile();
                assertEquals("Default",reopened.profileName());
                return null;
            });
        }finally{edt(()->{reopened.dispose();return null;});ch.framedev.editor.LanguageServers.awaitShutdowns();}
        System.out.println("ACTUAL PROFILE SWITCH, SHORTCUT BINDING, RESTART AND GLOBAL YAML PRESERVATION VERIFIED");
    }

    private static ExtensionHost host(Editor editor)throws Exception {
        var field=Editor.class.getDeclaredField("extensions");field.setAccessible(true);return (ExtensionHost)field.get(editor);
    }

    private static Component named(Container parent,String name){
        for(Component child:parent.getComponents()){
            if(name.equals(child.getName()))return child;
            if(child instanceof Container nested){var found=named(nested,name);if(found!=null)return found;}
        }
        return null;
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
