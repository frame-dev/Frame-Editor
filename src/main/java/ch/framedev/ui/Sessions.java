package ch.framedev.ui;

import ch.framedev.config.Yaml;
import ch.framedev.editor.DocumentTab;
import ch.framedev.editor.TextFileIO;
import com.google.gson.Gson;
import com.google.gson.JsonParseException;

import java.awt.*;
import java.io.*;
import java.nio.channels.*;
import java.nio.file.*;
import java.util.*;
import java.util.List;
import java.util.function.Consumer;
import javax.swing.*;

final class Sessions {
    record Tab(String file, int caret, String syntax, String draft, long stamp, boolean second,
               String fingerprint, String recoveryOrigin, boolean pinned) {
        Tab(String file,int caret,String syntax,String draft,long stamp,boolean second,String fingerprint,String recoveryOrigin){
            this(file,caret,syntax,draft,stamp,second,fingerprint,recoveryOrigin,false);
        }
    }
    record State(String folder, List<String> recent, List<Tab> tabs, int selected, int orientation,
                 double dividerRatio, int primarySelected, int secondarySelected) {
        State(String folder,List<String> recent,List<Tab> tabs,int selected,int orientation){
            this(folder,recent,tabs,selected,orientation,.5,-1,-1);
        }
    }
    private record Draft(int revision, String text) {}

    private final Editor e;
    private final List<String> recent = new ArrayList<>();
    private final Map<DocumentTab, Draft> drafts = new IdentityHashMap<>();
    private static final Gson JSON = new Gson();
    private final javax.swing.Timer timer = new javax.swing.Timer(5000, event -> snapshot(false));
    private final javax.swing.Timer idle = new javax.swing.Timer(900, event -> snapshot(false));
    private final List<Claim> restoredOrphans = new ArrayList<>();
    private Claim claim;
    private RecoveryStore store;
    private CoalescedWriter writer;
    private State last;
    private boolean started, finished, closed, secondary;
    private int recoveredOrphanDrafts;

    Sessions(Editor e) {
        this.e = e;
        idle.setRepeats(false);
    }

    /** Edits schedule a short idle snapshot; the periodic timer also covers continuous typing. */
    void changed() {
        if (started && !closed && !finished) idle.restart();
    }

    void start(boolean restore) {
        if (started || closed) return;
        try {
            Path primary = Yaml.HOME.resolve("session.json");
            claim = Claim.acquire(primary);
            if (claim == null) {
                secondary = true;
                claim = Claim.acquire(Yaml.HOME.resolve("session-window-" + UUID.randomUUID() + ".json"));
            }
            if (claim == null) throw new IOException("Could not acquire a session recovery file");
            store = new RecoveryStore(claim.file());
            State state = store.load(e.status::setText);
            if (state != null) {
                recent.addAll(state.recent);
                boolean reopen = restore && e.config.settings.flag("restoreSession");
                Path folder = validPath(state.folder);
                if (reopen && folder != null && Files.isDirectory(folder)) e.folder(folder);
                if (!restore && e.selectedProjectDirectory() != null) remember(e.selectedProjectDirectory());
                restore(state, reopen);
            }
            if (!secondary) restoreOtherWindows();
            if (e.documents.isEmpty()) e.startScreen();
            writer = new CoalescedWriter(next -> {
                store.persist(next);
                // If recovery is disabled (or the drafts were discarded before a write), retain originals.
                if (next.tabs().stream().filter(t -> t.draft() != null).count() >= recoveredOrphanDrafts) consumeOrphans();
            }, failure -> SwingUtilities.invokeLater(() -> {
                if (!closed) {
                    last = null;
                    e.status.setText("Recovery failed: " + failure.getMessage());
                } else System.err.println("Frame Editor recovery: " + failure.getMessage());
            }));
            started = true;
            timer.start();
            snapshot(false);
            if (secondary) e.status.setText("Independent recovery enabled for this window");
        } catch (Exception ex) {
            close();
            e.error(ex);
        }
    }

