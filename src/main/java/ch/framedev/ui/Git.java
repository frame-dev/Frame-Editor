package ch.framedev.ui;

import static ch.framedev.config.InterfaceScale.px;

import java.awt.*;
import java.awt.event.*;
import java.io.IOException;
import java.nio.file.*;
import java.util.List;
import javax.swing.*;
import javax.swing.text.SimpleAttributeSet;
import javax.swing.text.StyleConstants;

final class Git {
    private final Editor e;
    private final Path project;
    private Path root;
    private final JPanel panel = new JPanel(new BorderLayout(4, 4));
    private final JLabel state = new JLabel("Git");
    private final DefaultListModel<GitData.Change> changes = new DefaultListModel<>();
    private final DefaultListModel<GitData.Commit> commits = new DefaultListModel<>();
    private final JList<GitData.Change> changeList = new JList<>(changes);
    private final JList<GitData.Commit> historyList = new JList<>(commits);
    private final JTextPane diff = new JTextPane();
    private final JTabbedPane sections = new JTabbedPane();
    private final JButton commit, stage, active, merge, open;
    private long version, diffVersion;

    Git(Editor e) {
        this.e = e;
        project = e.projectDirectory();
        var north = new JPanel(new BorderLayout());
        state.setName("git-status");
        state.setBorder(BorderFactory.createEmptyBorder(px(4), px(8), px(2), px(8)));
        north.add(state, BorderLayout.NORTH);
        var bar = new JPanel(new DockStyle.WrapFlow(4, 2));
        bar.add(ProjectTools.button("Refresh", this::refresh));
        active = ProjectTools.button("Stage active file", this::stageActive);
        stage = ProjectTools.button("Stage selected", this::stageSelected);
        open = ProjectTools.button("Open file", this::openSelected);
        merge = ProjectTools.button("Resolve conflict", this::resolve);
        commit = ProjectTools.button("Commit staged", this::commit);
        for (var button : List.of(active, stage, open, merge, commit)) bar.add(button);
        north.add(bar);
        panel.add(north, BorderLayout.NORTH);

        changeList.setName("git-changes");
        historyList.setName("git-history");
        diff.setName("git-diff");
        changeList.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        historyList.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        sections.addTab("Changes", new JScrollPane(changeList));
        sections.addTab("Commit history", new JScrollPane(historyList));
        sections.setPreferredSize(new Dimension(px(320), px(180)));
        sections.setMinimumSize(new Dimension(px(90), px(60)));
        sections.setTabLayoutPolicy(JTabbedPane.SCROLL_TAB_LAYOUT);
        changeList.addListSelectionListener(a -> { if (!a.getValueIsAdjusting()) showSelection(); });
        historyList.addListSelectionListener(a -> { if (!a.getValueIsAdjusting()) showSelection(); });
        sections.addChangeListener(a -> showSelection());
        changeList.addMouseListener(new MouseAdapter() {
            @Override public void mouseClicked(MouseEvent event) {
                if (event.getClickCount() == 2 && SwingUtilities.isLeftMouseButton(event)) openSelected();
            }
        });
        diff.setEditable(false);
        diff.setFont(new Font(Font.MONOSPACED, Font.PLAIN, px(13)));
        var split = new ResponsiveDockSplit(.32, .48);
        split.setLeftComponent(sections);
        split.setRightComponent(new JScrollPane(diff));
        split.setResizeWeight(.32);
        split.setBorder(null);
        panel.add(split);
        buttons();
    }

    static String git(Path root, String... args) throws Exception {
        return GitData.git(root, args);
    }

    void show() {
        e.terminals.panel("Git", panel);
        refresh();
    }

    private void buttons() {
        var selected = sections.getSelectedIndex() == 0 ? changeList.getSelectedValue() : null;
        active.setEnabled(root != null);
        stage.setEnabled(root != null && selected != null);
        open.setEnabled(root != null && selected != null);
        merge.setEnabled(root != null && selected != null && selected.conflicted());
        commit.setEnabled(root != null && java.util.Collections.list(changes.elements()).stream()
                .anyMatch(GitData.Change::staged)
                && java.util.Collections.list(changes.elements()).stream().noneMatch(GitData.Change::conflicted));
    }

