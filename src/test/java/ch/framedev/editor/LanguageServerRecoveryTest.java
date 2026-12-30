package ch.framedev.editor;

import org.eclipse.lsp4j.*;
import org.eclipse.lsp4j.jsonrpc.messages.Either;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;

import static org.junit.jupiter.api.Assertions.*;

class LanguageServerRecoveryTest {
    private static Map<String,List<String>> command(Path log, String mode) {
        String java=Path.of(System.getProperty("java.home"),"bin",
                System.getProperty("os.name").startsWith("Windows")?"java.exe":"java").toString();
        return Map.of("test",List.of(java,"-cp",System.getProperty("surefire.test.class.path",System.getProperty("java.class.path")),
                CrashLspFixture.class.getName(),log.toString(),mode));
    }
    private static CompletableFuture<Either<List<CompletionItem>,CompletionList>> complete(LanguageServers.Document doc,String text) {
        return doc.query(text,(service,id)->service.completion(new CompletionParams(id,new Position(0,text.length()))));
    }
    private static List<String> labels(Either<List<CompletionItem>, CompletionList> result) {
        return (result.isLeft()?result.getLeft():result.getRight().getItems()).stream().map(CompletionItem::getLabel).toList();
    }
    private static long pid(Path log,int launch) throws Exception {return Long.parseLong(Files.readAllLines(log).get(launch-1));}
    private static boolean alive(long pid) {return ProcessHandle.of(pid).map(ProcessHandle::isAlive).orElse(false);}
    private static void eventually(Callable<Boolean> check,long millis) throws Exception {
        long end=System.nanoTime()+TimeUnit.MILLISECONDS.toNanos(millis);
        while(!check.call()) {if (System.nanoTime()>end) fail("Condition timed out after "+millis+" ms"); Thread.sleep(25);}
    }
    @Test void crashRestartsAndRestoresOtherUnsavedBuffer(@TempDir Path root) throws Exception {
        Path log=root.resolve("launch.log");
        Path first=Files.writeString(root.resolve("one.txt"),"diskOne");
        Path second=Files.writeString(root.resolve("two.txt"),"diskTwo");
        try (var servers=new LanguageServers();var doc=servers.connect(first,root,"test",command(log,"crash"));
             var other=servers.connect(second,root,"test",command(log,"crash"))) {
            assertTrue(labels(complete(doc,"unsavedOne").get(10,TimeUnit.SECONDS)).contains("launch1"));
            assertTrue(labels(complete(other,"unsavedTwo").get(10,TimeUnit.SECONDS)).contains("docs:unsavedOne|unsavedTwo"));
            long started=System.nanoTime();
            var crash=complete(doc,"triggerCrash");
            try {crash.get(5,TimeUnit.SECONDS);fail("Crash request should fail");}
            catch (ExecutionException expected) {}
            long failed=TimeUnit.NANOSECONDS.toMillis(System.nanoTime()-started);
            System.out.println("Crash request failed after "+failed+" ms");
            eventually(()->Files.readAllLines(log).size()==2,5000);
            // No calls to the other document after restart: prove re-opened unsaved buffers are restored.
            List<String> recovered=labels(complete(doc,"recoveredOne").get(10,TimeUnit.SECONDS));
            assertTrue(recovered.contains("launch2"),recovered.toString());
            assertTrue(recovered.contains("docs:recoveredOne|unsavedTwo"),recovered.toString());
            System.out.println("Actual crash recovery in "+TimeUnit.NANOSECONDS.toMillis(System.nanoTime()-started)+" ms");
            assertFalse(alive(pid(log,1)));
        }
        LanguageServers.awaitShutdowns();
        assertFalse(alive(pid(log,2)));
    }

