package ch.framedev.ui;

import ch.framedev.editor.DocumentTab;
import org.eclipse.lsp4j.Location;

import javax.swing.*;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.tree.*;
import java.awt.*;
import java.awt.event.*;
import java.net.URI;
import java.nio.file.*;
import java.util.*;
import java.util.List;
import java.util.function.Consumer;

/** Group semantic references by file, with context and keyboard/mouse navigation. */
final class ReferenceResults {
    record Ref(String file, String label, Location location) {
        @Override public String toString() { return label; }
    }

    private ReferenceResults() {}

    static void show(Editor editor, DocumentTab source, List<? extends Location> locations, Consumer<Location> library) {
        Path root = editor.projectDirectory();
        var open = new HashMap<Path, String>();
        for (var doc : editor.documents.values()) if (doc.path != null)
            open.put(doc.path, doc.area.getText());
        ProjectTools.background(editor, () -> collect(root, locations, open), refs -> {
            var panel = new JPanel(new BorderLayout(4, 4));
            panel.setName("referenceResults");
            var filter = new JTextField();
            filter.setName("referenceFilter");
            filter.putClientProperty("JTextField.placeholderText", "Filter files or references");
            var tree = new JTree();
            tree.setName("referencesTree");
            tree.setRootVisible(false);
            tree.setShowsRootHandles(true);
            tree.setCellRenderer(new DefaultTreeCellRenderer() {
                @Override public Component getTreeCellRendererComponent(JTree tree, Object value, boolean selected,
                        boolean expanded, boolean leaf, int row, boolean hasFocus) {
                    super.getTreeCellRendererComponent(tree, value, selected, expanded, leaf, row, hasFocus);
                    putClientProperty("html.disable", true);
                    setBackgroundNonSelectionColor(editor.config.theme.color("sidebar"));
                    setBackgroundSelectionColor(editor.config.theme.color("selection"));
                    setTextNonSelectionColor(editor.config.theme.color("foreground"));
                    setTextSelectionColor(editor.config.theme.color("foreground"));
                    return this;
                }
            });
            var label = new JLabel();
            var top = new JPanel(new BorderLayout(8, 4));
            top.add(label, BorderLayout.WEST);
            top.add(filter, BorderLayout.CENTER);
            panel.add(top, BorderLayout.NORTH);
            panel.add(new JScrollPane(tree), BorderLayout.CENTER);
            Runnable rebuild = () -> {
                var groups = new TreeMap<String, List<Ref>>();
                String query = filter.getText().strip().toLowerCase(Locale.ROOT);
                for (var ref : refs)
                    if ((ref.file() + " " + ref.label()).toLowerCase(Locale.ROOT).contains(query))
                        groups.computeIfAbsent(ref.file(), ignored -> new ArrayList<>()).add(ref);
                var result = new DefaultMutableTreeNode("References");
                for (var entry : groups.entrySet()) {
                    var node = new DefaultMutableTreeNode(entry.getKey() + " (" + entry.getValue().size() + ")");
                    entry.getValue().forEach(ref -> node.add(new DefaultMutableTreeNode(ref)));
                    result.add(node);
                }
                tree.setModel(new DefaultTreeModel(result));
                for (int row=0; row<tree.getRowCount(); row++) tree.expandRow(row);
                int count = groups.values().stream().mapToInt(List::size).sum();
                label.setText(count + " references in " + groups.size() + " files");
            };
            filter.getDocument().addDocumentListener(new DocumentListener() {
                public void insertUpdate(DocumentEvent e) { rebuild.run(); }
                public void removeUpdate(DocumentEvent e) { rebuild.run(); }
                public void changedUpdate(DocumentEvent e) { rebuild.run(); }
            });
            Runnable navigate = () -> {
                var selection = tree.getLastSelectedPathComponent();
                if (!(selection instanceof DefaultMutableTreeNode node) || !(node.getUserObject() instanceof Ref ref)) return;
                URI uri = URI.create(ref.location().getUri());
                if ("jdt".equals(uri.getScheme())) { library.accept(ref.location()); return; }
                try {
                    Path path = Path.of(uri).toRealPath();
                    editor.open(path);
                    var doc = editor.current();
                    if (doc == null || !path.equals(doc.path)) return;
                    int start = WorkspaceRefactor.offset(doc.area.getText(), ref.location().getRange().getStart());
                    int end = WorkspaceRefactor.offset(doc.area.getText(), ref.location().getRange().getEnd());
                    doc.area.select(start, Math.max(start, end));
                    doc.area.requestFocusInWindow();
                    var bounds = doc.area.modelToView2D(start);
                    if (bounds != null) doc.area.scrollRectToVisible(bounds.getBounds());
                } catch (Exception ex) { editor.status.setText("Reference moved; run Find All References again"); }
            };
            tree.addMouseListener(new MouseAdapter() {
                @Override public void mouseClicked(MouseEvent e) {
                    if (e.getClickCount() == 2 && tree.getPathForLocation(e.getX(),e.getY()) != null) navigate.run();
                }
            });
            tree.getInputMap().put(KeyStroke.getKeyStroke("ENTER"), "navigateReference");
            tree.getActionMap().put("navigateReference", new AbstractAction() {
                @Override public void actionPerformed(ActionEvent e) { navigate.run(); }
            });
            rebuild.run();
            editor.config.theme.paintToolPanel(panel);
            for (int i = editor.terminals.getTabCount() - 1; i >= 0; i--)
                if ("referenceResults".equals(editor.terminals.getComponentAt(i).getName()))
                    editor.terminals.removeTabAt(i);
            editor.terminals.panel("References", panel);
            editor.status.setText(refs.size() + " semantic references found");
        });
    }

