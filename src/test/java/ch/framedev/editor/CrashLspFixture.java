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

    private CrashLspFixture(String mode, int launch) { this.mode=mode; this.launch=launch; }

    public static void main(String[] args) throws Exception {
        Path log=Path.of(args[0]);
        Files.writeString(log, ProcessHandle.current().pid()+"\n",StandardOpenOption.CREATE,StandardOpenOption.APPEND);
        int launch=Files.readAllLines(log).size();
        var fixture=new CrashLspFixture(args[1],launch);
        var launcher=LSPLauncher.createServerLauncher(fixture,System.in,System.out);
        launcher.startListening().get();
    }
    @Override public CompletableFuture<InitializeResult> initialize(InitializeParams params) {
        if (mode.equals("alwaysCrash")) Runtime.getRuntime().halt(17);
        var capabilities=new ServerCapabilities();
        capabilities.setTextDocumentSync(TextDocumentSyncKind.Full);
        capabilities.setCompletionProvider(new CompletionOptions());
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
    @Override public CompletableFuture<Either<List<CompletionItem>, CompletionList>> completion(CompletionParams p) {
        String text = docs.getOrDefault(p.getTextDocument().getUri(),"");
        if (mode.equals("alwaysCrash") || (launch==1 && text.contains("triggerCrash"))) {
            Runtime.getRuntime().halt(17);
            return new CompletableFuture<>();
        }
        if (mode.equals("eof") && launch==1 && text.contains("triggerEof")) {
            System.out.close();
            return new CompletableFuture<>();
        }
        if (text.contains("slowResponse")) return new CompletableFuture<>();
        return CompletableFuture.completedFuture(Either.forLeft(List.of(
                new CompletionItem("launch"+launch),
                new CompletionItem("docs:"+String.join("|",new TreeSet<>(docs.values()))))));
    }
}
