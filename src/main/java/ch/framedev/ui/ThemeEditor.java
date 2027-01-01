package ch.framedev.ui;

import static ch.framedev.config.InterfaceScale.px;

import static javax.swing.JOptionPane.*;

import ch.framedev.config.Yaml;
import ch.framedev.theme.Theme;

import java.awt.*;
import java.nio.file.*;
import java.util.List;

import javax.swing.*;

// Runtime-only Swing component; Frame persists data, not the live component graph.
@SuppressWarnings("serial")
class ThemeEditor extends JDialog {
    final Editor editor;
    final JTabbedPane sections = new JTabbedPane();
    JPanel fields;

    void section(String title) {
        fields = new JPanel(new GridLayout(0, 2, px(12), px(12)));
        fields.setBorder(BorderFactory.createEmptyBorder(px(18), px(12), px(12), px(12)));
        var page = new JPanel(new BorderLayout());
        page.add(fields, BorderLayout.NORTH);
        var scroll = new JScrollPane(page);
        scroll.setBorder(null);
        scroll.getVerticalScrollBar().setUnitIncrement(24);
        sections.addTab(title, scroll);
    }

    final JTextField name = new JTextField();
    final JComboBox<String> presets;
    Yaml draft;

    ThemeEditor(Editor owner) {
        super(owner, "Themes", true);
        editor = owner;
        presets = new ThemePicker(owner.config);presets.setName("themeEditorPresets");presets.getAccessibleContext().setAccessibleName("Theme preset");
        presets.addActionListener(e -> load(selected()));
        var top = new JPanel(new GridLayout(0, 2, px(6), px(6)));
        top.add(presets);
        top.add(button("Reset", () -> load(selected())));
        top.add(
                button(
                        "New",
                        () -> {
                            load(editor.config.themes.getOrDefault("Midnight", selected()));
                            name.setText("My theme");
                        }));
        top.add(button("Duplicate", () -> name.setText(name.getText() + " copy")));
        var bottom = new JPanel(new GridLayout(1, 4, px(4), px(4)));
        bottom.add(button("Import…", () -> transfer(true)));
        bottom.add(button("Export…", () -> transfer(false)));
        bottom.add(button("Cancel", this::dispose));
        var apply = button("Apply", this::save);
        getRootPane().setDefaultButton(apply);
        bottom.add(apply);
        var panel = new JPanel(new BorderLayout(px(8), px(8)));
        panel.setBorder(BorderFactory.createEmptyBorder(px(12), px(12), px(12), px(12)));
        var header=new JPanel(new BorderLayout(0,px(6)));header.add(Workspace.label("Theme editor",19,Font.BOLD),BorderLayout.NORTH);header.add(top,BorderLayout.CENTER);panel.add(header, BorderLayout.NORTH);
        panel.add(sections);
        panel.add(bottom, BorderLayout.SOUTH);
        setContentPane(panel);
        setDefaultCloseOperation(DISPOSE_ON_CLOSE);
        load(selected());
        setSize(
                px(540),
                Math.min(
                        px(570),
                        GraphicsEnvironment.getLocalGraphicsEnvironment()
                                        .getMaximumWindowBounds()
                                        .height
                                - 60));
        setLocationRelativeTo(owner);
    }

    @Override
    public void dispose() {
        super.dispose();
        editor.apply(editor.config.theme);
    }

    Theme selected() {
        return editor.config.themes.get(presets.getSelectedItem());
    }

    JButton button(String label, Runnable run) {
        var b = new JButton(label);
        b.addActionListener(e -> run.run());
        return b;
    }

    void row(String label, JComponent c) {
        fields.add(new JLabel(label));
        fields.add(c);
    }