    void refresh() {
        long id = ++version;
        root = null;
        buttons();
        state.setText("Reading Git…");
        Thread.startVirtualThread(() -> {
            try {
                var data = GitData.snapshot(project);
                SwingUtilities.invokeLater(() -> {
                    if (!e.isDisplayable() || id != version) return;
                    var old = changeList.getSelectedValue();
                    var previousCommit = historyList.getSelectedValue();
                    root = data.root();
                    changes.clear();
                    data.changes().forEach(changes::addElement);
                    commits.clear();
                    data.history().forEach(commits::addElement);
                    state.setText(data.branch() + "  ·  " + changes.size() + " changed files  ·  " + root);
                    if (old != null) data.changes().stream().filter(c -> c.path().equals(old.path()))
                            .findFirst().ifPresent(c -> changeList.setSelectedValue(c, true));
                    if (previousCommit != null) data.history().stream()
                            .filter(c -> c.hash().equals(previousCommit.hash())).findFirst()
                            .ifPresent(c -> historyList.setSelectedValue(c, true));
                    if (changeList.getSelectedIndex() < 0 && !changes.isEmpty()) changeList.setSelectedIndex(0);
                    if (historyList.getSelectedIndex() < 0 && !commits.isEmpty()) historyList.setSelectedIndex(0);
                    showSelection();
                });
            } catch (Exception ex) {
                SwingUtilities.invokeLater(() -> {
                    if (!e.isDisplayable() || id != version) return;
                    state.setText("Git unavailable: " + ex.getMessage());
                    render("Open a Git repository and select Refresh.");
                    buttons();
                });
            }
        });
    }

    private void showSelection() {
        buttons();
        long id = ++diffVersion;
        Path directory = root;
        if (directory == null) return;
        var change = sections.getSelectedIndex() == 0 ? changeList.getSelectedValue() : null;
        var item = sections.getSelectedIndex() == 1 ? historyList.getSelectedValue() : null;
        if (change == null && item == null) {
            render(sections.getSelectedIndex() == 0 ? "Working tree clean." : "No commits yet.");
            return;
        }
        render("Loading diff…");
        Thread.startVirtualThread(() -> {
            String result;
            try { result = change == null ? GitData.commitDiff(directory, item) : GitData.diff(directory, change); }
            catch (Exception ex) { result = ex.getMessage(); }
            String content = result;
            SwingUtilities.invokeLater(() -> {
                if (id == diffVersion && e.isDisplayable()) render(content);
            });
        });
    }

    private void render(String value) {
        // Keep exceptionally large patches responsive on the Swing event thread.
        if (value.length() > 300_000) value = value.substring(0, 300_000) + "\n[Display truncated]";
        diff.setText("");
        var document = diff.getStyledDocument();
        for (String line : value.split("\\n", -1)) {
            var attributes = new SimpleAttributeSet();
            String color = line.startsWith("+") && !line.startsWith("+++") ? "string"
                    : line.startsWith("-") && !line.startsWith("---") ? "error"
                    : line.startsWith("@@") || line.startsWith("diff --git") ? "accent" : null;
            if (color != null) {
                Color selectedColor = color.equals("error") ? UIManager.getColor("Actions.Red") : e.config.theme.color(color);
                if(selectedColor == null) selectedColor = e.config.theme.color("foreground");
                StyleConstants.setForeground(attributes, selectedColor);
            }
            try { document.insertString(document.getLength(), line + "\n", attributes); }
            catch (javax.swing.text.BadLocationException impossible) { throw new AssertionError(impossible); }
        }
        diff.setCaretPosition(0);
    }

    private void stageActive() {
        var d = e.current();
        if (root == null || d == null || d.path == null || !d.path.startsWith(root)) {
            e.error(new IOException("Open a file in this repository"));
            return;
        }
        if (d.dirty && !e.save(d, false)) return;
        String path = root.relativize(d.path).toString().replace(java.io.File.separatorChar, '/');
        stagePaths(path);
    }

    private void stageSelected() {
        var change = changeList.getSelectedValue();
        if (change == null || root == null) return;
        Path file = root.resolve(change.path()).normalize();
        for (var d : e.documents.values()) {
            if (file.equals(d.path) && d.dirty && !e.save(d, false)) return;
        }
        if (change.conflicted() && JOptionPane.showConfirmDialog(e,
                "Stage the current resolution for " + change.path() + "?\nCheck that all conflicts have been resolved first.",
                "Stage resolution", JOptionPane.OK_CANCEL_OPTION) != JOptionPane.OK_OPTION) return;
        if(change.original() == null) stagePaths(change.path());
        else stagePaths(change.original(), change.path());
    }

    private void stagePaths(String... paths) {
        Path directory = root;
        if (directory == null) return;
        ProjectTools.background(e, () -> {
            var args = new java.util.ArrayList<>(List.of("add", "--"));
            args.addAll(List.of(paths));
            return git(directory, args.toArray(String[]::new));
        }, out -> refresh());
    }

