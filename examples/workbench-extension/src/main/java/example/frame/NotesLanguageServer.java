package example.frame;

import org.eclipse.lsp4j.*;
import org.eclipse.lsp4j.jsonrpc.messages.Either;
import org.eclipse.lsp4j.launch.LSPLauncher;
import org.eclipse.lsp4j.services.*;
import java.util.*;
import java.util.concurrent.*;

/** Minimal genuine offline stdio LSP: prefix-aware directive completion for open SDK Notes only. */
public final class NotesLanguageServer implements LanguageServer,TextDocumentService,WorkspaceService {
    private static final List<String> DIRECTIVES=List.of("note","task","done","review");
    private final Map<String,String> documents=new ConcurrentHashMap<>();
    private volatile boolean shutdown;
    public static void main(String[] args)throws Exception{
        var server=new NotesLanguageServer();
        LSPLauncher.createServerLauncher(server,System.in,System.out).startListening().get();
    }
    @Override public CompletableFuture<InitializeResult> initialize(InitializeParams params){
        var capabilities=new ServerCapabilities();capabilities.setTextDocumentSync(TextDocumentSyncKind.Full);
        capabilities.setCompletionProvider(new CompletionOptions());
        return CompletableFuture.completedFuture(new InitializeResult(capabilities));
    }
    @Override public CompletableFuture<Object> shutdown(){shutdown=true;documents.clear();return CompletableFuture.completedFuture(null);}
    @Override public void exit(){System.exit(shutdown?0:1);}
    @Override public TextDocumentService getTextDocumentService(){return this;}
    @Override public WorkspaceService getWorkspaceService(){return this;}
    private void store(String uri,String text){
        if(shutdown)return;
        if(text.length()>1024*1024){documents.remove(uri);return;}
        if(documents.size()<64||documents.containsKey(uri))documents.put(uri,text);
    }
    @Override public void didOpen(DidOpenTextDocumentParams p){var d=p.getTextDocument();store(d.getUri(),d.getText());}
    @Override public void didChange(DidChangeTextDocumentParams p){
        if(!p.getContentChanges().isEmpty()){
            var change=p.getContentChanges().getLast();if(change.getRange()==null)store(p.getTextDocument().getUri(),change.getText());
        }
    }
    @Override public void didClose(DidCloseTextDocumentParams p){documents.remove(p.getTextDocument().getUri());}
    @Override public void didSave(DidSaveTextDocumentParams p){}
    @Override public void didChangeConfiguration(DidChangeConfigurationParams p){}
    @Override public void didChangeWatchedFiles(DidChangeWatchedFilesParams p){}
    static List<String> suggestions(String text,int line,int column){
        if(text==null||line<0||column<0)return List.of();
        String[] lines=text.split("\\R",-1);if(line>=lines.length||column>lines[line].length())return List.of();
        String prefix=lines[line].substring(0,column).stripLeading();
        if(!prefix.matches("[a-z]*"))return List.of();
        return DIRECTIVES.stream().filter(value->value.startsWith(prefix)).toList();
    }
    @Override public CompletableFuture<Either<List<CompletionItem>,CompletionList>> completion(CompletionParams p){
        var names=suggestions(documents.get(p.getTextDocument().getUri()),p.getPosition().getLine(),p.getPosition().getCharacter());
        var items=names.stream().map(name->{var item=new CompletionItem(name);item.setKind(CompletionItemKind.Keyword);item.setDetail("SDK Notes directive");return item;}).toList();
        return CompletableFuture.completedFuture(Either.forLeft(items));
    }
}