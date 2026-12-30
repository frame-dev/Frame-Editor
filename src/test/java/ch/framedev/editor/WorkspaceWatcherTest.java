package ch.framedev.editor;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.*;
import java.util.concurrent.*;
import static org.junit.jupiter.api.Assertions.*;

class WorkspaceWatcherTest {
    @Test void reportsChangedManifestWithoutScanningBuildOutputs(@TempDir Path root) throws Exception {
        Path manifest = Files.writeString(root.resolve("pom.xml"), "<project/>");
        Path generated = Files.createDirectories(root.resolve("target"));
        var events = new LinkedBlockingQueue<Path>();
        try (var watcher = new WorkspaceWatcher(root, (file, kind) -> events.add(file))) {
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(6);
            boolean seen = false;
            while (!seen && System.nanoTime() < deadline) {
                Files.writeString(manifest, "<project>changed</project>");
                Files.writeString(generated.resolve("generated.java"), "generated");
                Path event = events.poll(300, TimeUnit.MILLISECONDS);
                if (event != null) {
                    assertFalse(event.startsWith(generated));
                    seen = event.equals(manifest);
                }
            }
            assertTrue(seen, "Manifest change should reach the project watcher");
        }
    }

    @Test void coalescesManifestBurstsAndKeepsFinalTypes(@TempDir Path root) throws Exception {
        Path manifest = Files.writeString(root.resolve("pom.xml"), "initial");
        var events = new LinkedBlockingQueue<java.util.Map.Entry<Path,org.eclipse.lsp4j.FileChangeType>>();
        try(var watcher = new WorkspaceWatcher(root, (file, kind) -> events.add(java.util.Map.entry(file,kind)))) {
            awaitReady(manifest, events);
            Thread.sleep(160);
            events.clear();
            for(int i=0;i<150;i++) {
                Files.writeString(manifest, "changed"+i);
                Thread.sleep(2);
            }
            // Some native WatchService implementations poll at a slower cadence.
            // Require a real event within the same deadline used by the other tests.
            assertTrue(awaitEvent(manifest, org.eclipse.lsp4j.FileChangeType.Changed, events),
                    "Manifest burst must produce an actual notification");
            Thread.sleep(200);
            long callbacks = 1 + events.stream().filter(event -> event.getKey().equals(manifest)).count();
            assertTrue(callbacks > 0 && callbacks < 100, "Expected a bounded coalesced burst, got "+callbacks);
            Path source = root.resolve("New.java");
            Files.writeString(source, "class New {}");
            Files.writeString(source, "class New { int x; }");
            assertTrue(awaitEvent(source, org.eclipse.lsp4j.FileChangeType.Created, events));
            Files.delete(source);
            assertTrue(awaitEvent(source, org.eclipse.lsp4j.FileChangeType.Deleted, events));
        }
    }

    @Test void watchesPopulatedDirectoryMovedIntoProject(@TempDir Path scratch) throws Exception {
        Path root = Files.createDirectory(scratch.resolve("workspace"));
        Path external = Files.createDirectories(scratch.resolve("outside/src"));
        Files.writeString(external.resolve("Added.java"), "class Added {}");
        Path manifest = Files.writeString(root.resolve("pom.xml"), "initial");
        var events = new LinkedBlockingQueue<java.util.Map.Entry<Path,org.eclipse.lsp4j.FileChangeType>>();
        try(var watcher = new WorkspaceWatcher(root, (file, kind) -> events.add(java.util.Map.entry(file, kind)))) {
            awaitReady(manifest, events);
            Path moved = root.resolve("imported");
            Files.move(external.getParent(), moved);
            Path source = moved.resolve("src/Added.java");
            assertTrue(awaitEvent(source, org.eclipse.lsp4j.FileChangeType.Created, events),
                    "A populated directory move must report its pre-existing Java files");
            Files.writeString(source, "class Added { int n; }");
            assertTrue(awaitEvent(source, org.eclipse.lsp4j.FileChangeType.Changed, events));
        }
    }

    private static void awaitReady(Path manifest,
            BlockingQueue<java.util.Map.Entry<Path,org.eclipse.lsp4j.FileChangeType>> events) throws Exception {
        long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(6);
        while(System.nanoTime() < end) {
            Files.writeString(manifest, "ready" + System.nanoTime());
            var event = events.poll(200, TimeUnit.MILLISECONDS);
            if (event != null && event.getKey().equals(manifest)) return;
        }
        fail("Watcher not ready");
    }

    private static boolean awaitEvent(Path path, org.eclipse.lsp4j.FileChangeType type,
            BlockingQueue<java.util.Map.Entry<Path,org.eclipse.lsp4j.FileChangeType>> events) throws Exception {
        long end = System.nanoTime()+TimeUnit.SECONDS.toNanos(6);
        while(System.nanoTime()<end) {
            var event = events.poll(200, TimeUnit.MILLISECONDS);
            if(event != null && event.getKey().equals(path) && event.getValue() == type) return true;
        }
        return false;
    }

}