    void load(Theme t) {
        draft = Yaml.parse(t.yaml().dump());
        int index = sections.getSelectedIndex();
        sections.removeAll();
        section("Appearance");
        name.setText(t.name());
        row("Name", name);
        choices("Base", draft, "base", new String[] {"dark", "light"});
        choices(
                "Font",
                draft.group("font"),
                "family",
                GraphicsEnvironment.getLocalGraphicsEnvironment().getAvailableFontFamilyNames());
        spinner("Font size", draft.group("font"), "size", 8, 72);
        spinner("Corner radius", draft.group("components"), "cornerRadius", 0, 60);
        spinner("Padding", draft.group("components"), "padding", 0, 40);
        for (String group : List.of("colors", "syntax")) {
            section(group.equals("colors") ? "Interface" : "Syntax");
            for (String key : group.equals("colors") ? Theme.COLORS : Theme.SYNTAX) {
                var y = draft.group(group);
                var panel = new JPanel(new BorderLayout());
                var hex = new JTextField(y.str(key));
                var pick = new JButton();
                pick.setPreferredSize(new Dimension(px(42), px(28)));
                pick.setToolTipText("Choose "+key+" color");pick.getAccessibleContext().setAccessibleName("Choose "+key+" color");hex.getAccessibleContext().setAccessibleName(key+" hex color");
                pick.setBackground(t.color(key));
                Runnable update =
                        () -> {
                            if (hex.getText().matches("#[0-9a-fA-F]{6}")) {
                                y.data().put(key, hex.getText());
                                pick.setBackground(Color.decode(hex.getText()));
                                preview();
                            } else hex.setText(y.str(key));
                        };
                hex.addActionListener(e -> update.run());
                hex.addFocusListener(
                        new java.awt.event.FocusAdapter() {
                            public void focusLost(java.awt.event.FocusEvent e) {
                                if (!hex.getText().equals(y.str(key))) update.run();
                            }
                        });
                pick.addActionListener(
                        e -> {
                            var c = JColorChooser.showDialog(this, key, pick.getBackground());
                            if (c != null) {
                                hex.setText(String.format("#%06X", c.getRGB() & 0xffffff));
                                update.run();
                            }
                        });
                panel.add(hex);
                panel.add(pick, BorderLayout.EAST);
                row(Character.toUpperCase(key.charAt(0)) + key.substring(1), panel);
            }
        }
        sections.setSelectedIndex(Math.max(0, index));
        sections.revalidate();
        fields.repaint();
        preview();
    }

    void choices(String label, Yaml y, String key, String[] options) {
        var box = new JComboBox<>(options);
        box.setSelectedItem(y.str(key));
        box.addActionListener(
                e -> {
                    y.data().put(key, box.getSelectedItem());
                    preview();
                });
        row(label, box);
    }

    void spinner(String label, Yaml y, String key, int min, int max) {
        var spin = new JSpinner(new SpinnerNumberModel(y.number(key, min, max), min, max, 1));
        spin.addChangeListener(
                e -> {
                    y.data().put(key, spin.getValue());
                    preview();
                });
        row(label, spin);
    }

    void preview() {
        editor.apply(new Theme(draft));
    }

    Theme value() {
        draft.data().put("name", name.getText().trim());
        if (name.getText().isBlank()) {
            draft.data().put("name", selected().name());
            throw new IllegalArgumentException("Enter a theme name");
        }
        return new Theme(draft);
    }

    void transfer(boolean importing) {
        try {
            var chooser = new JFileChooser();
            if ((importing ? chooser.showOpenDialog(this) : chooser.showSaveDialog(this)) != 0)
                return;
            var p = chooser.getSelectedFile().toPath();
            if (importing) load(new Theme(Yaml.read(p)));
            else if (!Files.exists(p)
                    || showConfirmDialog(this, "Overwrite " + p + "?", "Export", YES_NO_OPTION)
                            == YES_OPTION) value().yaml().save(p);
        } catch (Exception e) {
            editor.error(e);
        }
    }

    void save() {
        try {
            var t = value();
            var existing = editor.config.themes.get(t.name());
            if (existing == null || !existing.equals(t)) {
                if (existing != null
                        && showConfirmDialog(
                                        this,
                                        "Replace theme " + t.name() + "?",
                                        "Themes",
                                        YES_NO_OPTION)
                                != YES_OPTION) return;
                Path file = Yaml.HOME.resolve("themes/" + java.util.UUID.randomUUID() + ".yml");
                for (Path p : Yaml.files("themes"))
                    if (Yaml.read(p).str("name").equals(t.name())) {
                        file = p;
                        break;
                    }
                t.yaml().save(file);
            }
            editor.config.select(t);
            dispose();
        } catch (Exception e) {
            editor.error(e);
        }
    }
}
