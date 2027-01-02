package ch.framedev.ui;

import static ch.framedev.config.InterfaceScale.px;

import ch.framedev.config.Platform;

import java.awt.Font;
import java.awt.event.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.function.Consumer;

import javax.swing.*;
import javax.swing.tree.*;

// Runtime-only Swing component; Frame persists data, not the live component graph.
@SuppressWarnings("serial")
class Explorer extends JScrollPane {
    private final Editor editor;
    final ExplorerMenu menu;
    private JTree tree;
    private final Zoom zoom = new Zoom();
    private Font baseFont;
    private int baseRowHeight;
    private int iconSize = 16;
    private Path directory;
    private long refreshVersion;
    private Thread refreshWorker;
    private final java.util.Set<Thread> branchWorkers = java.util.concurrent.ConcurrentHashMap.newKeySet();
    private final java.util.concurrent.Semaphore branchSlots = new java.util.concurrent.Semaphore(2);

    Explorer(Editor editor) {
        this.editor = editor;
        menu = new ExplorerMenu(editor, getToolkit().getSystemClipboard());
    }

    void focusTree(){
        if(tree==null)return;
        if(tree.getSelectionCount()==0&&tree.getRowCount()>0)tree.setSelectionRow(0);
        tree.requestFocusInWindow();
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
            if (editor.windowPreferences != null) editor.windowPreferences.changed();
        }
    }

    void resetZoom() {
        zoom.reset();
        if (tree != null && baseFont != null) applyZoom(tree, 0);
        if (editor.windowPreferences != null) editor.windowPreferences.changed();
    }

    int zoomOffset() { return zoom.offset(); }

    void restoreZoom(int offset) {
        zoom.restore(offset);
        if (tree != null && baseFont != null) applyZoom(tree, 0);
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
        refreshVersion++;
        cancelBranchReads();
        if (refreshWorker != null) refreshWorker.interrupt();
        if (tree != null) ToolTipManager.sharedInstance().unregisterComponent(tree);
        directory = path.toAbsolutePath().normalize();
        Entry root = new Entry(directory);
        root.ensure(true);
        tree =
                new JTree(root) {
                    @Override
                    public String getToolTipText(MouseEvent event) {
                        int row = getRowForLocation(event.getX(), event.getY());
                        if (row < 0 || getVisibleRect().contains(getRowBounds(row))) return null;
                        return getPathForRow(row).getLastPathComponent().toString();
                    }
                };
        tree.setName("projectExplorerTree");
        tree.getAccessibleContext().setAccessibleName("Project Explorer files");
        tree.getAccessibleContext().setAccessibleDescription("Use arrow keys to select files, Enter to open, and Shift+F10 for commands.");
        ToolTipManager.sharedInstance().registerComponent(tree);
        baseFont = tree.getFont();
        baseRowHeight = tree.getRowHeight();
        tree.setBorder(BorderFactory.createEmptyBorder(px(2), px(6), px(8), px(6)));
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
                            putClientProperty("html.disable",true);
                        }
                        return this;
                    }
                });
        tree.addTreeWillExpandListener(
                new javax.swing.event.TreeWillExpandListener() {
                    public void treeWillExpand(javax.swing.event.TreeExpansionEvent e) {
                        if (e.getPath().getLastPathComponent() instanceof Entry entry) loadBranch(entry, tree, true);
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
                        if (e.getSource() != tree || !SwingUtilities.isLeftMouseButton(e) || e.getClickCount() != 2) return;
                        // Match the visible row, rather than just the text/icon rectangle.
                        // Full-row selection styling and zoom can put the cursor to the
                        // right of a label. A click below the last row or on an expand
                        // handle must not open an unrelated file.
                        int row = tree.getClosestRowForLocation(e.getX(), e.getY());
                        var bounds = tree.getRowBounds(row);
                        if (bounds == null || e.getY() < bounds.y || e.getY() >= bounds.y + bounds.height
                                || e.getX() < bounds.x || e.getX() >= tree.getWidth()) return;
                        var item = tree.getPathForRow(row);
                        if (item != null
                                && item.getLastPathComponent() instanceof Entry entry
                                && !entry.directory) open.accept(entry.path);
                    }
                });
        setViewportView(tree);
        applyZoom(tree, 0);
        if (!root.loaded) loadBranch(root, tree, false);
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
                renderer.setTextNonSelectionColor(ch.framedev.theme.ThemePalette.readable(theme.color("foreground"),background));
                renderer.setBackgroundSelectionColor(theme.color("selection"));
                renderer.setTextSelectionColor(ch.framedev.theme.ThemePalette.readable(theme.color("foreground"),theme.color("selection")));
            }
        }
    }

    void refresh(Path selection) {
        refresh(selection, null);
    }

    // Refresh only the branches needed to restore the user's view. On a wide project
    // prepare the replacement tree off the Swing event thread and swap it once.
    void refresh(Path selection, Path movedFrom) {
        if (tree == null || directory == null) return;
        if (selection == null) {
            var selected = tree.getSelectionPath();
            selection = selected != null && selected.getLastPathComponent() instanceof Entry entry
                    ? entry.path : directory;
        }
        if (!selection.startsWith(directory)) return;
        var expanded = new ArrayList<Path>();
        var paths = tree.getExpandedDescendants(new TreePath(tree.getModel().getRoot()));
        if (paths != null) while (paths.hasMoreElements()) {
            var node = paths.nextElement().getLastPathComponent();
            if (node instanceof Entry entry) {
                Path path = entry.path;
                if (movedFrom != null && path.startsWith(movedFrom))
                    path = selection.resolve(movedFrom.relativize(path));
                expanded.add(path);
            }
        }
        expanded.sort(Comparator.comparingInt(Path::getNameCount));
        var root = new Entry(directory);
        var selected = selection;
        var expected = tree;
        long request = ++refreshVersion;
        if (refreshWorker != null) refreshWorker.interrupt();
        if (expanded.size() <= 8 && prepare(root, expanded, selected, true)) {
            restore(root, expanded, selected);
            return;
        }
        refreshWorker = Thread.startVirtualThread(() -> {
            try {
                prepare(root, expanded, selected, false);
                SwingUtilities.invokeLater(() -> {
                    if (tree == expected && request == refreshVersion) restore(root, expanded, selected);
                });
            } catch (java.util.concurrent.CancellationException ignored) {}
        });
    }

    private static boolean prepare(Entry root, List<Path> expanded, Path selection, boolean small) {
        if (!root.ensure(small)) return false;
        for (var path : expanded) if (!preparePath(root, path, true, small)) return false;
        return preparePath(root, selection, false, small);
    }

    private static boolean preparePath(Entry root, Path target, boolean loadTarget, boolean small) {
        if (!target.startsWith(root.path)) return true;
        Entry entry = root;
        for (Path part : root.path.relativize(target)) {
            if (part.toString().isEmpty()) continue;
            if (!entry.ensure(small)) return false;
            entry = entry.child(part);
            if (entry == null) return true; // A deleted path falls back to the root.
        }
        return !loadTarget || entry.ensure(small);
    }

    private void restore(Entry root, List<Path> expanded, Path selection) {
        cancelBranchReads();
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

    private static TreePath locate(Entry root, Path path) {
        if (!path.startsWith(root.path)) return null;
        Entry entry = root;
        for (Path part : root.path.relativize(path)) {
            if (part.toString().isEmpty()) continue;
            entry = entry.child(part);
            if (entry == null) return null;
        }
        return new TreePath(entry.getPath());
    }

    private void cancelBranchReads() {
        for (var worker : branchWorkers) worker.interrupt();
    }

    private void loadBranch(Entry entry, JTree expected, boolean probe) {
        if (entry.loaded || entry.loading || !entry.directory) return;
        if (probe && entry.ensure(true)) return;
        entry.loading = true;
        var worker = Thread.ofVirtual().unstarted(() -> {
            try {
                branchSlots.acquire();
                try {
                    var children = Entry.read(entry.path, Entry.MAX_DIRECTORY_ENTRIES);
                    SwingUtilities.invokeLater(() -> {
                        if (tree != expected || expected.getModel().getRoot() != entry.getRoot()) return;
                        var path = new TreePath(entry.getPath());
                        boolean wasExpanded = expected.isExpanded(path);
                        entry.attach(children);
                        ((DefaultTreeModel) expected.getModel()).nodeStructureChanged(entry);
                        if (wasExpanded || entry.isRoot()) expected.expandPath(path);
                    });
                } finally { branchSlots.release(); }
            } catch (InterruptedException | java.util.concurrent.CancellationException ignored) {
                Thread.currentThread().interrupt();
            } finally { branchWorkers.remove(Thread.currentThread()); }
        });
        branchWorkers.add(worker);
        worker.start();
    }


    static class Entry extends DefaultMutableTreeNode {
        private static final int SMALL_DIRECTORY = 128;
        private static final int MAX_DIRECTORY_ENTRIES = 100_000;
        final Path path;
        final boolean directory;
        // This state is EDT-owned except when preparing detached trees in a worker.
        boolean loaded, loading;

        Entry(Path p) { this(p, Files.isDirectory(p)); }
        private Entry(Path p, boolean directory) {
            super(p.getFileName() == null ? p : p.getFileName());
            path = p;
            this.directory = directory;
            if (directory) add(new DefaultMutableTreeNode("Loading…"));
            else loaded = true;
        }

        // A small directory remains immediate. At most SMALL_DIRECTORY names are probed
        // before moving the entire listing to a worker. Sort cached types, never call
        // Files.isDirectory repeatedly from a sort comparator.
        boolean ensure(boolean small) {
            if (loaded) return true;
            var children = read(path, small ? SMALL_DIRECTORY : MAX_DIRECTORY_ENTRIES);
            if (children == null) return false;
            attach(children);
            return true;
        }

        void load() { ensure(false); }
        Entry child(Path name) {
            for (int i = 0; i < getChildCount(); i++)
                if (getChildAt(i) instanceof Entry child && child.path.getFileName().equals(name)) return child;
            return null;
        }

        private static List<DefaultMutableTreeNode> read(Path path, int limit) {
            try (var stream = Files.newDirectoryStream(path)) {
                var paths = new ArrayList<Path>();
                boolean truncated = false;
                for (Path p : stream) {
                    if (Thread.currentThread().isInterrupted()) throw new java.util.concurrent.CancellationException();
                    if (paths.size() >= limit) {
                        if (limit == SMALL_DIRECTORY) return null;
                        truncated = true;
                        break;
                    }
                    paths.add(p);
                }
                var result = new ArrayList<Entry>(paths.size());
                for (Path p : paths) {
                    if (Thread.currentThread().isInterrupted()) throw new java.util.concurrent.CancellationException();
                    result.add(new Entry(p, Files.isDirectory(p)));
                }
                result.sort(Comparator.comparing((Entry value) -> !value.directory)
                        .thenComparing(value -> value.path.toString()));
                var nodes = new ArrayList<DefaultMutableTreeNode>(result);
                if (truncated) nodes.add(new DefaultMutableTreeNode("Directory display limited to 100,000 entries"));
                return nodes;
            } catch (IOException | UncheckedIOException | DirectoryIteratorException e) {
                return List.of(new DefaultMutableTreeNode("Cannot read folder"));
            }
        }

        private void attach(List<DefaultMutableTreeNode> children) {
            removeAllChildren();
            for (var child : children) add(child);
            loaded = true;
            loading = false;
        }
    }
}
