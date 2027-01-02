package ch.framedev.ui;

import static ch.framedev.config.InterfaceScale.px;

import ch.framedev.config.Config;
import ch.framedev.config.InterfaceScale;
import ch.framedev.config.Platform;
import ch.framedev.config.Yaml;

import java.awt.*;
import java.awt.event.*;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.List;

import javax.swing.*;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;

/** Searchable settings that edit a local draft and apply only after validation. */
// Runtime-only Swing component; Frame persists data, not the live component graph.
@SuppressWarnings("serial")
final class SettingsDialog extends JDialog {
    private record SettingRow(String search, JPanel panel) {}
    private record Section(String name, String description, JScrollPane page, JPanel rows,
                           List<SettingRow> entries) {}

    private final Editor editor;
    private final Config draft;
    private final JPanel pages = new JPanel(new CardLayout());
    private final DefaultListModel<String> categories = new DefaultListModel<>();
    private final JList<String> categoryList = new JList<>(categories);
    private final JTextField search = new JTextField();
    private final JLabel result = new JLabel();
    private final Map<String, Section> sections = new LinkedHashMap<>();
    private final Map<String,Integer> visibleCounts=new LinkedHashMap<>();
    private final Map<Path, String> originals = new LinkedHashMap<>();
    private final Map<Path, String> advanced = new LinkedHashMap<>();
    private final List<JSpinner> spinners = new ArrayList<>();
    private final Map<String, JTextField> shortcutFields = new LinkedHashMap<>();
    private Section section;
    private final JTextField shell = new JTextField();
    private final JCheckBox autoUpdate = new JCheckBox("Install after clicking Update", UpdateUi.automaticInstall());
    private final String initialWorkbench;
    private final String initialShortcuts;