    static List<Ref> collect(Path root, List<? extends Location> locations, Map<Path, String> open) {
        var result = new ArrayList<Ref>();
        var cache = new HashMap<>(open);
        var seen = new HashSet<String>();
        for (var location : locations) {
            if (location == null || location.getUri() == null || location.getRange() == null) continue;
            String key = location.getUri() + ":" + location.getRange();
            if (!seen.add(key)) continue;
            try {
                URI uri = URI.create(location.getUri());
                var pos = location.getRange().getStart();
                String file;
                String snippet = "";
                if ("jdt".equals(uri.getScheme())) file = uri.getPath();
                else if ("file".equals(uri.getScheme())) {
                    Path path = Path.of(uri).toRealPath();
                    Path project = root == null ? null : root.toRealPath();
                    file = project != null && path.startsWith(project) ? project.relativize(path).toString() : path.toString();
                    String text = cache.computeIfAbsent(path, p -> {
                        try { return WorkspaceRefactor.readSource(p); } catch (Exception ex) { return ""; }
                    });
                    if (!text.isEmpty()) {
                        int offset = WorkspaceRefactor.offset(text, pos);
                        int start = text.lastIndexOf('\n', Math.max(-1, offset-1)) + 1;
                        int end = text.indexOf('\n', offset);
                        if (end < 0) end = text.length();
                        snippet = text.substring(start, end).strip();
                        if (snippet.length() > 180) snippet = snippet.substring(0,177) + "...";
                    }
                } else continue;
                result.add(new Ref(file, (pos.getLine()+1) + ":" + (pos.getCharacter()+1) + "   " + snippet, location));
            } catch (Exception ex) {
                // Stale entries remain visible even if an external file was moved.
                if (location.getUri().regionMatches(true,0,"file:",0,5) && location.getRange().getStart() != null) {
                    var pos = location.getRange().getStart();
                    result.add(new Ref(location.getUri(), (pos.getLine()+1)+":"+(pos.getCharacter()+1)+"   [source unavailable]", location));
                }
            }
        }
        result.sort(Comparator.comparing(Ref::file)
                .thenComparingInt(r -> r.location().getRange().getStart().getLine())
                .thenComparingInt(r -> r.location().getRange().getStart().getCharacter()));
        return List.copyOf(result);
    }
}