    private void restoreOtherWindows() throws IOException {
        try (var paths = Files.list(Yaml.HOME)) {
            for (Path path : paths.filter(p -> p.getFileName().toString()
                    .matches("session-(window|emergency)-[0-9a-fA-F-]{36}\\.json")).sorted().toList()) {
                Claim orphan = Claim.acquire(path);
                if (orphan == null) continue; // An open window still owns it.
                try {
                    var other = new RecoveryStore(path);
                    State session = other.load(e.status::setText);
                    if (session == null) {
                        orphan.close();
                        continue;
                    }
                    restore(session, false);
                    recoveredOrphanDrafts += (int) session.tabs.stream().filter(t -> t.draft != null).count();
                    // Never delete the original before the merged primary snapshot succeeds.
                    restoredOrphans.add(orphan);
                } catch (IOException | RuntimeException ex) {
                    orphan.close();
                    e.status.setText("Separate recovery preserved: " + path.getFileName());
                }
            }
        }
    }

    private void consumeOrphans() {
        for (var orphan : restoredOrphans) {
            try {
                // Archive exact original bytes in the local configuration folder;
                // they no longer participate in automatic recovery.
                if (Files.exists(orphan.file())) Files.move(orphan.file(), orphan.file().resolveSibling(orphan.file().getFileName() + ".recovered"));
                Path prior = previous(orphan.file());
                if (Files.exists(prior)) Files.move(prior, prior.resolveSibling(prior.getFileName() + ".recovered"));
            } catch (IOException ignored) {
                // Better to offer a duplicate recovered draft than lose recovery.
            } finally { orphan.close(); }
        }
        restoredOrphans.clear();
    }

    static State readState(Path file) throws IOException {
        State state = JSON.fromJson(Files.readString(file), State.class);
        if (state == null || state.recent == null || state.tabs == null)
            throw new JsonParseException("Incomplete session data");
        if (state.tabs.stream().anyMatch(Objects::isNull))
            throw new JsonParseException("Invalid session tab");
        var recent = state.recent.stream().filter(Objects::nonNull)
                .filter(path -> validPath(path) != null).distinct().limit(12).toList();
        int orientation = state.orientation == JSplitPane.VERTICAL_SPLIT
                ? JSplitPane.VERTICAL_SPLIT : JSplitPane.HORIZONTAL_SPLIT;
        return new State(state.folder, recent, List.copyOf(state.tabs), state.selected, orientation,
                state.dividerRatio, state.primarySelected, state.secondarySelected);
    }

    private static Path validPath(String path) {
        if (path == null || path.isBlank()) return null;
        try { return Path.of(path); }
        catch (InvalidPathException invalid) { return null; }
    }