    @Test void eofWhileChildAliveRestartsAndKillsOldProcess(@TempDir Path root) throws Exception {
        Path log=root.resolve("launch.log");
        Path source=Files.writeString(root.resolve("file.txt"),"disk");
        var failures=new java.util.concurrent.CopyOnWriteArrayList<LanguageServers.Failure>();
        try (var servers=new LanguageServers();var doc=servers.connect(source,root,"test",command(log,"eof"))) {
            servers.listenFailures(failures::add);
            assertTrue(labels(complete(doc,"start").get(10,TimeUnit.SECONDS)).contains("launch1"));
            long started=System.nanoTime();
            assertThrows(ExecutionException.class,()->complete(doc,"triggerEof").get(5,TimeUnit.SECONDS));
            eventually(()->Files.readAllLines(log).size()==2,6000);
            eventually(()->!alive(pid(log,1)),5000);
            assertTrue(labels(complete(doc,"afterEof").get(10,TimeUnit.SECONDS)).contains("launch2"));
            eventually(()->failures.size()==1,2000);
            assertTrue(failures.getFirst().retrying());
            System.out.println("Live-child EOF recovered and old process killed in "+TimeUnit.NANOSECONDS.toMillis(System.nanoTime()-started)+" ms");
        }
        LanguageServers.awaitShutdowns();
        assertFalse(alive(pid(log,2)));
        javax.swing.SwingUtilities.invokeAndWait(()->{});
        assertEquals(1,failures.size(),"Intentional shutdown must not raise a crash alert");
    }

    @Test void repeatedStartupCrashesStopAfterBoundedRetries(@TempDir Path root) throws Exception {
        Path log=root.resolve("launch.log");
        Path source=Files.writeString(root.resolve("file.txt"),"disk");
        var failures=new java.util.concurrent.CopyOnWriteArrayList<LanguageServers.Failure>();
        try (var servers=new LanguageServers();var doc=servers.connect(source,root,"test",command(log,"alwaysCrash"))) {
            servers.listenFailures(failures::add);
            long started=System.nanoTime();
            assertThrows(ExecutionException.class,()->complete(doc,"first").get(5,TimeUnit.SECONDS));
            eventually(()->!doc.available(),15000);
            assertEquals(4,Files.readAllLines(log).size(),"Initial launch plus exactly three retries");
            for(int i=0;i<100;i++)doc.sync("typed"+i);
            assertThrows(ExecutionException.class,()->complete(doc,"afterExhaustion").get(1,TimeUnit.SECONDS));
            Thread.sleep(650);
            assertEquals(4,Files.readAllLines(log).size(),"Typing cannot cause an unlimited restart loop");
            eventually(()->failures.size()==2,2000);
            assertTrue(failures.getFirst().retrying());assertFalse(failures.getLast().retrying());
            for(int i=1;i<=4;i++)assertFalse(alive(pid(log,i)));
            System.out.println("Bounded retry exhaustion in "+TimeUnit.NANOSECONDS.toMillis(System.nanoTime()-started)+" ms, two notifications");
        }
    }

    @Test void obsoleteCompletionIsCancelledWithoutBlockingEventThread(@TempDir Path root) throws Exception {
        Path log=root.resolve("launch.log"), source=Files.writeString(root.resolve("file.txt"),"disk");
        try (var servers=new LanguageServers();var doc=servers.connect(source,root,"test",command(log,"normal"))) {
            assertTrue(labels(complete(doc,"start").get(10,TimeUnit.SECONDS)).contains("launch1"));
            var callbacks=new java.util.concurrent.CopyOnWriteArrayList<String>();
            var fresh=new CountDownLatch(1);
            long start=System.nanoTime();
            javax.swing.SwingUtilities.invokeAndWait(()-> {
                doc.request("slowResponse",new Position(0,12),items->callbacks.add("stale"),error->callbacks.add("stale error"));
                for(int i=0;i<1000;i++) doc.sync("typed"+i);
                doc.request("newText",new Position(0,7),items-> {
                    callbacks.add(items.getFirst().getLabel());fresh.countDown();
                },error-> {callbacks.add("error");fresh.countDown();});
            });
            long edtMillis=TimeUnit.NANOSECONDS.toMillis(System.nanoTime()-start);
            assertTrue(edtMillis<2000,"Asynchronous typing and cancellation took "+edtMillis+" ms");
            assertTrue(fresh.await(5,TimeUnit.SECONDS),"A slow response cannot delay a newer completion");
            assertEquals(List.of("launch1"),callbacks);
            assertTrue(labels(complete(doc,"newText").get(5,TimeUnit.SECONDS)).contains("docs:newText"));
            System.out.println("1000 coalesced syncs and cancellation on EDT: "+edtMillis+" ms");
        }
    }

}
