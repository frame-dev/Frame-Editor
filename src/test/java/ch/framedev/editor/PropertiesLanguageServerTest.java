package ch.framedev.editor;

import ch.framedev.config.*;
import ch.framedev.syntax.Formats;
import org.eclipse.lsp4j.*;
import org.eclipse.lsp4j.launch.LSPLauncher;
import org.eclipse.lsp4j.services.LanguageClient;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import static org.junit.jupiter.api.Assertions.*;

class PropertiesLanguageServerTest {
    @Test void javaPropertiesSemantics() {
        String text="  # comment\\\n"
                +"! ignored\n"
                +"alpha=one\n"
                +"\\u0061lpha:two\n"
                +"key\\ with\\ space whitespace separator\n"
                +"escaped\\:colon=value\n"
                +"continued\\\n   .key = first\\\n   second\n"
                +"even=backslash\\\\\n"
                +"keyOnly\n"
                +"invalid=\\u00ZZ\n"
                +"literal=\\z\n";
        var s=PropertiesLanguageServer.analyze(7,text);
        assertEquals(List.of("alpha","alpha","key with space","escaped:colon","continued.key","even","keyOnly","literal"),
                s.entries().stream().map(PropertiesLanguageServer.Entry::key).toList());
        assertEquals(List.of(DiagnosticSeverity.Warning,DiagnosticSeverity.Error),
                s.diagnostics().stream().map(Diagnostic::getSeverity).toList());
        assertEquals(3,s.diagnostics().getFirst().getRange().getStart().getLine());
        assertEquals(11,s.diagnostics().getLast().getRange().getStart().getLine());
        assertEquals(5,s.entries().get(3).selection().getStart().getLine());
        assertEquals(9,s.entries().get(4).range().getEnd().getLine()+1);
        assertEquals(Formats.style("properties"),org.fife.ui.rsyntaxtextarea.SyntaxConstants.SYNTAX_STYLE_PROPERTIES_FILE);
        assertEquals("properties",LanguagePacks.id("PROPERTIES"));
        assertTrue(LanguagePacks.forLanguage("properties").orElseThrow().core());
    }

    @Test void frameClientUsesBundledServer(@TempDir Path root)throws Exception{
        var expected=Path.of(System.getProperty("frame.test.home")).toAbsolutePath().normalize();
        assertEquals(expected.resolve(".framedev/editor"),Yaml.HOME.toAbsolutePath().normalize());
        String text="app.name=secret\napp.name=second\napp.n";
        Path file=Files.writeString(root.resolve("app.properties"),text);
        var command=ManagedLanguageServers.command("properties",List.of(PropertiesLanguageServer.COMMAND));
        try(var servers=new LanguageServers();var doc=servers.connect(file,root,"PROPERTIES",Map.of("properties",command))){
            assertNotNull(doc);
            var diagnostics=new LinkedBlockingQueue<List<Diagnostic>>();doc.listen(diagnostics::add);
            var symbols=doc.query(text,(service,id)->service.documentSymbol(new DocumentSymbolParams(id))).get(12,TimeUnit.SECONDS);
            assertEquals(3,symbols.size());
            var completion=doc.query(text,(service,id)->service.completion(new CompletionParams(id,new Position(2,5)))).get(5,TimeUnit.SECONDS);
            assertEquals("app.name",completion.getLeft().getFirst().getLabel());
            var deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(5);
            boolean duplicate=false;
            while(!duplicate&&System.nanoTime()<deadline){
                var notice=diagnostics.poll(200,TimeUnit.MILLISECONDS);
                duplicate=notice!=null&&notice.stream().anyMatch(d->d.getSeverity()==DiagnosticSeverity.Warning);
            }
            assertTrue(duplicate,"Frame client must receive real duplicate-key diagnostics");
        }
        LanguageServers.awaitShutdowns();
    }

