package ch.framedev.editor;

import ch.framedev.config.JdkHomes;
import org.eclipse.lsp4j.*;
import org.eclipse.lsp4j.jsonrpc.messages.Either;
import org.eclipse.lsp4j.launch.LSPLauncher;
import org.eclipse.lsp4j.services.*;

import java.io.*;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.*;
import java.util.regex.Pattern;

/** Frame's bundled, offline Java-properties LSP. It never executes or loads project code. */
public final class PropertiesLanguageServer implements LanguageServer, TextDocumentService, WorkspaceService {
    public static final String COMMAND = "frame-properties-lsp";
    private static final int MAX_SUGGESTIONS = 200;
    private static final int MAX_TEXT = 2_000_000;
    private final Map<String, Snapshot> docs = new ConcurrentHashMap<>();
    private LanguageClient client;
    private volatile boolean shutdown;
    record Entry(String key, Range selection, Range range) {}
    record Snapshot(int version, String text, List<Entry> entries, List<Diagnostic> diagnostics) {}

    public static boolean defaultCommand(String id, List<String> command) {
        return "properties".equals(id) && List.of(COMMAND).equals(command);
    }

    public static List<String> command() {
        Path java = JdkHomes.javaExecutable(Path.of(System.getProperty("java.home")));
        Path base = Path.of(System.getProperty("user.dir")).toAbsolutePath();
        String cp = Arrays.stream(System.getProperty("java.class.path").split(Pattern.quote(File.pathSeparator), -1))
                .map(part -> base.resolve(part.isEmpty() ? "." : part).normalize().toString())
                .reduce((a,b) -> a + File.pathSeparator + b).orElseThrow();
        return List.of(java.toString(), "-Xmx128m", "-Duser.home=" + System.getProperty("user.home"),
                "-cp", cp, PropertiesLanguageServer.class.getName());
    }

    public static void main(String[] args) throws Exception {
        var server = new PropertiesLanguageServer();
        var launcher = LSPLauncher.createServerLauncher(server, System.in, System.out);
        server.client = launcher.getRemoteProxy();
        launcher.startListening().get();
    }

    @Override public CompletableFuture<InitializeResult> initialize(InitializeParams params) {
        var caps = new ServerCapabilities();
        caps.setTextDocumentSync(TextDocumentSyncKind.Full);
        caps.setCompletionProvider(new CompletionOptions());
        caps.setDocumentSymbolProvider(true);
        return CompletableFuture.completedFuture(new InitializeResult(caps));
    }
    @Override public CompletableFuture<Object> shutdown() {
        shutdown = true;
        docs.clear();
        return CompletableFuture.completedFuture(null);
    }
    @Override public void exit() { System.exit(shutdown ? 0 : 1); }
    @Override public TextDocumentService getTextDocumentService() { return this; }
    @Override public WorkspaceService getWorkspaceService() { return this; }

    @Override public synchronized void didOpen(DidOpenTextDocumentParams p) {
        update(p.getTextDocument().getUri(), p.getTextDocument().getVersion(), p.getTextDocument().getText());
    }
    @Override public synchronized void didChange(DidChangeTextDocumentParams p) {
        var old = docs.get(p.getTextDocument().getUri());
        if (old == null || p.getContentChanges().isEmpty()) return;
        var change = p.getContentChanges().getLast();
        if (change.getRange() != null || p.getTextDocument().getVersion() < old.version()) return;
        update(p.getTextDocument().getUri(), p.getTextDocument().getVersion(), change.getText());
    }
    @Override public synchronized void didClose(DidCloseTextDocumentParams p) {
        docs.remove(p.getTextDocument().getUri());
        if (client != null) client.publishDiagnostics(new PublishDiagnosticsParams(p.getTextDocument().getUri(), List.of()));
    }
    @Override public void didSave(DidSaveTextDocumentParams p) {}
    @Override public void didChangeConfiguration(DidChangeConfigurationParams p) {}
    @Override public void didChangeWatchedFiles(DidChangeWatchedFilesParams p) {}

    private void update(String uri, int version, String text) {
        if (shutdown) return;
        var snapshot = analyze(version, text);
        docs.put(uri,snapshot);
        if (client != null) client.publishDiagnostics(new PublishDiagnosticsParams(uri,snapshot.diagnostics(),version));
    }

    private static boolean white(char c) { return c == ' ' || c == '\t' || c == '\f'; }
    private static int skipWhite(String line) {
        int i=0;
        while(i<line.length() && white(line.charAt(i))) i++;
        return i;
    }
    private static int keyEnd(String line, int start) {
        boolean escaped=false;
        for(int i=start;i<line.length();i++){
            char c=line.charAt(i);
            if(!escaped && (white(c)||c=='='||c==':'))return i;
            escaped=c=='\\'&&!escaped;
        }
        return line.length();
    }
    private static boolean continued(String line) {
        int count=0;
        for(int i=line.length()-1;i>=0&&line.charAt(i)=='\\';i--)count++;
        return (count&1)!=0;
    }
    private static boolean continuationLine(String[] lines,int row) {
        if(row<=0 || !continued(lines[row-1]))return false;
        int first=row-1;
        while(first>0&&continued(lines[first-1]))first--;
        // Comments never continue, even if they end with backslashes. Once a
        // property is continuing, however, '#' and '!' are ordinary data.
        boolean carry=false;
        for(int i=first;i<row;i++){
            int start=skipWhite(lines[i]);
            if(!carry && (start==lines[i].length() || lines[i].charAt(start)=='#'||lines[i].charAt(start)=='!'))
                continue;
            carry=continued(lines[i]);
        }
        return carry;
    }
    private static Range range(int line,int from,int to) {
        return new Range(new Position(line,from),new Position(line,to));
    }
    private static Diagnostic diagnostic(Range range,String text,DiagnosticSeverity severity) {
        var diagnostic=new Diagnostic(range,text,severity,"frame-properties");
        return diagnostic;
    }

