package ch.framedev.ui;

import static ch.framedev.ui.ExplorerFiles.Kind.*;

import static javax.swing.JOptionPane.*;

import ch.framedev.config.Platform;

import java.awt.*;
import java.awt.datatransfer.*;
import java.awt.event.*;
import java.io.File;
import java.io.IOException;
import java.nio.file.*;
import java.util.List;
import java.util.concurrent.ExecutionException;

import javax.swing.*;

final class ExplorerMenu {
    private final Editor editor;
    private final Clipboard clipboard;
    private FileSelection cut;
    private boolean busy;

    ExplorerMenu(Editor editor, Clipboard clipboard) {
        this.clipboard = clipboard;
        this.editor = editor;
    }

    private enum Command {
        FILE("File…", "new", "alt INSERT"),
        DIRECTORY("Directory…", "folder", null),
        CLASS("Java Class…", "code", null),
        OPEN("Open", "open", "ENTER"),
        CUT("Cut", "cut", "ctrl X"),
        COPY("Copy", "copy", "ctrl C"),
        PASTE("Paste", "paste", "ctrl V"),
        DUPLICATE("Duplicate…", "copy", "ctrl D"),
        ABSOLUTE("Absolute Path", null, "ctrl shift C"),
        RELATIVE("Path from Project Root", null, null),
        NAME("File Name", null, null),
        RENAME("Rename…", "rename", "shift F6"),
        DELETE("Delete…", "delete", "DELETE"),
        TERMINAL("Open in Terminal", "terminal", null),
        REVEAL("Show in File Manager", "folder", null),
        REFRESH("Refresh", "refresh", "F5");
        final String title, icon, key;

        Command(String title, String icon, String key) {
            this.title = title;
            this.icon = icon;
            this.key = key;
        }
    }

    void install(JTree tree) {
        for (var command : Command.values()) {
            if (command.key != null) bind(tree, command.key, () -> run(tree, command));
        }
        bind(tree, "F2", () -> run(tree, Command.RENAME));
        Runnable context =
                () -> {
                    if (tree.getSelectionCount() == 0) tree.setSelectionRow(0);
                    var row = tree.getPathBounds(tree.getSelectionPath());
                    popup(tree).show(tree, row.x, row.y + row.height);
                };
        bind(tree, "shift F10", context);
        bind(tree, "CONTEXT_MENU", context);
    }

    private static void bind(JTree tree, String stroke, Runnable action) {
        tree.getInputMap().put(Platform.shortcut(stroke), stroke);
        tree.getActionMap()
                .put(
                        stroke,
                        new AbstractAction() {
                            @Override
                            public void actionPerformed(ActionEvent e) {
                                action.run();
                            }
                        });
    }

    private static Explorer.Entry selected(JTree tree) {
        return tree.getLastSelectedPathComponent() instanceof Explorer.Entry entry
                ? entry
                : (Explorer.Entry) tree.getModel().getRoot();
    }

    JPopupMenu popup(JTree tree) {
        var entry = selected(tree);
        var menu = new JPopupMenu();
        JMenu create = new JMenu("New");
        create.setIcon(new Glyph("new", 16));
        for (var command : List.of(Command.FILE, Command.DIRECTORY, Command.CLASS))
            create.add(item(tree, command));
        create.add(editor.actions.get("newJava"));
        menu.add(create);
        var open = item(tree, Command.OPEN);
        if (entry.directory)
            open.setText(tree.isExpanded(tree.getSelectionPath()) ? "Collapse" : "Expand");
        menu.add(open);
        if (!entry.directory) {
            var reload = editor.project.reloadItem(() -> entry.path);
            if (reload.isVisible()) menu.add(reload);
        }
        menu.addSeparator();
        if (!entry.isRoot()) {
            menu.add(item(tree, Command.CUT));
            menu.add(item(tree, Command.COPY));
        }
        var paste = item(tree, Command.PASTE);
        try {
            paste.setEnabled(
                    !busy && clipboard.isDataFlavorAvailable(DataFlavor.javaFileListFlavor));
        } catch (IllegalStateException ex) {
            paste.setEnabled(false);
        }
        menu.add(paste);
        if (!entry.isRoot()) menu.add(item(tree, Command.DUPLICATE));
        JMenu paths = new JMenu("Copy Path");
        paths.setIcon(new Glyph("copy", 16));
        for (var command : List.of(Command.ABSOLUTE, Command.RELATIVE, Command.NAME))
            paths.add(item(tree, command));
        menu.add(paths);
        if (!entry.isRoot()) {
            menu.addSeparator();
            menu.add(item(tree, Command.RENAME));
            menu.add(item(tree, Command.DELETE));
        }
        menu.addSeparator();
        menu.add(item(tree, Command.TERMINAL));
        menu.add(item(tree, Command.REVEAL));
        menu.add(item(tree, Command.REFRESH));
        return menu;
    }

