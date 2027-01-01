package ch.framedev.ui;

import ch.framedev.config.Yaml;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

import javax.swing.*;
import java.awt.GraphicsEnvironment;
import java.io.IOException;
import java.nio.channels.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import static org.junit.jupiter.api.Assertions.*;

class SessionRecoveryTest {
    @TempDir static Path home;

    @BeforeAll static void configure() throws Exception {
        String old = System.getProperty("user.home");
        try {
            System.setProperty("user.home", home.toString());
            Yaml.install();
            var prefs = Yaml.read(Yaml.HOME.resolve("settings.yml"));
            prefs.data().put("languageServers", false);
            prefs.data().put("autoUpdateLanguageServers", false);
            prefs.save(Yaml.HOME.resolve("settings.yml"));
        } finally { System.setProperty("user.home", old); }
    }

    @Test void latestPendingSnapshotWinsWithoutBlockingClose() throws Exception {
        var persisted = new CopyOnWriteArrayList<String>();
        var first = new CountDownLatch(1);
        var allow = new CountDownLatch(1);
        var closed = new CountDownLatch(1);
        var failures = new CopyOnWriteArrayList<java.io.IOException>();
        var writer = new Sessions.CoalescedWriter(state -> {
            if (state.folder().equals("first")) {
                first.countDown();
                try { if (!allow.await(10, TimeUnit.SECONDS)) throw new java.io.IOException("test timeout"); }
                catch (InterruptedException ex) { Thread.currentThread().interrupt(); throw new java.io.IOException(ex); }
            }
            persisted.add(state.folder());
        }, failures::add);
        try {
            writer.submit(state("first"));
            assertTrue(first.await(5, TimeUnit.SECONDS));
            for (int i = 0; i < 100; i++) writer.submit(state("queued-" + i));
            writer.close(closed::countDown);
            assertEquals(1, closed.getCount());
        } finally { allow.countDown(); }
        assertTrue(closed.await(5, TimeUnit.SECONDS));
        assertEquals(List.of("first", "queued-99"), persisted);
        assertTrue(failures.isEmpty());
    }

    private static Sessions.State state(String name) {
        return new Sessions.State(name, List.of(), List.of(), 0, JSplitPane.HORIZONTAL_SPLIT);
    }

    @Test void malformedCurrentRecoversPreviousAndPreservesOriginalBytes(@TempDir Path root) throws Exception {
        Path file = root.resolve("session.json");
        var store = new Sessions.RecoveryStore(file);
        assertNull(store.load(message -> {}));
        store.persist(state("first generation"));
        store.persist(state("second generation"));
        assertEquals("second generation", Sessions.readState(file).folder());
        assertEquals("first generation", Sessions.readState(root.resolve("session.previous.json")).folder());
        byte[] corrupt = { (byte) 0xc3, (byte) 0x28 };
        Files.write(file, corrupt);
        var reopened = new Sessions.RecoveryStore(file);
        assertEquals("first generation", reopened.load(message -> {}).folder());
        try (var paths = Files.list(root)) {
            Path copy = paths.filter(p -> p.getFileName().toString().startsWith("session-corrupt-")).findFirst().orElseThrow();
            assertArrayEquals(corrupt, Files.readAllBytes(copy));
        }
        reopened.persist(state("recovered"));
        assertEquals("recovered", Sessions.readState(file).folder());
        assertEquals("first generation", Sessions.readState(root.resolve("session.previous.json")).folder());
    }

    @Test void sessionExternalChangeKeepsExternalAndEmergencySnapshots(@TempDir Path root) throws Exception {
        Path file = root.resolve("session.json");
        var store = new Sessions.RecoveryStore(file);
        store.persist(state("one"));
        Files.writeString(file, "changed externally");
        assertThrows(java.io.IOException.class, () -> store.persist(state("latest draft")));
        assertEquals("changed externally", Files.readString(file));
        try (var paths = Files.list(root)) {
            var emergency = paths.filter(p -> p.getFileName().toString().startsWith("session-emergency-")).findFirst().orElseThrow();
            assertEquals("latest draft", Sessions.readState(emergency).folder());
        }
    }

