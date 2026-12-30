package ch.framedev.ui;

import ch.framedev.config.Config;
import ch.framedev.config.Platform;
import ch.framedev.config.Yaml;

import java.awt.*;
import java.awt.event.*;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.List;

import javax.swing.*;

final class SettingsDialog extends JDialog {
    private final Editor editor;
    private final Config draft;
    private final JTabbedPane pages = new JTabbedPane();
    private final Map<Path, String> originals = new LinkedHashMap<>();
    private final List<JSpinner> spinners = new ArrayList<>();
    private JPanel rows;
    private final JTextField shell = new JTextField();

    SettingsDialog(Editor editor) throws IOException {
        super(editor, "Settings", true);
        this.editor = editor;
        draft = new Config(editor.actions.keySet(), false);
        for (var name : List.of("settings", "layout", "keybindings")) {
            var path = Yaml.HOME.resolve(name + ".yml");
            originals.put(path, Files.readString(path));
        }
        var prefs = draft.settings;
        page("Editor", "Choose editor defaults. Java always uses four spaces per indent.");
        var theme = new ThemePicker(draft);
        theme.addActionListener(e -> prefs.data().put("theme", theme.getSelectedItem()));
        row("Theme", theme);
        number("Tab size", prefs, "tabSize", 1, 16);
        toggle("Word wrap", prefs, "wordWrap");
        toggle("Line numbers", prefs, "lineNumbers");
        toggle("Code folding", prefs, "folding");
        toggle("Suggest as you type", prefs, "autoComplete");
        toggle("Use local language servers", prefs, "languageServers");
        toggle("Automatically install and update enabled language servers", prefs, "autoUpdateLanguageServers");
        toggle("Ctrl + wheel zoom", prefs, "zoomWithCtrl");

        page("Display", "Choose what appears alongside your code.");
        toggle("Breadcrumbs", prefs, "breadcrumbs");
        toggle("Minimap", prefs, "minimap");
        toggle("Rainbow brackets", prefs, "rainbow");
        toggle("Indent guides", prefs, "guides");
        page("Workspace", "Set the window size and arrange the explorer.");
        number("Window width", prefs, "width", 500, 10000);
        number("Window height", prefs, "height", 350, 10000);
        toggle("Show explorer", draft.layout, "explorer");
        var side = new JComboBox<>(new String[] {"Left", "Right"});
        side.setSelectedIndex(draft.layout.str("explorerSide").equals("left") ? 0 : 1);
        side.addActionListener(
                e ->
                        draft.layout
                                .data()
                                .put(
                                        "explorerSide",
                                        side.getSelectedIndex() == 0 ? "left" : "right"));
        row("Explorer position", side);
        number("Explorer width", draft.layout, "explorerWidth", 80, 2000);
        toggle("Show status bar", draft.layout, "status");
        toggle("Restore session", prefs, "restoreSession");
        toggle("Autosave recovery copies", prefs, "autosave");

        page("Terminal", "Leave the shell blank to use your system default.");
        shell.setText((String) prefs.data().get("shell"));
        shell.putClientProperty("JTextField.placeholderText", "System shell");
        var path = new JPanel(new BorderLayout(6, 0));
        path.add(shell);
        var browse = new JButton("Browse…");
        browse.addActionListener(
                e -> {
                    var chooser = new JFileChooser();
                    if (chooser.showOpenDialog(this) == JFileChooser.APPROVE_OPTION)
                        shell.setText(chooser.getSelectedFile().getAbsolutePath());
                });
        path.add(browse, BorderLayout.EAST);
        row("Shell executable", path);
        var folder = new JComboBox<>(new String[] {"Project folder", "Active file’s folder"});
        folder.setSelectedIndex(prefs.flag("terminalUseFileDirectory") ? 1 : 0);
        folder.addActionListener(
                e -> prefs.data().put("terminalUseFileDirectory", folder.getSelectedIndex() == 1));
        row("New terminals start in", folder);
        number("Font size", prefs, "terminalFontSize", 8, 72);

        page("Shortcuts", Platform.LINUX
                ? "Select a field and press a shortcut. Backspace clears it. Ctrl+Shift+Space is an optional completion fallback if unassigned."
                : "Select a field and press a shortcut. Backspace clears it.");
        editor.actions.forEach(
                (id, action) -> row(action.getValue(Action.NAME).toString(), shortcut(id)));

        var body = new JPanel(new BorderLayout(0, 14));
        body.setBorder(BorderFactory.createEmptyBorder(16, 18, 14, 18));
        body.add(Workspace.label("Settings", 21, Font.BOLD), BorderLayout.NORTH);
        body.add(pages);
        var buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 0));
        var cancel = new JButton("Cancel");
        cancel.addActionListener(e -> dispose());
        var save = new JButton("Save changes");
        save.addActionListener(
                e -> {
                    try {
                        save();
                    } catch (Exception ex) {
                        JOptionPane.showMessageDialog(
                                this, ex.getMessage(), "Settings", JOptionPane.ERROR_MESSAGE);
                    }
                });
        buttons.add(cancel);
        buttons.add(save);
        body.add(buttons, BorderLayout.SOUTH);
        setContentPane(body);
        setDefaultCloseOperation(DISPOSE_ON_CLOSE);
        getRootPane().setDefaultButton(save);
        getRootPane()
                .registerKeyboardAction(
                        e -> dispose(),
                        KeyStroke.getKeyStroke("ESCAPE"),
                        JComponent.WHEN_IN_FOCUSED_WINDOW);
        setSize(570, 505);
        setMinimumSize(new Dimension(485, 330));
        setLocationRelativeTo(editor);
    }

    private void page(String title, String description) {
        var page = new JPanel(new BorderLayout(0, 16));
        page.setBorder(BorderFactory.createEmptyBorder(16, 12, 14, 12));
        var note = new JLabel(description);
        note.setForeground(UIManager.getColor("Frame.muted"));
        page.add(note, BorderLayout.NORTH);
        rows = new JPanel(new GridLayout(0, 1, 0, 10));
        var form = new JPanel(new BorderLayout());
        form.add(rows, BorderLayout.NORTH);
        page.add(form);
        var scroll = new JScrollPane(page);
        scroll.setBorder(null);
        scroll.getVerticalScrollBar().setUnitIncrement(18);
        pages.addTab(title, scroll);
    }

    private void row(String title, JComponent control) {
        var row = new JPanel(new GridLayout(1, 2, 12, 0));
        var label = new JLabel(title);
        label.setLabelFor(control);
        row.add(label);
        row.add(control);
        rows.add(row);
    }

    private void toggle(String title, Yaml file, String key) {
        var check = new JCheckBox();
        check.setSelected(file.flag(key));
        check.getAccessibleContext().setAccessibleName(title);
        check.addActionListener(e -> file.data().put(key, check.isSelected()));
        row(title, check);
    }

    private void number(String title, Yaml file, String key, int min, int max) {
        var spinner = new JSpinner(new SpinnerNumberModel(file.number(key, min, max), min, max, 1));
        spinner.setEditor(new JSpinner.NumberEditor(spinner, "0"));
        spinner.addChangeListener(e -> file.data().put(key, spinner.getValue()));
        spinners.add(spinner);
        row(title, spinner);
    }

    private JTextField shortcut(String id) {
        var field =
                new JTextField(
                        draft.keys.data().containsKey(id)
                                ? Workspace.shortcut(Platform.shortcut(draft.keys.str(id)))
                                : "");
        field.setEditable(false);
        field.putClientProperty("JTextField.placeholderText", "Unassigned");
        field.addKeyListener(
                new KeyAdapter() {
                    @Override
                    public void keyPressed(KeyEvent event) {
                        int key = event.getKeyCode();
                        if (key == KeyEvent.VK_ESCAPE || key == KeyEvent.VK_TAB) return;
                        event.consume();
                        if (key == KeyEvent.VK_BACK_SPACE && event.getModifiersEx() == 0) {
                            draft.keys.data().remove(id);
                            field.setText("");
                            return;
                        }
                        if (key == KeyEvent.VK_CONTROL
                                || key == KeyEvent.VK_ALT
                                || key == KeyEvent.VK_SHIFT
                                || key == KeyEvent.VK_META
                                || key == KeyEvent.VK_ALT_GRAPH) return;
                        var stroke = KeyStroke.getKeyStrokeForEvent(event);
                        draft.keys.data().put(id, stroke.toString());
                        field.setText(Workspace.shortcut(stroke));
                    }
                });
        return field;
    }

    void save() throws Exception {
        for (var spinner : spinners) spinner.commitEdit();
        String program = shell.getText().strip();
        if (!program.isEmpty()
                && (!Path.of(program).isAbsolute()
                        || !Files.isRegularFile(Path.of(program))
                        || !Files.isExecutable(Path.of(program))))
            throw new IllegalArgumentException("Choose an executable shell using its full path.");
        draft.settings.data().put("shell", program);
        draft.savePreferences(editor.actions.keySet(), originals);
        dispose();
        editor.reload();
    }
}
