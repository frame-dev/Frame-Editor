package ch.framedev.editor;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.eclipse.lsp4j.*;
import javax.swing.SwingUtilities;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import static org.junit.jupiter.api.Assertions.*;

class LanguageServerLifecycleTest {
    private static Map<String,List<String>> command(Path log) {
        String java=Path.of(System.getProperty("java.home"),"bin",System.getProperty("os.name").startsWith("Windows")?"java.exe":"java").toString();
        return Map.of("test",List.of(java,"-cp",System.getProperty("surefire.test.class.path",System.getProperty("java.class.path")),
                CrashLspFixture.class.getName(),log.toString(),"normal"));
    }
    private static void complete(LanguageServers.Document doc,String text) throws Exception {
        var result=doc.query(text,(s,id)->s.completion(new CompletionParams(id,new Position(0,text.length())))).get(12,TimeUnit.SECONDS);
        assertNotNull(result);
    }
    private static boolean alive(long pid) { return ProcessHandle.of(pid).map(ProcessHandle::isAlive).orElse(false); }
    private static void awaitDead(Collection<Long> children,long millis) throws Exception {
        long deadline=System.nanoTime()+TimeUnit.MILLISECONDS.toNanos(millis);
        while(children.stream().anyMatch(LanguageServerLifecycleTest::alive) && System.nanoTime()<deadline) Thread.sleep(25);
    }

    @Test void retirementWaitsForOwnedDescendant(@TempDir Path scratch) throws Exception {
        Path root=Files.createDirectory(scratch.resolve("workspace"));
        Path log=root.resolve("launch.log");
        Path file=Files.writeString(root.resolve("example.txt"),"example");
        var args=new ArrayList<>(command(log).get("test"));
        args.set(args.size()-1,"descendant");
        ProcessHandle owned=null;
        long serverPid=-1;
        try {
            try(var servers=new LanguageServers();
                    var doc=servers.connect(file,root,"test",Map.of("test",args))) {
                complete(doc,"unsaved");
                long pid=Long.parseLong(Files.readString(root.resolve("launch.log.child")).strip());
                owned=ProcessHandle.of(pid).orElseThrow();
                serverPid=Long.parseLong(Files.readAllLines(log).getFirst());
                assertTrue(owned.isAlive(),"Fixture starts an actual live descendant");
            }
            LanguageServers.awaitShutdowns();
            assertNotNull(owned);
            assertFalse(owned.isAlive(),"Retirement must not complete while an owned descendant is alive");
            assertFalse(alive(serverPid),"Retired server must be dead too");
            // Windows can report process exit before its inherited directory handles
            // finish closing. Assert actual recursive workspace deletion, with bounded
            // retry for a transient native sharing violation; never ignore a real lock.
            deleteReleasedWorkspace(root);
            assertFalse(Files.exists(root),"Retired workspace must be removable");
        } finally {
            if (owned != null && owned.isAlive()) owned.destroyForcibly();
        }
    }

    private static void deleteReleasedWorkspace(Path root) throws Exception {
        long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(5);
        while(true) {
            try {
                List<Path> paths;
                try(var walk=Files.walk(root)) { paths=walk.sorted(Comparator.reverseOrder()).toList(); }
                for(Path path:paths) Files.deleteIfExists(path);
                return;
            } catch(java.nio.file.FileSystemException sharing) {
                if(!System.getProperty("os.name").startsWith("Windows") || System.nanoTime()>=deadline)
                    throw sharing;
                Thread.sleep(50);
            }
        }
    }

    @Test void lastTabReleasesServerAndReopeningStillWorks(@TempDir Path folder) throws Exception {
        var children=new ArrayList<Long>();
        try(var servers=new LanguageServers()) {
            for(int cycle=0;cycle<4;cycle++) {
                Path root=Files.createDirectory(folder.resolve("project-"+cycle));
                Path log=root.resolve("launch.log");
                Path first=Files.writeString(root.resolve("one.txt"),"first");
                Path second=Files.writeString(root.resolve("two.txt"),"second");
                var a=servers.connect(first,root,"test",command(log));
                var b=servers.connect(second,root,"test",command(log));
                complete(a,"unsavedOne"); complete(b,"unsavedTwo");
                long pid=Long.parseLong(Files.readAllLines(log).getFirst());
                assertEquals(1,Files.readAllLines(log).size(),"Documents share one server");
                SwingUtilities.invokeAndWait(a::close);
                assertTrue(alive(pid),"Closing one of two tabs must keep its shared server");
                complete(b,"stillAlive");
                long start=System.nanoTime();
                SwingUtilities.invokeAndWait(b::close);
                assertTrue(TimeUnit.NANOSECONDS.toMillis(System.nanoTime()-start)<2000,"Last tab close blocks EDT");
                children.add(pid);
                // Reopen while previous shutdown might be in progress. Same workspace must
                // wait for old retirement, then create a fresh process.
                var again=servers.connect(first,root,"test",command(log));
                complete(again,"openedAgain");
                var launched=Files.readAllLines(log);
                if (launched.size()>1) children.add(Long.parseLong(launched.getLast()));
                SwingUtilities.invokeAndWait(again::close);
            }
            awaitDead(children,4000);
            long remaining=children.stream().filter(LanguageServerLifecycleTest::alive).count();
            System.out.println("Lifecycle soak: "+children.size()+" child starts; "+remaining+" still live after all tabs closed");
            assertEquals(0,remaining,"No child process may remain after closing its last editor tab");
            assertEquals(8,children.size(),"Each reopened workspace starts cleanly");
        }
        LanguageServers.awaitShutdowns();
        assertTrue(children.stream().noneMatch(LanguageServerLifecycleTest::alive));
    }
}