    /** The JDK parser is the authority for escape decoding, separators, continuation and duplicate equality. */
    static Snapshot analyze(int version,String text) {
        if(text.length()>MAX_TEXT)return new Snapshot(version,"",List.of(),List.of(
            diagnostic(range(0,0,0),"Properties analysis paused for a very large file.",DiagnosticSeverity.Information)));
        String[] lines=text.split("\\r\\n|\\n|\\r",-1);
        var entries=new ArrayList<Entry>();
        var diagnostics=new ArrayList<Diagnostic>();
        var seen=new HashSet<String>();
        for(int i=0;i<lines.length;i++){
            int first=i;
            String line=lines[i];
            int start=skipWhite(line);
            if(start==line.length() || line.charAt(start)=='#'||line.charAt(start)=='!')continue;
            var raw=new StringBuilder(line);
            while(i+1<lines.length && continued(lines[i]))raw.append('\n').append(lines[++i]);
            int end=Math.max(start,keyEnd(line,start));
            var selection=range(first,start,end);
            var full=new Range(new Position(first,start),new Position(i,lines[i].length()));
            var properties=new Properties();
            try {
                properties.load(new StringReader(raw.toString()));
                for(String name:properties.stringPropertyNames()){
                    entries.add(new Entry(name,selection,full));
                    if(!seen.add(name))diagnostics.add(diagnostic(selection,
                            "Duplicate property key; Java uses the last value.",DiagnosticSeverity.Warning));
                }
            }catch(IllegalArgumentException e){
                diagnostics.add(diagnostic(full,"Malformed Unicode escape; use exactly four hexadecimal digits after \\u.",
                        DiagnosticSeverity.Error));
            }catch(IOException impossible){throw new UncheckedIOException(impossible);}
        }
        return new Snapshot(version,text,List.copyOf(entries),List.copyOf(diagnostics));
    }

    private static String escapeKey(String key) {
        var escaped=new StringBuilder();
        for(int i=0;i<key.length();i++){
            char c=key.charAt(i);
            switch(c){
                case '\t' -> escaped.append("\\t");
                case '\n' -> escaped.append("\\n");
                case '\r' -> escaped.append("\\r");
                case '\f' -> escaped.append("\\f");
                case ' ', ':', '=', '#', '!', '\\' -> escaped.append('\\').append(c);
                default -> escaped.append(c);
            }
        }
        return escaped.toString();
    }
    @Override public CompletableFuture<Either<List<CompletionItem>,CompletionList>> completion(CompletionParams p) {
        var state=docs.get(p.getTextDocument().getUri());
        var items=new ArrayList<CompletionItem>();
        if(state==null)return CompletableFuture.completedFuture(Either.forLeft(items));
        var lines=state.text().split("\\r\\n|\\n|\\r",-1);
        int row=p.getPosition().getLine(), col=p.getPosition().getCharacter();
        if(row<0||row>=lines.length||col<0||col>lines[row].length()
                ||continuationLine(lines,row))return CompletableFuture.completedFuture(Either.forLeft(items));
        String line=lines[row];
        int start=skipWhite(line);
        int end=keyEnd(line,start);
        if(col<start||col>end||(start<line.length()&&(line.charAt(start)=='#'||line.charAt(start)=='!')))
            return CompletableFuture.completedFuture(Either.forLeft(items));
        String prefix=line.substring(start,col);
        // Restrict to actually known keys of open property documents; never disclose values.
        var keys=new TreeSet<String>();
        for(var doc:docs.values())for(var entry:doc.entries())keys.add(entry.key());
        for(String key:keys){
            String escaped=escapeKey(key);
            if(!escaped.startsWith(prefix)||escaped.equals(line.substring(start,end)))continue;
            var item=new CompletionItem(key);
            item.setKind(CompletionItemKind.Property);
            item.setDetail("Property key in an open document");
            item.setTextEdit(Either.forLeft(new TextEdit(range(row,start,end),escaped)));
            items.add(item);
            if(items.size()>=MAX_SUGGESTIONS)break;
        }
        return CompletableFuture.completedFuture(Either.forLeft(items));
    }
    @Override public CompletableFuture<List<Either<SymbolInformation,DocumentSymbol>>> documentSymbol(DocumentSymbolParams p) {
        var state=docs.get(p.getTextDocument().getUri());
        if(state==null)return CompletableFuture.completedFuture(List.of());
        return CompletableFuture.completedFuture(state.entries().stream()
                .map(e->Either.<SymbolInformation,DocumentSymbol>forRight(
                        new DocumentSymbol(e.key(),SymbolKind.Property,e.range(),e.selection()))).toList());
    }
}
