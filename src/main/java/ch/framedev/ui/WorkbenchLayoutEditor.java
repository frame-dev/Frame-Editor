package ch.framedev.ui;

import static ch.framedev.config.InterfaceScale.px;

import ch.framedev.actions.Actions;
import ch.framedev.config.Yaml;
import javax.swing.*;
import java.awt.*;
import java.util.*;
import java.util.List;

/** Ordered menu/toolbar customization, editing only the settings draft. */
// Runtime-only Swing component; Frame persists data, not the live component graph.
@SuppressWarnings("serial")
final class WorkbenchLayoutEditor extends JPanel {
    private final Yaml layout;
    private final Actions actions;
    private final DefaultListModel<String> groups = new DefaultListModel<>();
    private final JList<String> groupList = new JList<>(groups);
    private final DefaultListModel<String> entries = new DefaultListModel<>();
    private final JList<String> entryList = new JList<>(entries);
    private final JComboBox<String> available;
    private final JLabel title = new JLabel();
    private boolean refreshing;

    WorkbenchLayoutEditor(Yaml layout, Actions actions) {
        super(new BorderLayout(10, 8));
        this.layout = layout;
        this.actions = actions;
        available = new JComboBox<>(actions.keySet().stream()
                .filter(id -> !id.startsWith("extension."))
                .sorted(Comparator.comparing(this::label, String.CASE_INSENSITIVE_ORDER))
                .toArray(String[]::new));
        available.setRenderer(actionRenderer());
        entryList.setCellRenderer(actionRenderer());
        groupList.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        entryList.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        groupList.getAccessibleContext().setAccessibleName("Toolbar, activity bar and menu groups");
        entryList.getAccessibleContext().setAccessibleName("Ordered commands");
        available.getAccessibleContext().setAccessibleName("Available commands");
        var left = new JPanel(new BorderLayout(0, 6));
        left.add(new JScrollPane(groupList));
        var groupButtons = new JPanel(new GridLayout(0, 2, 5, 5));
        groupButtons.add(button("New menu", this::createGroup));
        groupButtons.add(button("Rename", this::renameGroup));
        groupButtons.add(button("Up", () -> moveGroup(-1)));
        groupButtons.add(button("Down", () -> moveGroup(1)));
        groupButtons.add(button("Remove", this::removeGroup));
        left.add(groupButtons, BorderLayout.SOUTH);
        var right = new JPanel(new BorderLayout(0, 8));
        right.add(title, BorderLayout.NORTH);
        right.add(new JScrollPane(entryList));
        var buttons = new JPanel(new BorderLayout(0, 6));
        var add = new JPanel(new BorderLayout(6, 0));
        add.add(available);
        add.add(button("Add", this::addEntry), BorderLayout.EAST);
        buttons.add(add, BorderLayout.NORTH);
        var reorder = new JPanel(new FlowLayout(FlowLayout.LEFT, 5, 0));
        reorder.add(button("Move up", () -> moveEntry(-1)));
        reorder.add(button("Move down", () -> moveEntry(1)));
        reorder.add(button("Remove", this::removeEntry));
        buttons.add(reorder, BorderLayout.SOUTH);
        right.add(buttons, BorderLayout.SOUTH);
        var split = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, left, right);
        split.setResizeWeight(.25);
        split.setBorder(null);
        left.setMinimumSize(new Dimension(px(135), px(140)));
        right.setMinimumSize(new Dimension(px(210), px(140)));
        add(split);
        setPreferredSize(new Dimension(px(640), px(365)));
        groupList.addListSelectionListener(e -> {
            if (!e.getValueIsAdjusting() && !refreshing) loadEntries();
        });
        refreshGroups(0);
    }

    private JButton button(String name, Runnable run) {
        var button = new JButton(name);
        button.addActionListener(e -> run.run());
        return button;
    }
    private String label(String id) {
        Action action = actions.get(id);
        return action == null ? id : String.valueOf(action.getValue(Action.NAME)).replaceFirst("\\.$", "");
    }
    private ListCellRenderer<Object> actionRenderer() {
        return new DefaultListCellRenderer() {
            @Override public Component getListCellRendererComponent(JList<?> list, Object value,
                    int index, boolean selected, boolean focus) {
                super.getListCellRendererComponent(list, value, index, selected, focus);
                if (value instanceof String id) setText(label(id) + "  [" + id + "]");
                return this;
            }
        };
    }
    private Map<String,Object> menus() { return layout.group("menus").data(); }
    private void refreshGroups(int index) {
        refreshing = true;
        groups.clear();
        groups.addElement("Toolbar");
        groups.addElement("Activity Bar");
        menus().keySet().forEach(groups::addElement);
        groupList.setSelectedIndex(Math.clamp(index, 0, groups.size() - 1));
        refreshing = false;
        loadEntries();
    }
    private String menu() {
        return groupList.getSelectedIndex() > 1 ? groupList.getSelectedValue() : null;
    }
    private void loadEntries() {
        entries.clear();
        String group = menu();
        String bar = groupList.getSelectedIndex() == 1 ? "activityBar" : "toolbar";
        title.setText(group == null ? groupList.getSelectedValue() + " commands" : group + " menu commands");
        List<String> ids = group == null ? layout.list(bar) : layout.group("menus").list(group);
        ids.forEach(entries::addElement);
        if (!entries.isEmpty()) entryList.setSelectedIndex(0);
    }
    private void persistEntries() {
        var ids = Collections.list(entries.elements());
        if (menu() == null) layout.data().put(groupList.getSelectedIndex() == 1 ? "activityBar" : "toolbar", ids);
        else menus().put(menu(), ids);
    }
    private String requestName(String current) {
        String name = JOptionPane.showInputDialog(this, "Menu name", current);
        if (name == null) return null;
        name = name.strip();
        if (name.isBlank() || (name.equalsIgnoreCase("Toolbar") || name.equalsIgnoreCase("Activity Bar"))
                || (!name.equals(current) && menus().containsKey(name))) {
            JOptionPane.showMessageDialog(this, "Choose a unique non-empty menu name.", "Settings", JOptionPane.WARNING_MESSAGE);
            return null;
        }
        return name;
    }
    private void createGroup() {
        String name = requestName("");
        if (name == null) return;
        menus().put(name, new ArrayList<String>());
        refreshGroups(groups.size());
    }
    private void renameGroup() {
        String previous = menu();
        if (previous == null) return;
        String name = requestName(previous);
        if (name == null || previous.equals(name)) return;
        var renamed = new LinkedHashMap<String,Object>();
        menus().forEach((key, value) -> renamed.put(key.equals(previous) ? name : key, value));
        menus().clear();
        menus().putAll(renamed);
        refreshGroups(groupList.getSelectedIndex());
    }
    private void moveGroup(int delta) {
        int index = groupList.getSelectedIndex();
        int next = index + delta;
        if (index <= 1 || next <= 1 || next >= groups.size()) return;
        var names = new ArrayList<>(menus().keySet());
        Collections.swap(names, index - 2, next - 2);
        var reordered = new LinkedHashMap<String,Object>();
        names.forEach(name -> reordered.put(name, menus().get(name)));
        menus().clear();
        menus().putAll(reordered);
        refreshGroups(next);
    }
    private void removeGroup() {
        int index = groupList.getSelectedIndex();
        if (index <= 1) return;
        menus().remove(menu());
        refreshGroups(Math.max(0, index - 1));
    }
    private void addEntry() {
        String id = (String) available.getSelectedItem();
        if (id == null) return;
        int existing = entries.indexOf(id);
        if (existing != -1) { entryList.setSelectedIndex(existing); return; }
        entries.addElement(id);
        entryList.setSelectedIndex(entries.size() - 1);
        entryList.ensureIndexIsVisible(entries.size() - 1);
        persistEntries();
    }
    private void moveEntry(int delta) {
        int index = entryList.getSelectedIndex(), next = index + delta;
        if (index < 0 || next < 0 || next >= entries.size()) return;
        String id = entries.remove(index);
        entries.add(next, id);
        entryList.setSelectedIndex(next);
        entryList.ensureIndexIsVisible(next);
        persistEntries();
    }
    private void removeEntry() {
        int index = entryList.getSelectedIndex();
        if (index < 0) return;
        entries.remove(index);
        if (!entries.isEmpty()) entryList.setSelectedIndex(Math.min(index, entries.size() - 1));
        persistEntries();
    }
}
