package ch.framedev.ui;

import javax.swing.*;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import java.awt.*;
import java.awt.event.ActionEvent;
import java.util.*;
import java.util.List;

/** A keyboard-first view of the live action registry, including extension commands. */
final class CommandPalette {
    record Command(String id, String name, String category, String shortcut, Action action) {
        String searchable() { return name + " " + category + " " + id + " " + shortcut; }
    }

    private final Editor editor;
    private final Deque<String> recent = new ArrayDeque<>();
    CommandPalette(Editor editor) { this.editor = editor; }

    List<Command> commands() {
        Map<String, String> categories = new HashMap<>();
        var menus = editor.config.layout.group("menus");
        for (String category : menus.data().keySet())
            for (String id : menus.list(category)) categories.putIfAbsent(id, category);
        return editor.actions.entrySet().stream()
                .filter(entry -> !entry.getKey().equals("palette") && entry.getValue().isEnabled())
                .map(entry -> new Command(entry.getKey(), String.valueOf(entry.getValue().getValue(Action.NAME))
                        .replaceFirst("\\.$", ""), categories.getOrDefault(entry.getKey(),
                        entry.getKey().startsWith("extension") ? "Extension" : "Commands"),
                        Workspace.shortcut(entry.getValue()), entry.getValue()))
                .toList();
    }

    static int rank(Command command, String query) {
        String name = command.name.toLowerCase(Locale.ROOT);
        String full = command.searchable().toLowerCase(Locale.ROOT);
        String q = query.strip().toLowerCase(Locale.ROOT);
        if (q.isEmpty()) return 0;
        if (name.equals(q)) return 0;
        if (name.startsWith(q)) return 1;
        if (name.contains(q)) return 2;
        if (Arrays.stream(q.split("\\s+")).allMatch(full::contains)) return 3;
        // Acronyms such as "frd" match Force Refresh Dependencies; arbitrary word subsequences don't.
        StringBuilder acronym = new StringBuilder();
        for (String word : name.split("[^\\p{L}\\p{N}]+")) if (!word.isEmpty()) acronym.append(word.charAt(0));
        return acronym.toString().startsWith(q) ? 4 : Integer.MAX_VALUE;
    }

    static List<Command> filter(List<Command> commands, String query, List<String> recent) {
        return commands.stream().filter(c -> c.action.isEnabled() && rank(c, query) != Integer.MAX_VALUE)
                .sorted(Comparator.comparingInt((Command c) -> rank(c, query))
                        .thenComparingInt(c -> { int i = recent.indexOf(c.id); return i < 0 ? Integer.MAX_VALUE : i; })
                        .thenComparing(Command::name, String.CASE_INSENSITIVE_ORDER)
                        .thenComparing(Command::id))
                .toList();
    }