    SettingsDialog(Editor editor) throws IOException {
        super(editor, "Settings", true);
        this.editor = editor;
        draft = new Config(editor.actions.keySet(), false);
        initialWorkbench = workbenchSnapshot();
        initialShortcuts = draft.keys.dump();
        for (var name : List.of("settings", "layout", "keybindings")) {
            var path = Yaml.HOME.resolve(name + ".yml");
            originals.put(path, Files.readString(path));
        }
        var prefs = draft.settings;

        page("Editor", "Editing defaults and keyboard behavior. Java, XML and YAML have separate indentation controls; YAML always uses spaces.");
        number("Tab size", prefs, "tabSize", 1, 16);
        toggle("Insert spaces instead of tabs", prefs, "spaces");
        number("Java tab size", prefs, "javaTabSize", 1, 16);
        toggle("Java: insert spaces instead of tabs", prefs, "javaSpaces");
        number("YAML indentation (spaces)", prefs, "yamlTabSize", 1, 9);
        number("XML tab size", prefs, "xmlTabSize", 1, 16);
        toggle("XML: insert spaces instead of tabs", prefs, "xmlSpaces");
        toggle("Word wrap", prefs, "wordWrap");
        toggle("Line numbers", prefs, "lineNumbers");
        toggle("Code folding", prefs, "folding");
        toggle("Suggest as you type", prefs, "autoComplete");
        toggle("Java: organize imports on explicit save", prefs, "javaOrganizeImportsOnSave");
        toggle("Ctrl + wheel zoom", prefs, "zoomWithCtrl");

        page("Appearance", "Colors, font, theme and visual aids.");
        var scale=new JComboBox<>(InterfaceScale.STEPS.stream().map(percent->percent+"%").toArray(String[]::new));
        scale.setName("interfaceScale");scale.getAccessibleContext().setAccessibleName("Interface scale");
        scale.setSelectedItem(InterfaceScale.configured(prefs.data().get(InterfaceScale.KEY))+"%");
        scale.addActionListener(event->prefs.data().put(InterfaceScale.KEY,InterfaceScale.STEPS.get(scale.getSelectedIndex())));
        var scaleRow=new JPanel(new BorderLayout(8,0));scaleRow.add(scale);scaleRow.add(button("Reset 100%",()->scale.setSelectedItem("100%")),BorderLayout.EAST);
        row("Interface scale (restart required)",scaleRow,"global UI zoom DPI scaling 50 75 100 125 150 175 200");
        block(new JLabel("<html>Scales the whole Frame interface on next startup, while respecting the display's native DPI. Code-only zoom stays independent.</html>"),"interface scale restart zoom");
        var theme = new ThemePicker(draft);
        theme.addActionListener(e -> prefs.data().put("theme", theme.getSelectedItem()));
        row("Theme", theme, "color design typography dark light");
        row("Edit themes and fonts", button("Theme editor…", () -> openManager("themes")), "custom import export font syntax colors");
        toggle("Breadcrumbs", prefs, "breadcrumbs");
        toggle("Minimap", prefs, "minimap");
        toggle("Rainbow brackets", prefs, "rainbow");
        toggle("Indent guides", prefs, "guides");

        page("Workspace", "Window, sidebar, session and autosave preferences.");
        number("Window width", prefs, "width", 500, 10000);
        number("Window height", prefs, "height", 350, 10000);
        toggle("Show explorer", draft.layout, "explorer");
        var side = new JComboBox<>(new String[] {"Left", "Right"});
        side.setSelectedIndex(draft.layout.str("explorerSide").equals("left") ? 0 : 1);
        side.addActionListener(e -> draft.layout.data().put("explorerSide", side.getSelectedIndex() == 0 ? "left" : "right"));
        row("Explorer position", side, "sidebar");
        number("Explorer width", draft.layout, "explorerWidth", 80, 2000);
        toggle("Show status bar", draft.layout, "status");
        toggle("Restore session", prefs, "restoreSession");
        toggle("Autosave recovery copies", prefs, "autosave");

        page("Workbench", "Customize the ordered toolbar, activity bar and menu groups. Extension commands remain available in the Command Palette.");
        var workbench = new WorkbenchLayoutEditor(draft.layout, editor.actions);
        block(workbench, "menu action toolbar activity bar add remove reorder customize navigation");

        page("Updates", "Check stable GitHub releases at startup. Choose manual download or verified installation on restart.");
        row("Update installation", autoUpdate, "automatic manual download rollback restart");
        row("Check for updates", button("Check now.", () -> openManager("checkUpdates")), "latest release version");
        row("Release notes", button("What's New.", () -> openManager("whatsNew")), "changelog changes");

        page("Memory", "Live Frame Editor heap usage and maximum heap for the next startup.");
        row("Java heap memory", button("Change startup memory...", () -> MemoryIndicator.showSettings(editor, this)), "ram JVM heap maximum limit restart");

        page("Terminal", "Leave the shell blank to use the system shell.");
        shell.setText((String) prefs.data().get("shell"));
        shell.putClientProperty("JTextField.placeholderText", "System shell");
        var path = new JPanel(new BorderLayout(6, 0));
        path.add(shell);
        path.add(button("Browse…", () -> {
            var chooser = new JFileChooser();
            if (chooser.showOpenDialog(this) == JFileChooser.APPROVE_OPTION)
                shell.setText(chooser.getSelectedFile().getAbsolutePath());
        }), BorderLayout.EAST);
        row("Shell executable", path, "path bash zsh powershell cmd");
        var folder = new JComboBox<>(new String[] {"Project folder", "Active file's folder"});
        folder.setSelectedIndex(prefs.flag("terminalUseFileDirectory") ? 1 : 0);
        folder.addActionListener(e -> prefs.data().put("terminalUseFileDirectory", folder.getSelectedIndex() == 1));
        row("New terminals start in", folder, "cwd working directory");
        number("Font size", prefs, "terminalFontSize", 8, 72);

        page("Language Servers", "Language server behavior and configurable stdio launch commands.");
        toggle("Use local language servers", prefs, "languageServers");
        toggle("Automatically install and update enabled language servers", prefs, "autoUpdateLanguageServers");
        rawFiles("Server commands", "Each language maps to an executable and arguments. Omit a mapping to use an extension default where available; enable or disable language support in Extensions.", List.of(Yaml.HOME.resolve("servers.yml")));
        row("Language server manager", button("Manage servers…", () -> openManager("servers")), "install update");

        page("Runners & Tools", "Customize executable locations and file-type run commands.");
        rawFiles("File runners", "Map an extension to a non-empty list of command arguments. Frame appends the active file path.", List.of(Yaml.HOME.resolve("runners.yml")));
        rawFiles("Executable overrides", "Map the tool name to its full absolute executable path. Existing commands are not run when saving.", List.of(Yaml.HOME.resolve("executables.yml")));
        row("Project run configurations", button("Run configurations…", () -> openManager("runConfig")), "run debug configuration java maven gradle");

        page("Completion & Syntax", "Local suggestions, snippets and custom syntax definitions.");
        rawFiles("Completion vocabulary", "Configure keywords, snippets and members by language. Legacy | marks the caret; structured body/format/indent supports numbered tab stops and relative indentation.", List.of(Yaml.HOME.resolve("completions.yml")));
        rawFiles("Syntax definitions", "Edit installed language rules. Invalid regular expressions or duplicate extensions are rejected.", Yaml.files("languages"));

        page("Themes & Icons", "Advanced YAML for installed themes, syntax colors and file icon mappings.");
        rawFiles("Theme definitions", "Edit existing theme fonts, color palette and component appearance. Use the Theme editor to create or import new themes.", Yaml.files("themes"));
        rawFiles("File icons", "Map file extensions to icon names. Leave unmapped extensions on the default glyph.", List.of(Yaml.HOME.resolve("icons.yml")));
        row("File icon picker", button("Choose file icons…", () -> openManager("icons")), "file extension icons");

        row("Open configuration folder", button("Show configuration files…", () -> openManager("config")), "new custom syntax configurations file folder");

        page("Extensions & Profiles", "Installed extensions are shared. Each profile controls which ones are enabled and can opt in to its own editor settings and shortcuts.");
        row("Active profile preferences",button("Edit profile preferences...",this::openProfilePreferences),
                "profile specific settings theme keyboard shortcuts keybindings inheritance word wrap line numbers editor");
        block(new JLabel("<html>Settings in this window are shared. A profile may override selected editor preferences and use a separate shortcut map.</html>"),"shared global profile settings");
        row("Manage extensions and profiles", button("Open Extensions…", () -> openManager("extensions")), "profile create rename select switch install enable disable remove");

        page("Shortcuts", Platform.LINUX
                ? "Focus a field and press a shortcut. Backspace clears it. Ctrl+Shift+Space is an optional completion fallback if unassigned."
                : "Focus a field and press a shortcut. Backspace clears it. Duplicate assignments are rejected before saving.");
        editor.actions.forEach((id, action) -> {
            if (!id.startsWith("extension.")) {
                var label = String.valueOf(action.getValue(Action.NAME)).replaceFirst("\\.$", "");
                row(label, shortcut(id), id + " keyboard keybinding");
            }
        });

        var body = new JPanel(new BorderLayout(0, px(13)));
        body.setBorder(BorderFactory.createEmptyBorder(px(17), px(18), px(14), px(18)));
        var header = new JPanel(new BorderLayout(px(14), 0));
        header.add(Workspace.label("Settings", 23, Font.BOLD), BorderLayout.WEST);
        search.putClientProperty("JTextField.placeholderText", "Search settings, commands and preferences…");
        search.getAccessibleContext().setAccessibleName("Search settings");
        var searchBox=new JPanel(new BorderLayout(px(5),0));
        searchBox.add(search);
        var clearSearch=button("Clear",()->{search.setText("");search.requestFocusInWindow();});
        clearSearch.setName("settingsClearSearch");
        clearSearch.setToolTipText("Clear settings search");
        searchBox.add(clearSearch,BorderLayout.EAST);
        header.add(searchBox);
        body.add(header, BorderLayout.NORTH);
        categoryList.setName("settingsCategories");
        categoryList.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        categoryList.setFixedCellHeight(px(36));
        categoryList.getAccessibleContext().setAccessibleName("Settings categories");
        categoryList.setCellRenderer(new DefaultListCellRenderer() {
            @Override public Component getListCellRendererComponent(JList<?> list, Object value, int index, boolean selected, boolean focus) {
                super.getListCellRendererComponent(list, value, index, selected, focus);
                if(value!=null&&!search.getText().isBlank())setText(value+" ("+visibleCounts.getOrDefault(value.toString(),0)+")");
                setBorder(BorderFactory.createEmptyBorder(px(4), px(11), px(4), px(11)));
                return this;
            }
        });
        var nav = new JScrollPane(categoryList);
        nav.setPreferredSize(new Dimension(px(185), px(400)));
        nav.setBorder(DockStyle.divider(0,0,0,1));
        var split = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, nav, pages);
        split.setBorder(null);
        split.setDividerLocation(px(185));
        split.setResizeWeight(0);
        body.add(split);