    @Test void realStdioCompletionDiagnosticsAndClose(@TempDir Path root) throws Exception{
        Path expected=Path.of(System.getProperty("frame.test.home")).toAbsolutePath().normalize();
        assertEquals(expected.resolve(".framedev/editor"),Yaml.HOME.toAbsolutePath().normalize());
        var command=ManagedLanguageServers.command("properties",List.of(PropertiesLanguageServer.COMMAND));
        assertEquals(PropertiesLanguageServer.class.getName(), command.getLast());
        assertFalse(ManagedLanguageServers.due("properties",List.of(PropertiesLanguageServer.COMMAND),List.of()));
        var explicit=List.of("my-external-properties-server");
        assertEquals(explicit,ManagedLanguageServers.command("properties",explicit));
        var p=new ProcessBuilder(command).directory(root.toFile()).redirectError(ProcessBuilder.Redirect.DISCARD).start();
        var events=new LinkedBlockingQueue<PublishDiagnosticsParams>();
        var executor=Executors.newCachedThreadPool();
        try{
            LanguageClient client=new LanguageClient(){
                @Override public void telemetryEvent(Object o){}
                @Override public void publishDiagnostics(PublishDiagnosticsParams params){events.add(params);}
                @Override public void showMessage(MessageParams params){}
                @Override public CompletableFuture<MessageActionItem> showMessageRequest(ShowMessageRequestParams params){return CompletableFuture.completedFuture(null);}
                @Override public void logMessage(MessageParams params){}
            };
            var launcher=LSPLauncher.createClientLauncher(client,p.getInputStream(),p.getOutputStream(),executor,c->c);
            launcher.startListening();
            var server=launcher.getRemoteProxy();
            assertNotNull(server.initialize(new InitializeParams()).get(10,TimeUnit.SECONDS).getCapabilities().getCompletionProvider());
            server.initialized(new InitializedParams());
            var service=server.getTextDocumentService();
            String a=root.resolve("a.properties").toUri().toString(), b=root.resolve("b.properties").toUri().toString();
            service.didOpen(new DidOpenTextDocumentParams(new TextDocumentItem(a,"properties",1,"app.name=secret\napp.name=other\napp.version=1\n")));
            var diagnostic=events.poll(4,TimeUnit.SECONDS);assertNotNull(diagnostic);
            assertEquals(1,diagnostic.getDiagnostics().size());
            assertEquals(DiagnosticSeverity.Warning,diagnostic.getDiagnostics().getFirst().getSeverity());
            service.didOpen(new DidOpenTextDocumentParams(new TextDocumentItem(b,"properties",1,"# comment\\\n! second\\\napp.n\n")));
            assertNotNull(events.poll(4,TimeUnit.SECONDS));
            var items=service.completion(new CompletionParams(new TextDocumentIdentifier(b),new Position(2,5))).get(4,TimeUnit.SECONDS).getLeft();
            assertEquals(List.of("app.name"),items.stream().map(CompletionItem::getLabel).toList());
            assertEquals("app.name",items.getFirst().getTextEdit().getLeft().getNewText());
            assertFalse(items.toString().contains("secret"));
            var symbols=service.documentSymbol(new DocumentSymbolParams(new TextDocumentIdentifier(a))).get(4,TimeUnit.SECONDS);
            assertEquals(3,symbols.size());
            service.didChange(new DidChangeTextDocumentParams(new VersionedTextDocumentIdentifier(a,2),List.of(new TextDocumentContentChangeEvent("valid=\\u1234\n"))));
            diagnostic=events.poll(4,TimeUnit.SECONDS);assertNotNull(diagnostic);assertTrue(diagnostic.getDiagnostics().isEmpty());
            service.didClose(new DidCloseTextDocumentParams(new TextDocumentIdentifier(a)));
            assertNotNull(events.poll(4,TimeUnit.SECONDS));
            assertTrue(service.completion(new CompletionParams(new TextDocumentIdentifier(b),new Position(2,5))).get(4,TimeUnit.SECONDS).getLeft().isEmpty());
            server.shutdown().get(4,TimeUnit.SECONDS);server.exit();
            assertTrue(p.waitFor(4,TimeUnit.SECONDS));assertEquals(0,p.exitValue());
        }finally{if(p.isAlive()){p.destroyForcibly();p.waitFor(4,TimeUnit.SECONDS);}executor.shutdownNow();}
    }
}