    @SuppressWarnings("try") // This Windows-only sharing lock deliberately stays open across the assertion.
    @Test void transientWindowsReaderDoesNotDivertNormalRecovery(@TempDir Path root) throws Exception {
        Assumptions.assumeTrue(java.io.File.separatorChar == '\\');
        Path file=root.resolve("session.json");
        var store=new Sessions.RecoveryStore(file);
        var original=dirtyState("previous draft");
        var latest=dirtyState("latest draft after short sharing lock");
        store.persist(original);
        var entered=new CountDownLatch(1);
        CompletableFuture<Void> write;
        try(var lock=FileChannel.open(file,StandardOpenOption.READ,com.sun.nio.file.ExtendedOpenOption.NOSHARE_DELETE)){
            write=CompletableFuture.runAsync(()->{
                entered.countDown();
                try{store.persist(latest);}catch(IOException failure){throw new CompletionException(failure);}
            });
            assertTrue(entered.await(5,TimeUnit.SECONDS));
            Thread.sleep(160); // Simulate the parent's short checkpoint reader holding a Windows sharing handle.
            assertEquals(original,Sessions.readState(file));
        }
        write.get(5,TimeUnit.SECONDS);
        assertEquals(latest,Sessions.readState(file));
        assertEquals(original,Sessions.readState(root.resolve("session.previous.json")));
        try(var paths=Files.list(root)){
            assertFalse(paths.anyMatch(p->p.getFileName().toString().startsWith("session-emergency-")));
        }
    }

    @SuppressWarnings("try") // Hold a Windows deny-delete sharing lock through the simulated conflicting save.
    @Test void sharingRetryNeverOverwritesConcurrentExternalChange(@TempDir Path root) throws Exception {
        Assumptions.assumeTrue(java.io.File.separatorChar == '\\');
        Path file=root.resolve("session.json");
        var store=new Sessions.RecoveryStore(file);store.persist(dirtyState("old draft"));
        var latest=dirtyState("latest draft");var entered=new CountDownLatch(1);
        CompletableFuture<Void> write;
        try(var lock=FileChannel.open(file,StandardOpenOption.READ,com.sun.nio.file.ExtendedOpenOption.NOSHARE_DELETE)){
            write=CompletableFuture.runAsync(()->{
                entered.countDown();try{store.persist(latest);}catch(IOException e){throw new CompletionException(e);}
            });
            assertTrue(entered.await(5,TimeUnit.SECONDS));Thread.sleep(80);
            Files.writeString(file,"external writer wins");
        }
        assertThrows(ExecutionException.class,()->write.get(5,TimeUnit.SECONDS));
        assertEquals("external writer wins",Files.readString(file));
        try(var paths=Files.list(root)){
            Path emergency=paths.filter(path->path.getFileName().toString().startsWith("session-emergency-")).findFirst().orElseThrow();
            assertEquals(latest,Sessions.readState(emergency));
        }
    }

    @Test void previousGenerationFailurePreservesLatestDirtyBuffers(@TempDir Path root) throws Exception {
        Path file = root.resolve("session.json");
        var store = new Sessions.RecoveryStore(file);
        var original = state("original");
        store.persist(original);
        Path obstruction = Files.createDirectory(root.resolve("session.previous.json"));
        var first = dirtyState("first draft");
        IOException firstFailure = assertThrows(IOException.class, () -> store.persist(first));
        assertTrue(firstFailure.getMessage().contains("latest drafts preserved"));
        Path emergency;
        try (var paths = Files.list(root)) {
            emergency = paths.filter(p -> p.getFileName().toString().startsWith("session-emergency-")).findFirst().orElseThrow();
        }
        assertEquals(first, Sessions.readState(emergency));
        var latest = dirtyState("latest draft");
        assertThrows(IOException.class, () -> store.persist(latest));
        assertEquals(latest, Sessions.readState(emergency));
        assertEquals(original, Sessions.readState(file));
        assertTrue(Files.isDirectory(obstruction));
        try (var paths = Files.list(root)) {
            assertEquals(1, paths.filter(p -> p.getFileName().toString().startsWith("session-emergency-")).count());
        }

        // If another program edits the emergency data, preserve those bytes too.
        Files.writeString(emergency, "externally edited recovery");
        var finalDraft = dirtyState("draft after emergency edit");
        assertThrows(IOException.class, () -> store.persist(finalDraft));
        assertEquals("externally edited recovery", Files.readString(emergency));
        try (var paths = Files.list(root)) {
            Path replacement = paths.filter(p -> p.getFileName().toString().startsWith("session-emergency-")
                    && !p.equals(emergency)).findFirst().orElseThrow();
            assertEquals(finalDraft, Sessions.readState(replacement));
        }
        assertEquals(original, Sessions.readState(file));
    }

