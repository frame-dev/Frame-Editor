package ch.framedev.ui;

import ch.framedev.config.Yaml;

import com.google.gson.Gson;

import java.awt.*;
import java.io.*;
import java.nio.channels.*;
import java.nio.file.*;
import java.util.*;
import java.util.List;
import java.util.concurrent.*;

import javax.swing.*;

final class Sessions {
    record Tab(String file, int caret, String syntax, String draft, long stamp, boolean second) {}

    record State(
            String folder, List<String> recent, List<Tab> tabs, int selected, int orientation) {}

    private final Editor e;
    private final List<String> recent = new ArrayList<>();
    private static final Gson JSON = new Gson();
    private final Path file = Yaml.HOME.resolve("session.json");
    private final javax.swing.Timer timer = new javax.swing.Timer(5000, event -> snapshot(false));
    private final ExecutorService writer =
            Executors.newSingleThreadExecutor(Thread.ofVirtual().factory());
    private FileChannel lock;
    private State last;

    Sessions(Editor e) {
        this.e = e;
    }

    void start(boolean restore) {
        try {
            lock =
                    FileChannel.open(
                            file.resolveSibling("session.lock"),
                            StandardOpenOption.CREATE,
                            StandardOpenOption.WRITE);
            if (lock.tryLock() == null) {
                lock.close();
                lock = null;
                e.status.setText("Another window owns session recovery");
                return;
            }
            if (Files.exists(file)) {
                State state = null;
                try {
                    state = readState(file);
                } catch (com.google.gson.JsonParseException malformed) {
                    // Keep the original recovery data before allowing a new snapshot.
                    Path backup = Files.createTempFile(file.getParent(), "session-corrupt-", ".json");
                    Files.copy(file, backup, StandardCopyOption.REPLACE_EXISTING);
                    e.status.setText("Invalid session data preserved in " + backup.getFileName());
                }
                if (state != null) {
                    recent.addAll(state.recent);
                    boolean reopen = restore && e.config.settings.flag("restoreSession");
                    Path savedFolder = validPath(state.folder);
                    if (reopen && savedFolder != null && Files.isDirectory(savedFolder))
                        e.folder(savedFolder);
                    if (!restore) remember(e.projectDirectory());
                    restore(state, reopen);
                }
            }
            if (e.documents.isEmpty()) e.startScreen();
            timer.start();
        } catch (Exception ex) {
            close();
            e.error(ex);
        }
    }

    static State readState(Path file) throws IOException {
        State state = JSON.fromJson(Files.readString(file), State.class);
        if (state == null || state.recent == null || state.tabs == null)
            throw new com.google.gson.JsonParseException("Incomplete session data");
        if (state.tabs.stream().anyMatch(Objects::isNull))
            throw new com.google.gson.JsonParseException("Invalid session tab");
        var recent = state.recent.stream().filter(Objects::nonNull)
                .filter(path -> validPath(path) != null).distinct().limit(12).toList();
        int orientation = state.orientation == JSplitPane.VERTICAL_SPLIT
                ? JSplitPane.VERTICAL_SPLIT : JSplitPane.HORIZONTAL_SPLIT;
        return new State(state.folder, recent, state.tabs, state.selected, orientation);
    }

    private static Path validPath(String path) {
        if (path == null || path.isBlank()) return null;
        try {
            return Path.of(path);
        } catch (InvalidPathException invalid) {
            return null;
        }
    }