    void restore(State s, boolean reopen) throws IOException {
        DocumentTab selected = null, primarySelected = null, secondarySelected = null;
        for (int i = 0; i < s.tabs.size(); i++) {
            Tab t = s.tabs.get(i);
            if (!reopen && t.draft == null) continue;
            Path path = validPath(t.file);
            if (t.file != null && path == null && t.draft == null) continue;
            if (path != null && (!Files.isRegularFile(path) || !Files.isReadable(path))) {
                if (t.draft == null) continue;
                path = null;
            }
            if (path != null && t.draft != null) {
                try {
                    // A legacy draft lacks the original fingerprint; recover it separately.
                    if (!reopen || t.fingerprint == null || !t.fingerprint.equals(TextFileIO.sha256(path)))
                        path = null;
                } catch (IOException inaccessible) { path = null; }
            }
            if (t.second && reopen && !e.documents.isEmpty()) e.views.split(s.orientation, false);
            else e.views.active = e.tabs;
            int count = e.documents.size();
            e.open(path);
            if (e.documents.size() == count) {
                if (t.draft == null) continue;
                e.open(null);
                path = null;
            }
            var d = e.current();
            if (d == null) continue;
            // If disk bytes changed while the editor opened the file, keep that source tab intact.
            if (t.draft != null && path != null && !Objects.equals(t.fingerprint, d.savedFingerprint())) {
                e.open(null);
                d = e.current();
                path = null;
            }
            d.override = t.syntax;
            if (t.syntax != null) e.configure(d);
            if (t.draft != null) {
                d.area.setText(t.draft);
                d.dirty = true;
                if (path == null) {
                    d.recoveryOrigin = t.file != null ? t.file : t.recoveryOrigin;
                    var group = e.views.group(d);
                    int index = group.indexOfComponent(d.pane);
                    group.setTitleAt(index, e.views.tabTitle(d));
                    if (d.recoveryOrigin != null) group.setToolTipTextAt(index, "Recovered from " + d.recoveryOrigin);
                }
            }
            d.area.setCaretPosition(Math.clamp(t.caret, 0, d.area.getDocument().getLength()));
            if (reopen && t.pinned) e.views.setPinned(d,true);
            if (i == s.selected) selected = d;
            if(reopen && i==s.primarySelected && e.views.group(d)==e.tabs)primarySelected=d;
            if(reopen && i==s.secondarySelected && e.views.group(d)==e.views.other)secondarySelected=d;
        }
        if(reopen){
            if(primarySelected!=null)e.tabs.setSelectedComponent(primarySelected.pane);
            if(secondarySelected!=null)e.views.other.setSelectedComponent(secondarySelected.pane);
            e.views.restoreDivider(s.dividerRatio);
        }
        if (selected != null) e.select(selected);
    }

    State capture(boolean clean) {
        drafts.keySet().removeIf(d -> !d.dirty || !e.documents.containsKey(d.pane));
        var tabs = new ArrayList<Tab>();
        int current = 0, primarySelected=-1, secondarySelected=-1;
        boolean recovery = !clean && e.config.settings.flag("autosave");
        for (var group : List.of(e.tabs, e.views.other))
            for (int i = 0; i < group.getTabCount(); i++) {
                var d = e.documents.get(group.getComponentAt(i));
                if (d == null || d.readOnly() || (clean && d.path == null && d.dirty)) continue;
                if (d == e.current()) current = tabs.size();
                if(group.getSelectedComponent()==d.pane){if(group==e.tabs)primarySelected=tabs.size();else secondarySelected=tabs.size();}
                String text = null;
                if (recovery && d.dirty) {
                    Draft cached = drafts.get(d);
                    if (cached == null || cached.revision != d.revision) {
                        cached = new Draft(d.revision, d.area.getText());
                        drafts.put(d, cached);
                    }
                    text = cached.text;
                } else drafts.remove(d);
                tabs.add(new Tab(d.path == null ? null : d.path.toString(), d.area.getCaretPosition(),
                        d.override, text, d.stamp, group != e.tabs,
                        text != null ? d.savedFingerprint() : null, d.recoveryOrigin,e.views.pinned(d)));
            }
        Path folder = e.selectedProjectDirectory();
        return new State(folder == null ? null : folder.toString(), List.copyOf(recent),
                List.copyOf(tabs), current, e.views.split.getOrientation(), e.views.splitRatio(), primarySelected, secondarySelected);
    }

    void snapshot(boolean clean) {
        if (!started || closed || writer == null) return;
        var state = capture(clean);
        if (state.equals(last)) return;
        last = state;
        writer.submit(state);
    }

    static void write(Path file, String text) throws IOException {
        TextFileIO.write(file, text, TextFileIO.version(file));
    }

    private static Path previous(Path file) {
        return file.resolveSibling(file.getFileName().toString().replaceFirst("\\.json$", ".previous.json"));
    }

