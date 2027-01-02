package ch.framedev.editor;

import org.eclipse.lsp4j.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.logging.*;
import static org.junit.jupiter.api.Assertions.*;

class LanguageServerDiagnosticsTest {
    @Test void ignoresPendingEditsAndMalformedUrisButDeliversCurrentDiagnostics(@TempDir Path root) throws Exception {
        Path file=Files.writeString(root.resolve("one.txt"),"old");
        Path peerFile=Files.writeString(root.resolve("peer.txt"),"stable");
        Path log=root.resolve("launch.log");
        String java=Path.of(System.getProperty("java.home"),"bin",
                System.getProperty("os.name").startsWith("Windows")?"java.exe":"java").toString();
        var command=Map.of("test",List.of(java,"-cp",System.getProperty("surefire.test.class.path",
                System.getProperty("java.class.path")),CrashLspFixture.class.getName(),log.toString(),"diagnostics"));
        var entered=new CountDownLatch(1);
        var send=new CountDownLatch(1);
        var releaseQueue=new CountDownLatch(1);
        var peerDelivered=new CountDownLatch(1);
        var cleared=new CountDownLatch(1);
        var docReceived=new CopyOnWriteArrayList<List<String>>();
        var peerReceived=new CopyOnWriteArrayList<String>();
        var malformedWarnings=new CopyOnWriteArrayList<String>();
        var logger=Logger.getLogger("org.eclipse.lsp4j.jsonrpc.RemoteEndpoint");
        var previousLevel=logger.getLevel();
        var handler=new Handler(){
            @Override public void publish(LogRecord record){
                if(record.getThrown()!=null && (record.getMessage().contains("bad%ZZ")
                        ||record.getMessage().contains("publishDiagnostics")))
                    malformedWarnings.add(record.getMessage());
            }
            @Override public void flush(){}
            @Override public void close(){}
        };
        handler.setLevel(Level.ALL);logger.setLevel(Level.ALL);logger.addHandler(handler);
        try(var servers=new LanguageServers();var doc=servers.connect(file,root,"test",command);
                var peer=servers.connect(peerFile,root,"test",command)){
            try{
                complete(doc,"old");
                complete(peer,"stable");
                assertEquals(1,doc.documentVersion());
                assertEquals(1,peer.documentVersion());
                assertTrue(doc.diagnosticsMatch("old"));assertFalse(doc.diagnosticsMatch("new"));
                doc.listen(issues->{
                    var labels=issues.stream().map(Diagnostic::getMessage).toList();
                    docReceived.add(labels);
                    if(labels.isEmpty())cleared.countDown();
                });
                peer.listen(issues->{
                    issues.stream().map(Diagnostic::getMessage).forEach(peerReceived::add);
                    if(peerReceived.contains("barrier"))peerDelivered.countDown();
                });
                var oldRequest=doc.query("old",(service,id)->{
                    // Hold the transport queue while the editor submits a newer snapshot.
                    entered.countDown();
                    awaitGate(send);
                    var wire=service.hover(new HoverParams(id,new Position(0,0)));
                    awaitGate(releaseQueue);
                    return wire;
                });
                assertTrue(entered.await(10,TimeUnit.SECONDS),"worker did not enter controlled request");
                doc.sync("new");
                assertEquals(1,doc.documentVersion(),"new text must not be sent yet");
                assertFalse(doc.diagnosticsMatch("new"));assertFalse(doc.diagnosticsMatch("old"));
                send.countDown();
                assertTrue(peerDelivered.await(10,TimeUnit.SECONDS),"valid peer diagnostic must survive malformed input");
                assertEquals(List.of("barrier"),peerReceived);
                assertTrue(docReceived.isEmpty(),"old diagnostics must not appear while newer text awaits sync");
                assertTrue(malformedWarnings.isEmpty(),"malformed URI must be ignored without protocol exception");
                releaseQueue.countDown();
                oldRequest.get(10,TimeUnit.SECONDS);
                complete(doc,"new");
                assertEquals(2,doc.documentVersion());
                assertTrue(doc.diagnosticsMatch("new"));assertFalse(doc.diagnosticsMatch("old"));
                assertTrue(cleared.await(10,TimeUnit.SECONDS),"current diagnostics and valid clear must be delivered");
                assertEquals(List.of(List.of("current"),List.of("current-unversioned"),List.of()),docReceived);
                assertEquals(1,Files.readAllLines(log).size(),"malformed input cannot restart the healthy server");
            }finally{
                send.countDown();releaseQueue.countDown();
            }
        }finally{
            logger.removeHandler(handler);logger.setLevel(previousLevel);
            LanguageServers.awaitShutdowns();
        }
    }
    private static void complete(LanguageServers.Document doc,String text)throws Exception {
        assertNotNull(doc.query(text,(service,id)->service.completion(new CompletionParams(id,
                new Position(0,text.length())))).get(12,TimeUnit.SECONDS));
    }
    private static void awaitGate(CountDownLatch latch){
        try {
            if(!latch.await(15,TimeUnit.SECONDS))throw new IllegalStateException("Test gate timed out");
        } catch(InterruptedException ex){Thread.currentThread().interrupt();throw new IllegalStateException(ex);}
    }
}