    void restore(State s, boolean reopen) throws IOException {
        ch.framedev.editor.DocumentTab selected = null;
        for (int i = 0; i < s.tabs.size(); i++) {
            Tab t = s.tabs.get(i);
            if (!reopen && t.draft == null) continue;
            Path path = validPath(t.file);
            if (t.file != null && path == null && t.draft == null) continue;
            if (path != null && (!Files.isRegularFile(path) || !Files.isReadable(path))) {
                if (t.draft == null) continue;
                path = null;
            }
            if (path != null
                    && t.draft != null
                    && (Files.getLastModifiedTime(path).toMillis() != t.stamp || !reopen))
                path = null;
            if (t.second && reopen && !e.documents.isEmpty()) e.views.split(s.orientation, false);
            else e.views.active = e.tabs;
            int count = e.documents.size();
            e.open(path);
            if (e.documents.size() == count) {
                if (t.draft == null) continue;
                e.open(null);
            }
            var d = e.current();
            d.override = t.syntax;
            if (t.syntax != null) e.configure(d);
            if (t.draft != null) {
                d.area.setText(t.draft);
                d.dirty = true;
                if (path == null && t.file != null)
                    e.views
                            .group(d)
                            .setToolTipTextAt(
                                    e.views.group(d).indexOfComponent(d.pane),
                                    "Recovered from " + t.file);
            }
            d.area.setCaretPosition(Math.clamp(t.caret, 0, d.area.getDocument().getLength()));
            if (i == s.selected) selected = d;
        }
        if (selected != null) e.select(selected);
    }

    State capture(boolean clean) {
        var tabs = new ArrayList<Tab>();
        int current = 0;
        for (var group : List.of(e.tabs, e.views.other))
            for (int i = 0; i < group.getTabCount(); i++) {
                var d = e.documents.get(group.getComponentAt(i));
                if (d == null || (clean && d.path == null && d.dirty)) continue;
                if (d == e.current()) current = tabs.size();
                if (d.readOnly()) continue;
                String draft =
                        !clean && d.dirty && e.config.settings.flag("autosave")
                                ? d.area.getText()
                                : null;
                tabs.add(
                        new Tab(
                                d.path == null ? null : d.path.toString(),
                                d.area.getCaretPosition(),
                                d.override,
                                draft,
                                d.stamp,
                                group != e.tabs));
            }
        return new State(
                e.projectDirectory().toString(),
                List.copyOf(recent),
                tabs,
                current,
                e.views.split.getOrientation());
    }

    void snapshot(boolean clean) {
        if (lock == null) return;
        var state = capture(clean);
        if (state.equals(last)) return;
        last = state;
        writer.submit(
                () -> {
                    try {
                        write(file, JSON.toJson(state));
                    } catch (IOException ex) {
                        SwingUtilities.invokeLater(
                                () -> {
                                    last = null;
                                    e.status.setText("Recovery failed · " + ex.getMessage());
                                });
                    }
                });
    }

    static void write(Path file, String text) throws IOException {
        var temp = Files.createTempFile(file.getParent(), ".frame-", ".tmp");
        try {
            Files.writeString(temp, text);
            try {
                Files.move(
                        temp,
                        file,
                        StandardCopyOption.ATOMIC_MOVE,
                        StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException ex) {
                Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    void remember(Path dir) {
        recent.remove(dir.toString());
        recent.addFirst(dir.toString());
        if (recent.size() > 12) recent.removeLast();
    }

    JPanel buttons() {
        var panel = new JPanel(new GridLayout(0, 1, 0, 1));
        panel.setOpaque(false);
        if (!recent.isEmpty()) panel.add(new JLabel("RECENT PROJECTS"));
        for (var path : recent.stream().limit(3).toList()) {
            var b = new JButton(path, new Glyph("folder", 16));
            b.setHorizontalAlignment(SwingConstants.LEFT);
            b.putClientProperty("JButton.buttonType", "toolBarButton");
            b.addActionListener(a -> e.folder(Path.of(path)));
            panel.add(b);
        }
        return panel;
    }

    void choose() {
        if (recent.isEmpty()) {
            e.actions.get("folder").actionPerformed(null);
            return;
        }
        var path =
                JOptionPane.showInputDialog(
                        e,
                        "Open folder",
                        "Recent projects",
                        JOptionPane.PLAIN_MESSAGE,
                        null,
                        recent.toArray(),
                        recent.getFirst());
        if (path != null) e.folder(Path.of(path.toString()));
    }

    void finish() {
        snapshot(true);
    }

    void close() {
        timer.stop();
        writer.close();
        if (lock != null)
            try {
                lock.close();
            } catch (IOException ignored) {
            }
        lock = null;
    }
}