    void show() {
        var dialog = new JDialog(editor, "Command Palette", true);
        var panel = new JPanel(new BorderLayout(0, 8));
        panel.setBorder(BorderFactory.createEmptyBorder(12, 12, 12, 12));
        var field = new JTextField();
        field.putClientProperty("JTextField.placeholderText", "Search commands, categories or shortcuts");
        field.getAccessibleContext().setAccessibleName("Search commands");
        var list = new JList<Command>();
        list.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        list.setFixedCellHeight(32);
        list.getAccessibleContext().setAccessibleName("Available commands");
        list.setCellRenderer((source, command, index, selected, focus) -> {
            var row = new JPanel(new BorderLayout(12, 0));
            row.setOpaque(true);
            row.setBorder(BorderFactory.createEmptyBorder(3, 10, 3, 10));
            row.setBackground(selected ? source.getSelectionBackground() : source.getBackground());
            var name = new JLabel(command.category + "  ›  " + command.name);
            var shortcut = new JLabel(command.shortcut);
            name.putClientProperty("html.disable", true);
            shortcut.putClientProperty("html.disable", true);
            name.setForeground(selected ? source.getSelectionForeground() : source.getForeground());
            var muted = UIManager.getColor("Frame.muted");
            shortcut.setForeground(selected ? source.getSelectionForeground() : muted == null ? source.getForeground() : muted);
            row.add(name);
            row.add(shortcut, BorderLayout.EAST);
            return row;
        });
        var info = Workspace.label("", 12, Font.PLAIN);
        var snapshot = commands();
        Runnable refresh = () -> {
            var matches = filter(snapshot, field.getText(), List.copyOf(recent));
            list.setListData(matches.toArray(Command[]::new));
            if (!matches.isEmpty()) list.setSelectedIndex(0);
            info.setText(matches.isEmpty() ? "No matching commands" : matches.size() + " commands  ·  ↑ ↓ select  ·  Enter run  ·  Esc close");
        };
        Runnable accept = () -> {
            var selected = list.getSelectedValue();
            if (selected == null || editor.actions.get(selected.id) != selected.action || !selected.action.isEnabled()) return;
            recent.remove(selected.id);
            recent.addFirst(selected.id);
            while (recent.size() > 12) recent.removeLast();
            dialog.dispose();
            SwingUtilities.invokeLater(() -> {
                if (editor.actions.get(selected.id) == selected.action && selected.action.isEnabled())
                    selected.action.actionPerformed(new ActionEvent(editor, ActionEvent.ACTION_PERFORMED, selected.id));
            });
        };
        field.getDocument().addDocumentListener(new DocumentListener() {
            public void insertUpdate(DocumentEvent e) { refresh.run(); }
            public void removeUpdate(DocumentEvent e) { refresh.run(); }
            public void changedUpdate(DocumentEvent e) { refresh.run(); }
        });
        for (var key : List.of("UP", "DOWN", "PAGE_UP", "PAGE_DOWN")) {
            field.getInputMap().put(KeyStroke.getKeyStroke(key), key);
            field.getActionMap().put(key, new AbstractAction() {
                public void actionPerformed(ActionEvent event) {
                    if (list.getModel().getSize() == 0) return;
                    int delta = switch (key) {
                        case "UP" -> -1;
                        case "DOWN" -> 1;
                        case "PAGE_UP" -> -Math.max(1, list.getVisibleRowCount());
                        default -> Math.max(1, list.getVisibleRowCount());
                    };
                    int i = Math.clamp(list.getSelectedIndex() + delta, 0, list.getModel().getSize() - 1);
                    list.setSelectedIndex(i);
                    list.ensureIndexIsVisible(i);
                }
            });
        }
        field.addActionListener(e -> accept.run());
        list.getInputMap().put(KeyStroke.getKeyStroke("ENTER"), "activate");
        list.getActionMap().put("activate", new AbstractAction() {
            public void actionPerformed(ActionEvent e) { accept.run(); }
        });
        list.addMouseListener(new java.awt.event.MouseAdapter() {
            public void mouseClicked(java.awt.event.MouseEvent e) {
                int i = list.locationToIndex(e.getPoint());
                if (e.getClickCount() == 2 && i >= 0 && list.getCellBounds(i, i).contains(e.getPoint())) accept.run();
            }
        });
        panel.add(field, BorderLayout.NORTH);
        panel.add(new JScrollPane(list));
        panel.add(info, BorderLayout.SOUTH);
        dialog.setContentPane(panel);
        dialog.setSize(Math.max(240, Math.min(660, editor.getWidth())), Math.max(180, Math.min(420, editor.getHeight())));
        dialog.getRootPane().registerKeyboardAction(e -> dialog.dispose(), KeyStroke.getKeyStroke("ESCAPE"),
                JComponent.WHEN_IN_FOCUSED_WINDOW);
        dialog.setLocationRelativeTo(editor);
        refresh.run();
        SwingUtilities.invokeLater(field::requestFocusInWindow);
        dialog.setVisible(true);
    }
}
