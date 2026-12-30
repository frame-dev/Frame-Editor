package ch.framedev.ui;

import ch.framedev.config.Platform;

import java.awt.Font;
import java.awt.event.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.function.Consumer;

import javax.swing.*;
import javax.swing.tree.*;

class Explorer extends JScrollPane {
    private final Editor editor;
    final ExplorerMenu menu;
    private JTree tree;
    private final Zoom zoom = new Zoom();
    private Font baseFont;
    private int baseRowHeight;
    private int iconSize = 16;
    private Path directory;

    Explorer(Editor editor) {
        this.editor = editor;
        menu = new ExplorerMenu(editor, getToolkit().getSystemClipboard());
    }

    Path directory() {
        return directory;
    }

    @Override
    protected void processMouseWheelEvent(MouseWheelEvent event) {
        if (!Platform.zoom(event) || !editor.config.settings.flag("zoomWithCtrl")) {
            super.processMouseWheelEvent(event);
            return;
        }
        if (zoom.adjust(event, baseFont.getSize())) {
            applyZoom((JTree) getViewport().getView(), event.getY() - getViewport().getY());
        }
    }

    void resetZoom() {
        zoom.reset();
        applyZoom((JTree) getViewport().getView(), 0);
    }

    private void applyZoom(JTree tree, int pointerY) {
        // Keep the same row under the pointer when the tree changes height.
        var viewport = getViewport();
        var position = viewport.getViewPosition();
        int top = tree.getInsets().top;
        double row = (position.y + pointerY - top) / (double) tree.getRowHeight();
        int size = zoom.size(baseFont.getSize());
        float scale = size / baseFont.getSize2D();
        iconSize = Math.round(16 * scale);
        tree.setFont(baseFont.deriveFont((float) size));
        tree.setRowHeight(Math.round(baseRowHeight * scale));
        int maxY = Math.max(0, tree.getPreferredSize().height - viewport.getExtentSize().height);
        position.y = Math.clamp(Math.round(row * tree.getRowHeight()) + top - pointerY, 0, maxY);
        viewport.setViewPosition(position);
    }

    void showFolder(Path path, Consumer<Path> open) {
        directory = path.toAbsolutePath().normalize();
        Entry root = new Entry(directory);
        root.load();
        tree =
                new JTree(root) {
                    @Override
                    public String getToolTipText(MouseEvent event) {
                        int row = getRowForLocation(event.getX(), event.getY());
                        if (row < 0 || getVisibleRect().contains(getRowBounds(row))) return null;
                        return getPathForRow(row).getLastPathComponent().toString();
                    }
                };
        ToolTipManager.sharedInstance().registerComponent(tree);
        baseFont = tree.getFont();
        baseRowHeight = tree.getRowHeight();
        tree.setBorder(BorderFactory.createEmptyBorder(2, 6, 8, 6));
        setBorder(BorderFactory.createEmptyBorder());
        tree.setCellRenderer(
                new DefaultTreeCellRenderer() {
                    @Override
                    public java.awt.Component getTreeCellRendererComponent(
                            JTree tree,
                            Object value,
                            boolean selected,
                            boolean expanded,
                            boolean leaf,
                            int row,
                            boolean focus) {
                        super.getTreeCellRendererComponent(
                                tree, value, selected, expanded, leaf, row, focus);
                        if (value instanceof Entry e) {
                            setIcon(
                                    e.directory
                                            ? new Glyph("folder", iconSize)
                                            : Glyph.file(e.toString(), iconSize));
                            setIconTextGap(iconSize / 2);
                        }
                        return this;
                    }
                });
        tree.addTreeWillExpandListener(
                new javax.swing.event.TreeWillExpandListener() {
                    public void treeWillExpand(javax.swing.event.TreeExpansionEvent e) {
                        if (e.getPath().getLastPathComponent() instanceof Entry entry) entry.load();
                    }

                    public void treeWillCollapse(javax.swing.event.TreeExpansionEvent e) {}
                });
        tree.getSelectionModel().setSelectionMode(TreeSelectionModel.SINGLE_TREE_SELECTION);
        menu.install(tree);
        tree.addMouseListener(
                new MouseAdapter() {
                    @Override
                    public void mousePressed(MouseEvent e) {
                        popup(e);
                    }

                    @Override
                    public void mouseReleased(MouseEvent e) {
                        popup(e);
                    }

                    private void popup(MouseEvent event) {
                        if (!event.isPopupTrigger()) return;
                        int row = tree.getClosestRowForLocation(event.getX(), event.getY());
                        var bounds = tree.getRowBounds(row);
                        if (bounds != null
                                && bounds.contains(bounds.x, event.getY())
                                && tree.getPathForRow(row).getLastPathComponent() instanceof Entry)
                            tree.setSelectionRow(row);
                        else tree.setSelectionRow(0);
                        tree.requestFocusInWindow();
                        menu.popup(tree).show(tree, event.getX(), event.getY());
                    }

                    @Override
                    public void mouseClicked(MouseEvent e) {
                        if (!SwingUtilities.isLeftMouseButton(e) || e.getClickCount() != 2) return;
                        var item = tree.getPathForLocation(e.getX(), e.getY());
                        if (item != null
                                && item.getLastPathComponent() instanceof Entry entry
                                && Files.isRegularFile(entry.path)) open.accept(entry.path);
                    }
                });
        setViewportView(tree);
        applyZoom(tree, 0);
    }