    /** Own a recovery file until every queued write exits. */
    private record Claim(Path file, FileChannel channel, FileLock lock) {
        static Claim acquire(Path file) throws IOException {
            Path lockPath = file.resolveSibling(file.getFileName().toString().replaceFirst("\\.json$", ".lock"));
            FileChannel channel = FileChannel.open(lockPath, StandardOpenOption.CREATE, StandardOpenOption.WRITE);
            try {
                FileLock lock;
                try { lock = channel.tryLock(); }
                catch (OverlappingFileLockException occupied) { lock = null; }
                if (lock != null) return new Claim(file, channel, lock);
                channel.close();
                return null;
            } catch (IOException | RuntimeException failure) {
                channel.close();
                throw failure;
            }
        }
        void close() {
            try { channel.close(); } catch (IOException ignored) {}
        }
    }

    /** Current and previous valid generation; serialized off the EDT. */
    static final class RecoveryStore {
        final Path file;
        private TextFileIO.Version expected;
        private boolean primaryValid;
        private Path emergency;
        private TextFileIO.Version emergencyVersion;

        RecoveryStore(Path file) throws IOException {
            this.file = file;
            expected = TextFileIO.version(file);
        }

        State load(Consumer<String> notice) throws IOException {
            if (expected.exists()) {
                try {
                    State state = readState(file);
                    if (!expected.equals(TextFileIO.version(file)))
                        throw new IOException("Session changed while reading " + file.getFileName());
                    primaryValid = true;
                    return state;
                } catch (JsonParseException | java.nio.charset.CharacterCodingException malformed) {
                    // Keep an exact copy before replacing a malformed current generation.
                    Path backup = Files.createTempFile(file.getParent(), "session-corrupt-", ".json");
                    Files.copy(file, backup, StandardCopyOption.REPLACE_EXISTING);
                    notice.accept("Invalid session preserved in " + backup.getFileName());
                }
            }
            Path fallback = previous(file);
            if (!Files.isRegularFile(fallback)) return null;
            try {
                State state = readState(fallback);
                notice.accept("Recovered the previous valid session");
                return state;
            } catch (JsonParseException | java.nio.charset.CharacterCodingException malformed) {
                Path backup = Files.createTempFile(file.getParent(), "session-corrupt-", ".json");
                Files.copy(fallback, backup, StandardCopyOption.REPLACE_EXISTING);
                notice.accept("Invalid previous session preserved in " + backup.getFileName());
                return null;
            }
        }

        void persist(State state) throws IOException {
            String text = JSON.toJson(state);
            try {
                persistPrimaryWithRetry(text);
            } catch (IOException failure) {
                // A failure at ANY stage (including rotating the previous generation)
                // must not lose the newest dirty buffers, especially on final window close.
                try {
                    preserveEmergency(text);
                } catch (IOException preservationFailure) {
                    var reported = new IOException("Recovery failed; could not preserve latest drafts in an emergency snapshot", failure);
                    reported.addSuppressed(preservationFailure);
                    throw reported;
                }
                throw new IOException("Recovery failed; latest drafts preserved in " + emergency.getFileName(), failure);
            }
        }

        private void persistPrimaryWithRetry(String text) throws IOException {
            // Windows readers (AV, file indexers, recovery inspectors) can briefly deny
            // atomic replacement. Retry only filesystem sharing/access failures on the
            // writer thread, and repeat the exact optimistic version check every attempt.
            // A genuinely changed file or a lasting error still uses emergency recovery.
            int[] pauses = {25, 50, 100, 200, 400};
            for (int attempt=0;;attempt++) {
                try { persistPrimary(text); return; }
                catch (FileSystemException access) {
                    if (File.separatorChar != '\\' || attempt >= pauses.length) throw access;
                    try { Thread.sleep(pauses[attempt]); }
                    catch (InterruptedException interrupted) {
                        Thread.currentThread().interrupt();
                        throw new IOException("Interrupted waiting for recovery file access", access);
                    }
                }
            }
        }

        private void persistPrimary(String text) throws IOException {
            if (emergency != null || !expected.equals(TextFileIO.version(file)))
                throw new IOException("Recovery file changed externally or emergency recovery is already active");
            if (primaryValid && expected.exists()) {
                String old = Files.readString(file);
                if (!expected.equals(TextFileIO.version(file)))
                    throw new IOException("Recovery file changed while preparing its previous generation");
                write(previous(file), old);
            }
            TextFileIO.write(file, text, expected);
            expected = TextFileIO.version(file);
            primaryValid = true;
        }