    private JMenuItem item(JTree tree, Command command) {
        var item = new JMenuItem(command.title);
        if (command.icon != null) item.setIcon(new Glyph(command.icon, 16));
        if (command.key != null) item.setAccelerator(Platform.shortcut(command.key));
        item.setEnabled(!busy);
        item.addActionListener(e -> run(tree, command));
        return item;
    }

    private void run(JTree tree, Command command) {
        if (busy) return;
        var entry = selected(tree);
        Path source = entry.path;
        Path folder = entry.directory ? source : source.getParent();
        try {
            if (entry.isRoot()
                    && switch (command) {
                        case CUT, COPY, RENAME, DELETE, DUPLICATE -> true;
                        default -> false;
                    }) return;
            switch (command) {
                case FILE, DIRECTORY, CLASS -> {
                    var kind =
                            switch (command) {
                                case DIRECTORY -> DIRECTORY;
                                case CLASS -> JAVA_CLASS;
                                default -> FILE;
                            };
                    var name = ask("New " + command.title.replace("…", ""), "");
                    if (name == null) return;
                    var path = ExplorerFiles.create(folder, name, kind);
                    editor.explorer.refresh(path);
                    if (kind != DIRECTORY) {
                        editor.open(path);
                        var tab = editor.current();
                        if (kind == JAVA_CLASS && tab != null && path.toRealPath().equals(tab.path))
                            tab.area.setCaretPosition(
                                    tab.area.getLineEndOffset(tab.area.getLineCount() - 3) - 1);
                    }
                }
                case OPEN -> {
                    var path = new javax.swing.tree.TreePath(entry.getPath());
                    if (!entry.directory) editor.openInteractive(source);
                    else if (tree.isExpanded(path)) tree.collapsePath(path);
                    else tree.expandPath(path);
                }
                case CUT, COPY -> {
                    var data = new FileSelection(source);
                    clipboard.setContents(
                            data,
                            (cb, contents) -> {
                                if (cut == data) cut = null;
                            });
                    cut = command == Command.CUT ? data : null;
                }
                case PASTE -> paste(folder);
                case DUPLICATE -> duplicate(source, source.getParent());
                case ABSOLUTE, RELATIVE, NAME -> {
                    String text =
                            switch (command) {
                                case ABSOLUTE -> source.toString();
                                case RELATIVE ->
                                        entry.isRoot()
                                                ? "."
                                                : editor.explorer
                                                        .directory()
                                                        .relativize(source)
                                                        .toString();
                                default -> entry.toString();
                            };
                    clipboard.setContents(new StringSelection(text), null);
                }
                case RENAME -> {
                    String name = ask("Rename", entry.toString());
                    if (name != null && !name.equals(entry.toString()))
                        move(source, ExplorerFiles.child(source.getParent(), name));
                }
                case DELETE -> delete(source);
                case TERMINAL -> editor.terminals.open(folder);
                case REVEAL -> ExplorerFiles.reveal(source);
                case REFRESH -> editor.explorer.refresh(source);
            }
        } catch (FileAlreadyExistsException ex) {
            editor.error(new IOException("A file or folder already exists at " + ex.getFile()));
        } catch (Exception ex) {
            editor.error(ex);
        }
    }

