package ch.framedev.editor;

import org.eclipse.lsp4j.*;
import org.eclipse.lsp4j.jsonrpc.messages.Either;
import org.eclipse.lsp4j.launch.LSPLauncher;
import org.eclipse.lsp4j.services.*;

import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;

public final class CrashLspFixture implements LanguageServer, TextDocumentService, WorkspaceService {
    private final Map<String,String> docs = new ConcurrentHashMap<>();
    private final String mode;
    private final int launch;

    private final Path events;
    private LanguageClient client;
    private CrashLspFixture(String mode, int launch, Path log) {
        this.mode=mode; this.launch=launch; events=log.resolveSibling(log.getFileName()+".events");
    }
    private void event(String event) {
        try { Files.writeString(events,event+"\n",StandardOpenOption.CREATE,StandardOpenOption.APPEND); }
        catch(java.io.IOException ex){throw new java.io.UncheckedIOException(ex);}
    }

    public static void main(String[] args) throws Exception {
        if (args.length == 1 && args[0].equals("--owned-child")) {
            Thread.sleep(30_000); // Bounded safety fallback if the test itself is interrupted.
            return;
        }
        Path log=Path.of(args[0]);
        if (args[1].equals("descendant")) {
            String java=Path.of(System.getProperty("java.home"),"bin",
                    System.getProperty("os.name").startsWith("Windows")?"java.exe":"java").toString();
            Process owned=new ProcessBuilder(java,"-cp",System.getProperty("java.class.path"),
                    CrashLspFixture.class.getName(),"--owned-child")
                    .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                    .redirectError(ProcessBuilder.Redirect.DISCARD).start();
            Files.writeString(log.resolveSibling(log.getFileName()+".child"),Long.toString(owned.pid()));
        }
        Files.writeString(log, ProcessHandle.current().pid()+"\n",StandardOpenOption.CREATE,StandardOpenOption.APPEND);
        int launch=Files.readAllLines(log).size();
        var fixture=new CrashLspFixture(args[1],launch,log);
        var launcher=LSPLauncher.createServerLauncher(fixture,System.in,System.out);
        fixture.client=launcher.getRemoteProxy();
        launcher.startListening().get();
    }
    @Override public CompletableFuture<InitializeResult> initialize(InitializeParams params) {
        if (mode.equals("alwaysCrash")) Runtime.getRuntime().halt(17);
        var capabilities=new ServerCapabilities();
        capabilities.setTextDocumentSync(TextDocumentSyncKind.Full);
        capabilities.setCompletionProvider(new CompletionOptions());
        if(mode.equals("symbols"))capabilities.setDocumentSymbolProvider(true);
        if(mode.equals("navigation")){capabilities.setWorkspaceSymbolProvider(true);capabilities.setCodeActionProvider(true);}
        if(mode.equals("diagnostics"))capabilities.setHoverProvider(true);
        return CompletableFuture.completedFuture(new InitializeResult(capabilities));
    }
    @Override public CompletableFuture<Object> shutdown() { return CompletableFuture.completedFuture(null); }
    @Override public void exit() { System.exit(0); }
    @Override public TextDocumentService getTextDocumentService() { return this; }
    @Override public WorkspaceService getWorkspaceService() { return this; }
    @Override public void didOpen(DidOpenTextDocumentParams p) { docs.put(p.getTextDocument().getUri(),p.getTextDocument().getText()); }
    @Override public void didChange(DidChangeTextDocumentParams p) { docs.put(p.getTextDocument().getUri(),p.getContentChanges().getLast().getText()); }
    @Override public void didClose(DidCloseTextDocumentParams p) { docs.remove(p.getTextDocument().getUri()); }
    @Override public void didSave(DidSaveTextDocumentParams p) {}
    @Override public void didChangeConfiguration(DidChangeConfigurationParams p) {}
    @Override public void didChangeWatchedFiles(DidChangeWatchedFilesParams p) {}
    @Override public CompletableFuture<List<Either<SymbolInformation,DocumentSymbol>>> documentSymbol(DocumentSymbolParams p) {
        String text=docs.getOrDefault(p.getTextDocument().getUri(),"");
        if(!mode.equals("symbols"))return CompletableFuture.completedFuture(List.of());
        if(text.startsWith("slowSymbols")){
            event("start:"+text);
            var pending=new CompletableFuture<List<Either<SymbolInformation,DocumentSymbol>>>();
            pending.whenComplete((v,e)-> {if(pending.isCancelled())event("cancel:"+text);});
            return pending;
        }
        var range=new Range(new Position(0,0),new Position(0,text.length()));
        var symbol=new DocumentSymbol(text,SymbolKind.Function,range,range);
        return CompletableFuture.completedFuture(List.of(Either.forRight(symbol)));
    }
    @SuppressWarnings("deprecation") // Deliberately exercise legacy workspace symbol responses over the wire.
    @Override public CompletableFuture<Either<List<? extends SymbolInformation>,List<? extends WorkspaceSymbol>>> symbol(WorkspaceSymbolParams p){
        if(!mode.equals("navigation"))return CompletableFuture.completedFuture(Either.forLeft(List.of()));
        var results=new ArrayList<SymbolInformation>();
        for(var uri:docs.keySet())if(p.getQuery().equals("Semantic")){
            results.add(new SymbolInformation("SemanticResult",SymbolKind.Class,new Location(uri,new Range(new Position(0,0),new Position(0,1)))));
        }
        return CompletableFuture.completedFuture(Either.forLeft(results));
    }
    @Override public CompletableFuture<List<Either<Command,CodeAction>>> codeAction(CodeActionParams p){
        if(!mode.equals("navigation"))return CompletableFuture.completedFuture(List.of());
        var action=new CodeAction("Replace diagnostic token");
        action.setEdit(new WorkspaceEdit(Map.of(p.getTextDocument().getUri(),List.of(new TextEdit(new Range(new Position(0,0),new Position(0,1)),"Z")))));
        return CompletableFuture.completedFuture(List.of(Either.forRight(action)));
    }
    private void diagnostic(String uri,String message,Integer version) {
        var issue=new Diagnostic(new Range(new Position(0,0),new Position(0,1)),message);
        client.publishDiagnostics(new PublishDiagnosticsParams(uri,List.of(issue),version));
    }
    @Override public CompletableFuture<Hover> hover(HoverParams p) {
        if(mode.equals("diagnostics")){
            diagnostic("file:///bad%ZZ","malformed",1);
            diagnostic(p.getTextDocument().getUri(),"stale",1);
            // This valid notification travels on the same stream after the prior two.
            // Its listener is a deterministic EDT delivery barrier for the test.
            docs.entrySet().stream().filter(entry->entry.getValue().equals("stable"))
                    .findFirst().ifPresent(entry->diagnostic(entry.getKey(),"barrier",1));
        }
        return CompletableFuture.completedFuture(null);
    }
    @Override public CompletableFuture<Either<List<CompletionItem>, CompletionList>> completion(CompletionParams p) {
        String text = docs.getOrDefault(p.getTextDocument().getUri(),"");
        if(mode.equals("smartCompletion")){
            var context=p.getContext();
            event(context==null?"none":context.getTriggerKind().name()+":"+Objects.toString(context.getTriggerCharacter(),""));
            boolean incomplete=context==null||context.getTriggerKind()!=CompletionTriggerKind.TriggerForIncompleteCompletions;
            return CompletableFuture.completedFuture(Either.forRight(new CompletionList(incomplete,List.of(new CompletionItem("actualMember")))));
        }
        if(mode.equals("completionPriority")){
            boolean explicit=p.getContext()!=null&&p.getContext().getTriggerKind()==CompletionTriggerKind.Invoked;
            event(explicit?"explicit":"automatic");
            return CompletableFuture.supplyAsync(()->Either.forLeft(List.of(
                    new CompletionItem(text+(explicit?"Explicit":"Automatic")))),
                    CompletableFuture.delayedExecutor(300,TimeUnit.MILLISECONDS));
        }
        if(mode.equals("navigation")){
            var uri=p.getTextDocument().getUri();
            var a=new Diagnostic(new Range(new Position(0,0),new Position(0,1)),"fixture error");
            a.setSeverity(DiagnosticSeverity.Error);a.setSource("fixture");
            var b=new Diagnostic(new Range(new Position(0,1),new Position(0,2)),"fixture warning");
            b.setSeverity(DiagnosticSeverity.Warning);b.setSource("fixture");
            client.publishDiagnostics(new PublishDiagnosticsParams(uri,List.of(a,b)));
        }
        if(mode.equals("diagnostics")&&text.equals("new")){
            String uri=p.getTextDocument().getUri();
            diagnostic(uri,"current",2);
            diagnostic(uri,"current-unversioned",null);
            client.publishDiagnostics(new PublishDiagnosticsParams(uri,List.of(),2));
        }
        if (mode.equals("alwaysCrash") || (launch==1 && text.contains("triggerCrash"))) {
            Runtime.getRuntime().halt(17);
            return new CompletableFuture<>();
        }
        if (mode.equals("eof") && launch==1 && text.contains("triggerEof")) {
            System.out.close();
            return new CompletableFuture<>();
        }
        if (text.contains("slowResponse")) {
            var pending=new CompletableFuture<Either<List<CompletionItem>,CompletionList>>();
            if(mode.equals("completionCancellation")){
                event("start:"+text);
                pending.whenComplete((value,error)->{if(pending.isCancelled())event("cancel:"+text);});
            }
            return pending;
        }
        return CompletableFuture.completedFuture(Either.forLeft(List.of(
                new CompletionItem("launch"+launch),
                new CompletionItem("docs:"+String.join("|",new TreeSet<>(docs.values()))))));
    }
}
