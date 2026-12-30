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
}