    void collapseAll() {
        if (tree == null) return;
        for (int row = tree.getRowCount() - 1; row > 0; row--) tree.collapseRow(row);
        tree.expandRow(0);
    }

    void applyTheme(ch.framedev.theme.Theme theme) {
        var background = new javax.swing.plaf.ColorUIResource(theme.color("sidebar"));
        setBackground(background);
        getViewport().setBackground(background);
        if (tree != null) {
            tree.setBackground(background);
            tree.setForeground(new javax.swing.plaf.ColorUIResource(theme.color("foreground")));
            if (tree.getCellRenderer() instanceof DefaultTreeCellRenderer renderer) {
                renderer.setBackgroundNonSelectionColor(background);
                renderer.setTextNonSelectionColor(theme.color("foreground"));
                renderer.setBackgroundSelectionColor(theme.color("selection"));
            }
        }
    }

    void refresh(Path selection) {
        refresh(selection, null);
    }

    // Restore expanded paths, including descendants of a renamed directory.
    void refresh(Path selection, Path movedFrom) {
        if (tree == null || directory == null) return;
        if (selection == null) {
            var selected = tree.getSelectionPath();
            selection =
                    selected != null && selected.getLastPathComponent() instanceof Entry entry
                            ? entry.path
                            : directory;
        }
        if (!selection.startsWith(directory)) return;
        var expanded = new ArrayList<Path>();
        var paths = tree.getExpandedDescendants(new TreePath(tree.getModel().getRoot()));
        if (paths != null)
            while (paths.hasMoreElements()) {
                var node = paths.nextElement().getLastPathComponent();
                if (node instanceof Entry entry) {
                    Path path = entry.path;
                    if (movedFrom != null && path.startsWith(movedFrom))
                        path = selection.resolve(movedFrom.relativize(path));
                    expanded.add(path);
                }
            }
        var root = new Entry(directory);
        root.load();
        tree.setModel(new DefaultTreeModel(root));
        for (var path : expanded) {
            TreePath restored = locate(root, path);
            if (restored != null) tree.expandPath(restored);
        }
        TreePath target = locate(root, selection);
        if (target == null) target = new TreePath(root);
        tree.setSelectionPath(target);
        tree.scrollPathToVisible(target);
    }

    private TreePath locate(Entry entry, Path path) {
        if (path.equals(directory)) return new TreePath(entry);
        for (Path part : directory.relativize(path)) {
            entry.load();
            Entry next = null;
            for (int i = 0; i < entry.getChildCount(); i++) {
                if (entry.getChildAt(i) instanceof Entry child
                        && child.path.getFileName().equals(part)) {
                    next = child;
                    break;
                }
            }
            if (next == null) return null;
            entry = next;
        }
        return new TreePath(entry.getPath());
    }

    static class Entry extends DefaultMutableTreeNode {
        final Path path;
        final boolean directory;

        Entry(Path p) {
            super(p.getFileName() == null ? p : p.getFileName());
            path = p;
            directory = Files.isDirectory(p);
            if (directory) add(new DefaultMutableTreeNode("Loading…"));
        }

        void load() {
            if (getChildCount() != 1 || getChildAt(0) instanceof Entry) return;
            removeAllChildren();
            try (var paths = Files.list(path)) {
                paths.sorted(
                                java.util.Comparator.comparing((Path p) -> !Files.isDirectory(p))
                                        .thenComparing(Path::toString))
                        .forEach(p -> add(new Entry(p)));
            } catch (IOException | UncheckedIOException e) {
                add(new DefaultMutableTreeNode("Cannot read folder"));
            }
        }
    }
}