    private void openSelected() {
        var item = changeList.getSelectedValue();
        if (item == null || root == null) return;
        try { e.open(GitData.path(root, item.path())); }
        catch(IOException ex) { e.error(ex); }
    }

    private void resolve() {
        var item = changeList.getSelectedValue();
        if (item == null || !item.conflicted() || root == null) return;
        Path directory = root;
        ProjectTools.background(e, () -> GitData.merge(directory, item), data -> mergeDialog(directory, item, data));
    }

    private void mergeDialog(Path directory, GitData.Change item, GitData.Merge data) {
        var dialog = new JDialog(e, "Resolve conflict — " + item.path(), true);
        var result = field(data.current(), true);
        var versions = new JTabbedPane();
        versions.addTab("Ours", new JScrollPane(field(data.ours(), false)));
        versions.addTab("Theirs", new JScrollPane(field(data.theirs(), false)));
        if (data.base() != null) versions.addTab("Base", new JScrollPane(field(data.base(), false)));
        var right = new JPanel(new BorderLayout());
        right.add(new JLabel("Merged result (editable)"), BorderLayout.NORTH);
        right.add(new JScrollPane(result));
        var split = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, versions, right);
        split.setResizeWeight(.5);
        var content = new JPanel(new BorderLayout(4, 4));
        content.add(new JLabel("Compare both versions and edit the result. Saving never stages or commits automatically."), BorderLayout.NORTH);
        content.add(split);
        var bar = new JPanel(new FlowLayout(FlowLayout.RIGHT));
        bar.add(ProjectTools.button("Use entire ours", () -> {
            if (confirmReplace(dialog, "ours")) result.setText(data.ours());
        }));
        bar.add(ProjectTools.button("Use entire theirs", () -> {
            if (confirmReplace(dialog, "theirs")) result.setText(data.theirs());
        }));
        bar.add(ProjectTools.button("Cancel", dialog::dispose));
        bar.add(ProjectTools.button("Save merged result", () -> {
            try {
                if (GitData.conflictMarkers(result.getText()))
                    throw new IOException("Remove the remaining conflict markers before saving.");
                Path file = GitData.path(directory, item.path());
                if (!GitData.readText(file).equals(data.current()))
                    throw new IOException("The file changed during conflict resolution. Cancel and refresh.");
                var existing = e.documents.values().stream().filter(d -> file.equals(d.path)).findFirst().orElse(null);
                if (existing != null && (existing.dirty
                        || !existing.area.getText().equals(GitData.normalize(data.current()))))
                    throw new IOException("The editor tab differs from disk. Save or reopen it before resolving the conflict.");
                e.open(file);
                var tab = e.current();
                if (tab == null || !file.equals(tab.path)) throw new IOException("Could not open the conflict file");
                tab.area.setText(GitData.normalize(result.getText()));
                if (e.save(tab, false)) { dialog.dispose(); refresh(); }
            } catch (IOException ex) {
                JOptionPane.showMessageDialog(dialog, ex.getMessage(), "Conflict resolution", JOptionPane.ERROR_MESSAGE);
            }
        }));
        content.add(bar, BorderLayout.SOUTH);
        e.config.theme.paintToolPanel(content);
        dialog.setContentPane(content);
        dialog.setDefaultCloseOperation(WindowConstants.DISPOSE_ON_CLOSE);
        dialog.setSize(980, 600);
        dialog.setLocationRelativeTo(e);
        dialog.setVisible(true);
    }

    private static boolean confirmReplace(Component parent, String side) {
        return JOptionPane.showConfirmDialog(parent, "Replace the entire merged buffer with " + side + "?",
                "Replace merged result", JOptionPane.OK_CANCEL_OPTION) == JOptionPane.OK_OPTION;
    }

    private static JTextArea field(String text, boolean editable) {
        var area = new JTextArea(text);
        area.setEditable(editable);
        area.setFont(new Font(Font.MONOSPACED, Font.PLAIN, px(13)));
        area.setCaretPosition(0);
        return area;
    }

    void commit() {
        if (root == null) return;
        Path directory = root;
        String message = JOptionPane.showInputDialog(e, "Commit all staged changes in " + directory + "\nMessage");
        if (message == null || message.isBlank()) return;
        ProjectTools.background(e, () -> git(directory, "commit", "-m", message), result -> {
            e.status.setText(result.lines().findFirst().orElse("Committed"));
            refresh();
        });
    }
}