    private String ask(String title, String initial) {
        return (String) showInputDialog(editor, "Name", title, PLAIN_MESSAGE, null, null, initial);
    }

    private record FileSelection(Path path) implements Transferable {
        public DataFlavor[] getTransferDataFlavors() {
            return new DataFlavor[] {DataFlavor.javaFileListFlavor};
        }

        public boolean isDataFlavorSupported(DataFlavor f) {
            return DataFlavor.javaFileListFlavor.equals(f);
        }

        public Object getTransferData(DataFlavor f) throws UnsupportedFlavorException {
            if (!isDataFlavorSupported(f)) throw new UnsupportedFlavorException(f);
            return List.of(path.toFile());
        }
    }

    private void paste(Path folder) throws Exception {
        if (!clipboard.isDataFlavorAvailable(DataFlavor.javaFileListFlavor)) return;
        var files = (List<?>) clipboard.getData(DataFlavor.javaFileListFlavor);
        if (files.size() != 1) throw new IOException("Paste one file or folder at a time.");
        var source = ((File) files.getFirst()).toPath().toAbsolutePath().normalize();
        if (source.getFileName() == null || source.equals(editor.explorer.directory())) return;
        var destination = folder.resolve(source.getFileName());
        if (cut != null && cut.path().equals(source)) {
            if (!source.equals(destination)) move(source, destination);
            cut = null;
        } else if (Files.exists(destination, LinkOption.NOFOLLOW_LINKS)) duplicate(source, folder);
        else copy(source, destination);
    }

    private void duplicate(Path source, Path folder) throws IOException {
        String old = source.getFileName().toString();
        int dot = Files.isDirectory(source) ? -1 : old.lastIndexOf('.');
        String name =
                ask(
                        "Duplicate",
                        dot > 0
                                ? old.substring(0, dot) + " copy" + old.substring(dot)
                                : old + " copy");
        if (name != null) copy(source, ExplorerFiles.child(folder, name));
    }

    void move(Path source, Path destination) throws IOException {
        Path from = ExplorerFiles.physical(source);
        Path to = ExplorerFiles.physical(destination);
        ExplorerFiles.transfer(source, destination, true);
        editor.relocateTabs(from, to);
        editor.explorer.refresh(destination, source);
    }

    private void copy(Path source, Path destination) {
        background(
                () -> ExplorerFiles.transfer(source, destination, false),
                () -> editor.explorer.refresh(destination));
    }

    private void delete(Path source) throws IOException {
        boolean trash = ExplorerFiles.hasTrash();
        String label = trash ? "Move to Trash" : "Delete permanently";
        String message =
                label + "?\n" + source + "\n\nUnsaved edits will stay open in untitled tabs.";
        if (showOptionDialog(
                        editor,
                        message,
                        label,
                        YES_NO_OPTION,
                        WARNING_MESSAGE,
                        null,
                        new Object[] {label, "Cancel"},
                        "Cancel")
                != 0) return;
        Path from = ExplorerFiles.physical(source);
        background(
                () -> ExplorerFiles.delete(source, trash),
                () -> {
                    editor.relocateTabs(from, null);
                    editor.explorer.refresh(source.getParent());
                });
    }

    private interface Operation {
        void run() throws Exception;
    }

    private void background(Operation work, Runnable complete) {
        busy = true;
        editor.explorer.setCursor(Cursor.getPredefinedCursor(Cursor.WAIT_CURSOR));
        new SwingWorker<Void, Void>() {
            @Override
            protected Void doInBackground() throws Exception {
                work.run();
                return null;
            }

            @Override
            protected void done() {
                busy = false;
                editor.explorer.setCursor(Cursor.getDefaultCursor());
                if (!editor.isDisplayable()) return;
                try {
                    get();
                    complete.run();
                } catch (ExecutionException ex) {
                    editor.error(new IOException(ex.getCause().getMessage(), ex.getCause()));
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                }
            }
        }.execute();
    }
}
