package ch.framedev.editor;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.*;
import java.util.concurrent.*;
import static org.junit.jupiter.api.Assertions.*;

class WorkspaceWatcherTest {
    @Test void sameRootSubscribersShareMonitorAndClosingOneKeepsOtherAlive(@TempDir Path root)throws Exception{
        int before=WorkspaceWatcher.monitorCount();
        Path file=Files.writeString(root.resolve("Shared.java"),"class Shared {}");
        var firstEvents=new LinkedBlockingQueue<Path>();
        var secondEvents=new LinkedBlockingQueue<WorkspaceChanges.Change>();
        try(var first=new WorkspaceWatcher(root,(path,kind)->firstEvents.add(path));
            var second=WorkspaceChanges.subscribe(root.resolve("."),secondEvents::add)){
            assertTrue(first.ready().get(5,TimeUnit.SECONDS));
            assertTrue(second.ready().get(5,TimeUnit.SECONDS));
            assertEquals(before+1,WorkspaceWatcher.monitorCount());
            Files.writeString(file,"class Shared { int first; }");
            assertEquals(file,firstEvents.poll(5,TimeUnit.SECONDS));
            WorkspaceChanges.Change got=secondEvents.poll(5,TimeUnit.SECONDS);
            assertNotNull(got);assertEquals(file,got.path());assertFalse(got.uncertain());
            first.close();
            firstEvents.clear();secondEvents.clear();
            Files.writeString(file,"class Shared { long second; }");
            assertNotNull(secondEvents.poll(5,TimeUnit.SECONDS),"Remaining subscriber still receives real events");
            assertNull(firstEvents.poll(250,TimeUnit.MILLISECONDS),"Closed subscriber receives no further events");
            assertEquals(before+1,WorkspaceWatcher.monitorCount());
        }
        assertEquals(before,WorkspaceWatcher.monitorCount());
    }

    @Test void closingDuringInitialScanReleasesDirectoryHandles(@TempDir Path scratch)throws Exception {
        for (int cycle=0; cycle<12; cycle++) {
            Path root=Files.createDirectory(scratch.resolve("scan-"+cycle));
            for(int n=0;n<32;n++) Files.createDirectories(root.resolve("dir-"+n).resolve("nested"));
            var watcher=new WorkspaceWatcher(root,(p,k)->{});
            watcher.close();
            watcher.awaitClosed();
            try(var entries=Files.walk(root)) {
                for(Path path:entries.sorted(java.util.Comparator.reverseOrder()).toList()) Files.delete(path);
            }
            assertFalse(Files.exists(root),"Closed monitor must release workspace directory handles");
        }
    }

    @Test void repeatedWorkspaceTransitionsReleaseEveryMonitor(@TempDir Path root)throws Exception{
        int before=WorkspaceWatcher.monitorCount();
        for(int n=0;n<5;n++){
            Path project=Files.createDirectory(root.resolve("project-"+n));
            var events=new LinkedBlockingQueue<WorkspaceChanges.Change>();
            try(var lease=WorkspaceChanges.subscribe(project,events::add)){
                assertTrue(lease.ready().get(5,TimeUnit.SECONDS));
                assertEquals(before+1,WorkspaceWatcher.monitorCount());
            }
            assertEquals(before,WorkspaceWatcher.monitorCount(),"Closed project must not retain its monitor");
        }
    }

    @Test void deletingKnownDirectoryInvalidatesWithoutPretendingCoverageFailed(@TempDir Path root)throws Exception{
        Path dir=Files.createDirectory(root.resolve("src"));
        Path source=Files.writeString(dir.resolve("Old.java"),"class Old {}");
        var events=new LinkedBlockingQueue<WorkspaceChanges.Change>();
        try(var lease=WorkspaceChanges.subscribe(root,events::add)){
            assertTrue(lease.ready().get(5,TimeUnit.SECONDS));
            Files.delete(source);Files.delete(dir);
            long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(6);
            boolean rootChange=false;
            while(System.nanoTime()<deadline&&!rootChange){
                var event=events.poll(200,TimeUnit.MILLISECONDS);
                if(event!=null){
                    assertFalse(event.uncertain(),"Normal directory deletion is not watcher overflow or failed registration");
                    if(event.path().equals(root))rootChange=true;
                }
            }
            assertTrue(rootChange,"Deleted directory invalidates surviving results");
        }
    }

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