        private void preserveEmergency(String text) throws IOException {
            // Keep one emergency generation under normal retry conditions, but don't
            // overwrite an externally edited/replaced emergency file.
            boolean reuse = false;
            if (emergency != null && emergencyVersion != null) {
                try { reuse = emergencyVersion.equals(TextFileIO.version(emergency)); }
                catch (IOException inaccessible) { /* preserve it and choose another name */ }
            }
            if (!reuse) {
                emergency = file.resolveSibling("session-emergency-" + UUID.randomUUID() + ".json");
                emergencyVersion = TextFileIO.version(emergency);
                if (emergencyVersion.exists()) {
                    emergencyVersion = null; // Never adopt an unexpectedly existing recovery file.
                    throw new IOException("Emergency recovery path already exists");
                }
            }
            TextFileIO.write(emergency, text, emergencyVersion);
            emergencyVersion = TextFileIO.version(emergency);
        }
    }

    /**
     * At most one in-flight and one pending state. A non-daemon writer finishes the
     * accepted final state even when the last Swing window closes normally.
     */
    static final class CoalescedWriter {
        interface Sink { void accept(State state) throws IOException; }
        private final Sink sink;
        private final Consumer<IOException> failures;
        private State pending;
        private boolean running, closing;
        private Runnable after;

        CoalescedWriter(Sink sink, Consumer<IOException> failures) {
            this.sink = sink;
            this.failures = failures;
        }

        synchronized void submit(State state) {
            if (closing) return;
            pending = state;
            if (!running) {
                running = true;
                Thread.ofPlatform().name("frame-session-writer").daemon(false).start(this::drain);
            }
        }

        void close(Runnable released) {
            synchronized (this) {
                if (closing) return;
                closing = true;
                if (running) { after = released; return; }
            }
            released.run();
        }

        private void drain() {
            for (;;) {
                State next;
                Runnable released;
                synchronized (this) {
                    next = pending;
                    pending = null;
                    if (next == null) {
                        running = false;
                        released = after;
                        after = null;
                    } else released = null;
                }
                if (next == null) {
                    if (released != null) released.run();
                    return;
                }
                try { sink.accept(next); }
                catch (IOException failure) { failures.accept(failure); }
                catch (RuntimeException failure) { failures.accept(new IOException("Could not serialize session", failure)); }
            }
        }
    }

    void remember(Path dir) {
        recent.remove(dir.toString());
        recent.addFirst(dir.toString());
        if (recent.size() > 12) recent.removeLast();
        changed();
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
        var path = JOptionPane.showInputDialog(e, "Open folder", "Recent projects",
                JOptionPane.PLAIN_MESSAGE, null, recent.toArray(), recent.getFirst());
        if (path != null) e.folder(Path.of(path.toString()));
    }

    void finish() {
        snapshot(true);
        finished = true;
    }

    void close() {
        if (closed) return;
        timer.stop();
        idle.stop();
        // Direct disposal (e.g. an abnormal close request) is not a confirmed discard.
        if (!finished) snapshot(false);
        closed = true;
        drafts.clear();
        last = null; // The writer owns any queued final snapshot; the closed session need not retain drafts.
        Runnable release = () -> {
            for (var orphan : restoredOrphans) orphan.close();
            restoredOrphans.clear();
            if (claim != null) {
                if (secondary && finished) {
                    try {
                        if (Files.isRegularFile(claim.file()) && readState(claim.file()).tabs().stream().noneMatch(t -> t.draft != null)) {
                            Files.deleteIfExists(claim.file());
                            Files.deleteIfExists(previous(claim.file()));
                        }
                    } catch (IOException | RuntimeException ignored) {}
                }
                claim.close();
            }
        };
        if (writer != null) writer.close(release);
        else release.run();
    }
}
