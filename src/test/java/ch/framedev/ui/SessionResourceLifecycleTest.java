package ch.framedev.ui;

import ch.framedev.config.Yaml;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

import javax.swing.*;
import java.awt.GraphicsEnvironment;
import java.io.IOException;
import java.nio.channels.*;
import java.nio.file.*;
import java.util.concurrent.*;
import static org.junit.jupiter.api.Assertions.*;

class SessionResourceLifecycleTest {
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

    private static <T> T edt(Callable<T> action) throws Exception {
        var task = new FutureTask<>(action);
        SwingUtilities.invokeAndWait(task);
        return task.get(30, TimeUnit.SECONDS);
    }

    @Test void closedSessionReleasesSnapshotAfterQueuingFinalRecovery(@TempDir Path fixture) throws Exception {
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless());
        Path source=Files.writeString(fixture.resolve("retained.txt"),"original");
        String draft="retain this recovery even after window disposal";
        Path lock=Yaml.HOME.resolve("session.lock");
        awaitUnlocked(lock);
        edt(()->{
            var editor=new Editor(new String[0]);
            try {
                editor.startSession(false);
                editor.open(source);
                editor.current().area.setText(draft);
                editor.sessions.snapshot(false);
                var last=Sessions.class.getDeclaredField("last");
                last.setAccessible(true);
                assertNotNull(last.get(editor.sessions));
                editor.dispose();
                assertNull(last.get(editor.sessions),"Closed session must not retain its last draft snapshot");
            } finally { if(editor.isDisplayable()) editor.dispose(); }
            return null;
        });
        awaitUnlocked(lock);
        assertTrue(Sessions.readState(Yaml.HOME.resolve("session.json")).tabs().stream()
                .anyMatch(t->draft.equals(t.draft())));
        assertEquals("original",Files.readString(source));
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