    private static Sessions.State dirtyState(String text) {
        var tab = new Sessions.Tab(null, 0, null, text, 0, false, null, null);
        return new Sessions.State(null, List.of(), List.of(tab), 0, JSplitPane.HORIZONTAL_SPLIT);
    }


    private static <T> T edt(Callable<T> action) throws Exception {
        var task = new FutureTask<>(action);
        SwingUtilities.invokeAndWait(task);
        return task.get(30, TimeUnit.SECONDS);
    }

    @Test void sameTimestampExternalEditRestoresDraftAsDetachedBuffer(@TempDir Path project) throws Exception {
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless());
        Path source = Files.writeString(project.resolve("notes.txt"), "source");
        var stamp = Files.getLastModifiedTime(source);
        var captured = edt(() -> {
            var editor = new Editor(new String[0]);
            try {
                editor.open(source);
                editor.current().area.setText("my draft");
                return editor.sessions.capture(false);
            } finally { editor.dispose(); }
        });
        assertNotNull(captured.tabs().getFirst().fingerprint());
        Files.writeString(source, "change");
        Files.setLastModifiedTime(source, stamp);
        edt(() -> {
            var editor = new Editor(new String[0]);
            try {
                editor.sessions.restore(captured, true);
                var recovered = editor.current();
                assertNull(recovered.path);
                assertTrue(recovered.dirty);
                assertEquals("my draft", recovered.area.getText());
                assertEquals(source.toRealPath().toString(), recovered.recoveryOrigin);
                var next = editor.sessions.capture(false).tabs().getFirst();
                assertEquals(source.toRealPath().toString(), next.recoveryOrigin());
                assertEquals("change", Files.readString(source));
            } finally { editor.dispose(); }
            return null;
        });
    }

    @Test void independentWindowDraftSurvivesAndRestoresIntoNextEditor() throws Exception {
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless());
        var primary = edt(() -> {
            var editor = new Editor(new String[0]);
            editor.startSession(false);
            editor.open(null);
            editor.current().area.setText("primary window draft");
            return editor;
        });
        var secondary = edt(() -> {
            var editor = new Editor(new String[0]);
            editor.startSession(false);
            editor.open(null);
            editor.current().area.setText("secondary window draft");
            return editor;
        });
        // Direct dispose is NOT a user-confirmed discard; final drafts should be flushed.
        edt(() -> { secondary.dispose(); primary.dispose(); return null; });
        Path second;
        try (var paths = Files.list(Yaml.HOME)) {
            // Snapshot may still be writing: its separate lock exists already.
            Path lock = paths.filter(p -> p.getFileName().toString().matches("session-window-[0-9a-fA-F-]{36}\\.lock")).findFirst().orElseThrow();
            second = lock.resolveSibling(lock.getFileName().toString().replace(".lock", ".json"));
            awaitUnlocked(lock);
        }
        awaitUnlocked(Yaml.HOME.resolve("session.lock"));
        assertEquals("secondary window draft", Sessions.readState(second).tabs().getFirst().draft());
        assertEquals("primary window draft", Sessions.readState(Yaml.HOME.resolve("session.json")).tabs().getFirst().draft());
        edt(() -> {
            var editor = new Editor(new String[0]);
            try {
                editor.startSession(true);
                var texts = editor.documents.values().stream().map(d -> d.area.getText()).toList();
                assertTrue(texts.contains("primary window draft"));
                assertTrue(texts.contains("secondary window draft"));
                assertTrue(editor.documents.values().stream().allMatch(d -> d.path == null && d.dirty));
            } finally { editor.dispose(); }
            return null;
        });
        awaitUnlocked(Yaml.HOME.resolve("session.lock"));
        assertTrue(Files.exists(second.resolveSibling(second.getFileName() + ".recovered")));
        assertFalse(Files.exists(second));
    }

    /** Spawn a real editor JVM, wait for its automatic idle checkpoint, then force-kill only that fixture. */
    @Test void durableIdleSnapshotSurvivesForcedJvmTermination(@TempDir Path fixture) throws Exception {
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless());
        Path childHome = Files.createDirectories(fixture.resolve("home"));
        Path source = Files.writeString(fixture.resolve("source.txt"), "original source");
        Path log = fixture.resolve("fixture.log");
        Path javaBin = Path.of(System.getProperty("java.home"), "bin",
                java.io.File.separatorChar == '\\' ? "java.exe" : "java");
        String cp = System.getProperty("surefire.test.class.path", System.getProperty("java.class.path"));
        Process process = new ProcessBuilder(javaBin.toString(), "-Duser.home=" + childHome, "-cp", cp,
                CrashFixture.class.getName(), source.toString())
                .redirectErrorStream(true).redirectOutput(log.toFile()).start();
        Sessions.State durable = null;
        Path recovery = childHome.resolve(".framedev/editor/session.json");
        try {
            long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(25);
            while (System.nanoTime() < end && process.isAlive()) {
                if (Files.isRegularFile(recovery)) {
                    try {
                        var state = Sessions.readState(recovery);
                        if (state.tabs().stream().anyMatch(t -> "unsaved before forced termination".equals(t.draft()))) {
                            durable = state;
                            break;
                        }
                    } catch (java.io.IOException | RuntimeException inFlight) {}
                }
                Thread.sleep(30);
            }
            assertNotNull(durable, "Automatic checkpoint not found: " + (Files.exists(log) ? Files.readString(log) : ""));
        } finally {
            process.destroyForcibly();
            assertTrue(process.waitFor(10, TimeUnit.SECONDS), "Crash fixture did not terminate");
        }
        var saved = Sessions.readState(recovery);
        assertEquals(durable, saved);
        assertEquals("original source", Files.readString(source));
        edt(() -> {
            var editor = new Editor(new String[0]);
            try {
                editor.sessions.restore(saved, true);
                assertEquals(source.toRealPath(), editor.current().path);
                assertTrue(editor.current().dirty);
                assertEquals("unsaved before forced termination", editor.current().area.getText());
                assertEquals("original source", Files.readString(source));
            } finally { editor.dispose(); }
            return null;
        });
    }

    public static class CrashFixture {
        public static void main(String[] args) throws Exception {
            Yaml.install();
            var prefs = Yaml.read(Yaml.HOME.resolve("settings.yml"));
            prefs.data().put("languageServers", false);
            prefs.data().put("autoUpdateLanguageServers", false);
            prefs.save(Yaml.HOME.resolve("settings.yml"));
            SwingUtilities.invokeAndWait(() -> {
                try {
                    var editor = new Editor(new String[0]);
                    editor.startSession(false);
                    editor.open(Path.of(args[0]));
                    editor.current().area.setText("unsaved before forced termination");
                } catch (Exception ex) { throw new RuntimeException(ex); }
            });
            // The parent deliberately kills this dedicated fixture after the checkpoint appears.
            new CountDownLatch(1).await();
        }
    }

    private static void awaitUnlocked(Path lockPath) throws Exception {
        long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(15);
        while (System.nanoTime() < end) {
            try (var channel = FileChannel.open(lockPath, StandardOpenOption.CREATE, StandardOpenOption.WRITE)) {
                try (var lock = channel.tryLock()) { if (lock != null) return; }
                catch (OverlappingFileLockException stillWriting) {}
            }
            Thread.sleep(20);
        }
        fail("Session writer did not release " + lockPath.getFileName());
    }
}