        var buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 0));
        result.setName("settingsSearchResult");
        result.setForeground(UIManager.getColor("Frame.muted"));
        var cancel = button("Cancel", this::dispose);
        var save = button("Save changes", this::trySave);
        buttons.add(cancel);
        buttons.add(save);
        var footer = new JPanel(new BorderLayout());
        footer.add(result, BorderLayout.CENTER);
        footer.add(buttons, BorderLayout.EAST);
        body.add(footer, BorderLayout.SOUTH);
        setContentPane(body);
        setDefaultCloseOperation(DISPOSE_ON_CLOSE);
        getRootPane().setDefaultButton(save);
        getRootPane().registerKeyboardAction(e -> {
            if(!search.getText().isBlank()){search.setText("");search.requestFocusInWindow();}
            else dispose();
        }, KeyStroke.getKeyStroke("ESCAPE"), JComponent.WHEN_IN_FOCUSED_WINDOW);
        getRootPane().registerKeyboardAction(e->{search.requestFocusInWindow();search.selectAll();},
                KeyStroke.getKeyStroke(KeyEvent.VK_F,Toolkit.getDefaultToolkit().getMenuShortcutKeyMaskEx()),JComponent.WHEN_IN_FOCUSED_WINDOW);
        categoryList.addListSelectionListener(e -> {
            if (!e.getValueIsAdjusting() && categoryList.getSelectedValue() != null)
                ((CardLayout) pages.getLayout()).show(pages, categoryList.getSelectedValue());
        });
        listen(search, this::filter);
        search.addActionListener(e -> {
            if (!categories.isEmpty()) categoryList.setSelectedIndex(0);
        });
        filter();
        setSize(px(970), px(690));
        setMinimumSize(new Dimension(px(640), px(420)));
        setLocationRelativeTo(editor);
    }

    private JButton button(String name, Runnable action) {
        var button = new JButton(name);
        button.addActionListener(e -> action.run());
        return button;
    }

    private static void listen(javax.swing.text.JTextComponent field, Runnable changed) {
        field.getDocument().addDocumentListener(new DocumentListener() {
            public void insertUpdate(DocumentEvent e) { changed.run(); }
            public void removeUpdate(DocumentEvent e) { changed.run(); }
            public void changedUpdate(DocumentEvent e) { changed.run(); }
        });
    }

    private void filter() {
        String query = search.getText().strip().toLowerCase(Locale.ROOT);
        String old = categoryList.getSelectedValue();
        categories.clear();
        visibleCounts.clear();
        int matches = 0;
        for (var item : sections.values()) {
            // Prefer exact row/category matches. A broad category description is only
            // a fallback if none of its rows match, avoiding unrelated settings clutter.
            boolean anyRow=item.entries.stream().anyMatch(entry->matches(item.name+" "+entry.search,query));
            boolean wholeSection = !anyRow&&matches(item.name + " " + item.description, query);
            int shown = 0;
            for (var entry : item.entries) {
                boolean visible = wholeSection || matches(item.name+" "+entry.search, query);
                entry.panel.setVisible(visible);
                if (visible) shown++;
            }
            item.rows.revalidate();
            item.rows.repaint();
            if (shown > 0) {
                visibleCounts.put(item.name,shown);
                categories.addElement(item.name);
                matches += shown;
            }
        }
        if (categories.isEmpty()) ((CardLayout) pages.getLayout()).show(pages, "empty");
        else {
            int index = categories.indexOf(old);
            categoryList.setSelectedIndex(Math.max(0, index));
            ((CardLayout) pages.getLayout()).show(pages, categoryList.getSelectedValue());
        }
        result.setText(query.isEmpty() ? "Changes are applied only when saved." : matches + " matching settings");
    }

    static boolean matches(String text, String query) {
        String normalized = text.toLowerCase(Locale.ROOT);
        return Arrays.stream(query.strip().toLowerCase(Locale.ROOT).split("\\s+")).allMatch(normalized::contains);
    }

    private void page(String title, String description) {
        var page = new JPanel(new BorderLayout(0, 14));
        page.setBorder(BorderFactory.createEmptyBorder(px(13), px(20), px(16), px(12)));
        var header = new JPanel(new BorderLayout(0, 6));
        header.add(Workspace.label(title, 19, Font.BOLD), BorderLayout.NORTH);
        var note = new JTextArea(description);
        note.setEditable(false);
        note.setLineWrap(true);
        note.setWrapStyleWord(true);
        note.setOpaque(false);
        note.setFont(UIManager.getFont("Label.font"));
        note.setForeground(UIManager.getColor("Frame.muted"));
        note.setFocusable(false);
        header.add(note);
        page.add(header, BorderLayout.NORTH);
        var rows = new JPanel();
        rows.setLayout(new BoxLayout(rows, BoxLayout.Y_AXIS));
        var form = new JPanel(new BorderLayout());
        form.add(rows, BorderLayout.NORTH);
        page.add(form);
        var scroll = new JScrollPane(page);
        scroll.setBorder(null);
        scroll.getVerticalScrollBar().setUnitIncrement(22);
        section = new Section(title, description, scroll, rows, new ArrayList<>());
        sections.put(title, section);
        pages.add(scroll, title);
        if (sections.size() == 1) {
            var empty = new JPanel(new GridBagLayout());
            var message=new JPanel(new BorderLayout(0,px(8)));
            message.add(Workspace.label("No matching settings", 16, Font.PLAIN),BorderLayout.NORTH);
            message.add(new JLabel("Try theme, Java, shortcuts or profile."),BorderLayout.CENTER);
            message.add(button("Clear search",()->{search.setText("");search.requestFocusInWindow();}),BorderLayout.SOUTH);
            empty.add(message);
            pages.add(empty, "empty");
        }
    }

    private void addRow(JPanel row, String keywords) {
        row.setAlignmentX(Component.LEFT_ALIGNMENT);
        row.setBorder(BorderFactory.createEmptyBorder(px(5), px(0), px(11), px(8)));
        row.setMaximumSize(new Dimension(Integer.MAX_VALUE, row.getPreferredSize().height));
        section.rows.add(row);
        section.entries.add(new SettingRow(keywords, row));
    }

    private void row(String title, JComponent control, String... keywords) {
        // Equal-width columns keep every spinner, dropdown and toggle aligned
        // across the page, regardless of the individual label's preferred size.
        var row=new JPanel(new GridLayout(1,2,px(14),0));
        row.setOpaque(false);
        var label=new JLabel(title);
        label.setLabelFor(control);label.setToolTipText(title);
        row.add(label);
        var field=new JPanel(new BorderLayout());field.setOpaque(false);
        if(control instanceof JCheckBox check){
            check.setHorizontalAlignment(SwingConstants.LEADING);check.setOpaque(false);
            field.add(check,BorderLayout.WEST);
        }else if(control instanceof JButton button){
            field.add(button,BorderLayout.WEST);
        }else field.add(control,BorderLayout.CENTER);
        row.add(field);
        addRow(row, title+" "+String.join(" ",keywords));
        row.setBorder(BorderFactory.createCompoundBorder(DockStyle.divider(0,0,1,0),
                BorderFactory.createEmptyBorder(px(6),px(0),px(9),px(8))));
        row.setMaximumSize(new Dimension(Integer.MAX_VALUE,row.getPreferredSize().height));
    }

    private void block(JComponent content, String keywords) {
        var row = new JPanel(new BorderLayout());
        row.add(content);
        addRow(row, keywords);
    }

    private void toggle(String title, Yaml file, String key) {
        var check = new JCheckBox();
        check.setSelected(file.flag(key));
        check.getAccessibleContext().setAccessibleName(title);
        check.addActionListener(e -> file.data().put(key, check.isSelected()));
        row(title, check, key);
    }

    private void number(String title, Yaml file, String key, int min, int max) {
        var spinner = new JSpinner(new SpinnerNumberModel(file.number(key, min, max), min, max, 1));
        spinner.setEditor(new JSpinner.NumberEditor(spinner, "0"));
        spinner.getAccessibleContext().setAccessibleName(title);
        spinner.addChangeListener(e -> file.data().put(key, spinner.getValue()));
        spinners.add(spinner);
        row(title, spinner, key);
    }

    private void rawFiles(String title, String description, List<Path> files) throws IOException {
        if (files.isEmpty()) return;
        var raw = new JPanel(new BorderLayout(0, 7));
        var top = new JPanel(new BorderLayout(0, 5));
        top.add(Workspace.label(title, 14, Font.BOLD), BorderLayout.NORTH);
        var desc = new JTextArea(description);
        desc.setFont(UIManager.getFont("Label.font"));
        desc.setLineWrap(true);
        desc.setWrapStyleWord(true);
        desc.setOpaque(false);
        desc.setEditable(false);
        desc.setFocusable(false);
        top.add(desc);
        var keys = new String[files.size()];
        for (int i = 0; i < files.size(); i++) {
            var file = files.get(i);
            var text = Files.readString(file);
            originals.put(file, text);
            advanced.put(file, text);
            keys[i] = Yaml.HOME.relativize(file).toString().replace('\\', '/');
        }
        var fileBox = new JComboBox<>(keys);
        fileBox.getAccessibleContext().setAccessibleName(title + " file");
        var chooser = new JPanel(new BorderLayout(6, 0));
        chooser.add(fileBox);
        top.add(chooser, BorderLayout.SOUTH);
        raw.add(top, BorderLayout.NORTH);
        var area = new JTextArea(9, 36);
        area.setFont(new Font(Font.MONOSPACED, Font.PLAIN, px(13)));
        area.setTabSize(2);
        area.setText(advanced.get(files.getFirst()));
        area.getAccessibleContext().setAccessibleName(title + " YAML");
        raw.add(new JScrollPane(area));
        final boolean[] loading = {false};
        listen(area, () -> {
            if (!loading[0]) advanced.put(files.get(fileBox.getSelectedIndex()), area.getText());
        });
        fileBox.addActionListener(e -> {
            loading[0] = true;
            area.setText(advanced.get(files.get(fileBox.getSelectedIndex())));
            area.setCaretPosition(0);
            loading[0] = false;
        });
        var actions = new JPanel(new FlowLayout(FlowLayout.RIGHT, 6, 0));
        actions.add(button("Revert file changes", () ->
                area.setText(originals.get(files.get(fileBox.getSelectedIndex())))));
        raw.add(actions, BorderLayout.SOUTH);
        block(raw, title + " " + description + " " + String.join(" ", keys));
    }

    private String workbenchSnapshot() {
        var parts = new LinkedHashMap<String,Object>();
        parts.put("toolbar", draft.layout.data().get("toolbar"));
        parts.put("menus", draft.layout.data().get("menus"));
        parts.put("activityBar", draft.layout.data().get("activityBar"));
        return new Yaml(parts).dump();
    }

    private JTextField shortcut(String id) {
        var field = new JTextField(draft.keys.data().containsKey(id)
                ? Workspace.shortcut(Platform.shortcut(draft.keys.str(id))) : "");
        field.setName("sharedShortcut."+id);
        field.setEditable(false);
        field.putClientProperty("JTextField.placeholderText", "Unassigned");
        field.getAccessibleContext().setAccessibleName("Shortcut " + id);
        shortcutFields.put(id, field);
        field.addKeyListener(new KeyAdapter() {
            @Override public void keyPressed(KeyEvent event) {
                int key = event.getKeyCode();
                if (key == KeyEvent.VK_ESCAPE || key == KeyEvent.VK_TAB) return;
                event.consume();
                if (key == KeyEvent.VK_BACK_SPACE && event.getModifiersEx() == 0) {
                    draft.keys.data().remove(id);
                    field.setText("");
                    return;
                }
                if (key == KeyEvent.VK_CONTROL || key == KeyEvent.VK_ALT || key == KeyEvent.VK_SHIFT
                        || key == KeyEvent.VK_META || key == KeyEvent.VK_ALT_GRAPH) return;
                var stroke = KeyStroke.getKeyStrokeForEvent(event);
                for (String other : draft.keys.data().keySet()) {
                    if (!id.equals(other) && stroke.equals(Platform.shortcut(draft.keys.str(other)))) {
                        JOptionPane.showMessageDialog(SettingsDialog.this,
                                "Shortcut already assigned to " + editor.actions.get(other).getValue(Action.NAME)
                                        + ". Clear that shortcut before assigning it here.",
                                "Settings", JOptionPane.WARNING_MESSAGE);
                        return;
                    }
                }
                draft.keys.data().put(id, stroke.toString());
                field.setText(Workspace.shortcut(stroke));
            }
        });
        return field;
    }

    private void openProfilePreferences(){
        int answer=JOptionPane.showConfirmDialog(this,
                "Save shared settings before editing this profile's separate preferences?",
                "Profile preferences",JOptionPane.YES_NO_CANCEL_OPTION);
        if(answer==JOptionPane.CANCEL_OPTION||answer==JOptionPane.CLOSED_OPTION)return;
        if(answer==JOptionPane.YES_OPTION){if(!trySave())return;}else dispose();
        SwingUtilities.invokeLater(()->{
            try{new ProfilePreferencesDialog(editor).setVisible(true);}
            catch(Exception error){editor.error(error);}
        });
    }

    private void openManager(String id) {
        Action action = editor.actions.get(id);
        if (action == null || !action.isEnabled()) return;
        int answer = JOptionPane.showConfirmDialog(this,
                "Save settings before opening " + action.getValue(Action.NAME) + "?",
                "Settings", JOptionPane.YES_NO_CANCEL_OPTION);
        if (answer == JOptionPane.CANCEL_OPTION || answer == JOptionPane.CLOSED_OPTION) return;
        if (answer == JOptionPane.YES_OPTION) {
            if (!trySave()) return;
        } else dispose();
        SwingUtilities.invokeLater(() -> action.actionPerformed(null));
    }

    private boolean trySave() {
        try {
            save();
            return true;
        } catch (Exception ex) {
            JOptionPane.showMessageDialog(this, ex.getMessage(), "Settings", JOptionPane.ERROR_MESSAGE);
            return false;
        }
    }

    private void requireSettingsAccess() {
        var accessible = new HashSet<String>(draft.keys.data().keySet());
        accessible.addAll(draft.layout.list("toolbar"));
        accessible.addAll(draft.layout.list("activityBar"));
        var menus = draft.layout.group("menus");
        menus.data().keySet().forEach(menu -> accessible.addAll(menus.list(menu)));
        if (Collections.disjoint(accessible, List.of("settings", "palette", "quickOpen", "everywhere")))
            throw new IllegalArgumentException("Keep Settings or the Command Palette accessible in a menu, bar, or shortcut.");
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
        if (!initialWorkbench.equals(workbenchSnapshot()) || !initialShortcuts.equals(draft.keys.dump())) {
            requireSettingsAccess();
            draft.layout.data().put("workbenchCustomized", true);
        }
        draft.savePreferences(editor.actions.keySet(), originals, advanced);
        UpdateUi.automaticInstall(autoUpdate.isSelected());
        dispose();
        editor.reload();
        int next=InterfaceScale.configured(draft.settings.data().get(InterfaceScale.KEY));
        if(next!=InterfaceScale.activePercent())editor.status.setText("Interface scale "+next+"% saved; restart Frame Editor to apply.");
    }
}
