package ch.framedev.ui;

import ch.framedev.editor.DocumentTab;
import org.eclipse.lsp4j.*;
import javax.swing.*;
import javax.swing.event.*;
import java.awt.*;
import java.nio.file.*;
import java.util.*;
import java.util.List;
import java.util.concurrent.CompletableFuture;

/** Workspace symbol picker using the current language server and explicitly-labelled lexical fallback. */
final class WorkspaceSymbols {
    private final Editor editor;
    private final Path project;
    private final JDialog dialog;
    private final JTextField query=new JTextField();
    private final JLabel status=new JLabel("Type a symbol name");
    private final JList<ProjectTools.Item> results=ProjectTools.list();
    private final javax.swing.Timer debounce=new javax.swing.Timer(250,a->search());
    private final List<CompletableFuture<?>> requests=new ArrayList<>();
    private volatile long generation;
    private final WorkspaceLexicalCache lexical=new WorkspaceLexicalCache();
    private record Draft(DocumentTab tab,Path path,String language,int revision,String text){}
    WorkspaceSymbols(Editor editor,Path project){
        this.editor=editor;this.project=project;
        dialog=new JDialog(editor,"Workspace Symbols",Dialog.ModalityType.MODELESS);
        dialog.setName("workspaceSymbols");query.setName("workspaceSymbolQuery");results.setName("workspaceSymbolResults");status.setName("workspaceSymbolStatus");
        query.getAccessibleContext().setAccessibleName("Workspace symbol name");
        debounce.setRepeats(false);
        query.getDocument().addDocumentListener(new DocumentListener(){
            public void insertUpdate(DocumentEvent e){changed();}public void removeUpdate(DocumentEvent e){changed();}public void changedUpdate(DocumentEvent e){changed();}
        });
        query.addActionListener(e->{if(results.getSelectedValue()!=null)results.getSelectedValue().action().run();});
        query.getInputMap().put(KeyStroke.getKeyStroke("DOWN"),"results");
        query.getActionMap().put("results",new AbstractAction(){public void actionPerformed(java.awt.event.ActionEvent e){results.requestFocusInWindow();if(results.getModel().getSize()>0)results.setSelectedIndex(0);}});
        dialog.getRootPane().registerKeyboardAction(e->dialog.dispose(),KeyStroke.getKeyStroke("ESCAPE"),JComponent.WHEN_IN_FOCUSED_WINDOW);
        dialog.addWindowListener(new java.awt.event.WindowAdapter(){public void windowClosed(java.awt.event.WindowEvent e){cancel();debounce.stop();lexical.close();}});
        dialog.setDefaultCloseOperation(WindowConstants.DISPOSE_ON_CLOSE);
        var panel=new JPanel(new BorderLayout(5,5));panel.setBorder(BorderFactory.createEmptyBorder(8,8,8,8));
        panel.add(query,BorderLayout.NORTH);panel.add(new JScrollPane(results),BorderLayout.CENTER);panel.add(status,BorderLayout.SOUTH);
        dialog.setContentPane(panel);editor.config.theme.paintToolPanel(panel);dialog.setSize(650,440);dialog.setLocationRelativeTo(editor);
    }
    void show(){dialog.setVisible(true);query.requestFocusInWindow();}
    private void cancel(){generation++;for(var request:requests)request.cancel(true);requests.clear();}
    private void changed(){cancel();results.setListData(new ProjectTools.Item[0]);status.setText("Searching...");debounce.restart();}
    private boolean valid(long ticket){return dialog.isDisplayable()&&ticket==generation&&Objects.equals(project,editor.selectedProjectDirectory());}
    private void search(){
        cancel();long ticket=generation;String name=query.getText().strip();if(name.isEmpty()){status.setText("Type a symbol name");return;}
        var docs=new ArrayList<Draft>();
        for(var d:editor.documents.values())if(d.path!=null&&d.path.startsWith(project)&&d.area.getDocument().getLength()<=256_000&&docs.size()<24)docs.add(new Draft(d,d.path,d.language,d.revision,d.area.getText()));
        // One representative per language, prefer active tab. Other language servers are not queried repeatedly.
        docs.sort(Comparator.comparing(d->d.tab()!=editor.current()));
        var languages=new HashSet<String>();var pending=new ArrayList<CompletableFuture<List<ProjectTools.Item>>>();
        for(var draft:docs){
            var d=draft.tab();if(d.server==null||!languages.add(d.language))continue;
            var server=d.server;var future=server.workspaceSymbols(draft.text(),name);
            requests.add(future);
            pending.add(future.handleAsync((value,error)->{
                if(!valid(ticket)||error!=null||value==null||d.server!=server||d.revision!=draft.revision())return List.of();
                var items=new ArrayList<ProjectTools.Item>();
                if(value.isLeft())for(var symbol:value.getLeft())addLegacy(items,symbol,ticket,docs);
                else if(value.getRight()!=null)for(var symbol:value.getRight())if(symbol.getLocation()!=null&&symbol.getLocation().isLeft())add(items,symbol.getName(),symbol.getKind(),symbol.getLocation().getLeft(),ticket,docs);
                return List.copyOf(items);
            },SwingUtilities::invokeLater));
        }
        CompletableFuture.allOf(pending.toArray(CompletableFuture[]::new)).thenRunAsync(()->{
            if(!valid(ticket))return;
            var actual=pending.stream().flatMap(f->f.join().stream()).limit(500).toArray(ProjectTools.Item[]::new);
            if(actual.length>0){results.setListData(actual);results.setSelectedIndex(0);status.setText(actual.length+" semantic results from language servers");return;}
            var worker=CompletableFuture.supplyAsync(()->fallback(docs,name,ticket));
            requests.add(worker);
            worker.thenAcceptAsync(local->{
                if(!valid(ticket))return;var items=new ArrayList<ProjectTools.Item>();
                for(var hit:local.hits()){
                    var draft=hit.draft();
                    if(draft.tab()!=null && draft.tab().revision!=draft.revision())continue;
                    var p=new Position(hit.symbol().line(),hit.symbol().character());
                    add(items,hit.symbol().name(),null,new Location(draft.path().toUri().toString(),new Range(p,p)),ticket,draft.tab()==null?List.of(draft):docs);
                }
                results.setListData(items.toArray(ProjectTools.Item[]::new));if(!items.isEmpty())results.setSelectedIndex(0);
                status.setText(items.size()+" approximate workspace symbols (lexical fallback"+(local.limited()?", scan limited":"")+")");
            },SwingUtilities::invokeLater);
        },SwingUtilities::invokeLater);
    }
    private record LocalHit(Draft draft,OutlineView.Symbol symbol){}
    private record Fallback(List<LocalHit> hits,boolean limited){}
    private Fallback fallback(List<Draft> docs,String query,long ticket){
        var hits=new ArrayList<LocalHit>();var captured=new HashSet<Path>();
        String name=query.toLowerCase(Locale.ROOT);
        for(var draft:docs){
            if(ticket!=generation)return new Fallback(List.of(),true);
            captured.add(draft.path());collect(hits,draft,lexical.symbols(draft.path(),draft.language(),draft.text(),()->ticket!=generation),name);
        }
        int[] read={0};long[] bytes={0};boolean[] limited={false};
        try{
            var walk=ProjectFiles.walk(project,()->ticket!=generation,(path,attrs)->{
                if(hits.size()>=500||read[0]>=1000||bytes[0]>=32_000_000){limited[0]=true;return false;}
                if(captured.contains(path)||attrs.size()>256_000)return true;
                String language=language(path);if(language==null)return true;
                read[0]++;bytes[0]+=attrs.size();
                try{
                    String source=readBounded(path);
                    if(source.indexOf(0)>=0)return true;
                    var draft=new Draft(null,path,language,-1,source);
                    collect(hits,draft,lexical.symbols(path,language,source,()->ticket!=generation),name);
                }catch(java.io.IOException ignored){}
                return true;
            });
            limited[0]|=walk.limited()||walk.stopped();
        }catch(java.io.IOException ignored){limited[0]=true;}
        return new Fallback(List.copyOf(hits),limited[0]);
    }
    private static String readBounded(Path file)throws java.io.IOException{
        try(var input=Files.newInputStream(file,LinkOption.NOFOLLOW_LINKS)){
            byte[] raw=input.readNBytes(256_001);if(raw.length>256_000)throw new java.io.IOException("File too large");
            return java.nio.charset.StandardCharsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(raw)).toString();
        }
    }
    private static String language(Path path){
        String file=path.getFileName().toString().toLowerCase(Locale.ROOT);int dot=file.lastIndexOf('.');
        return switch(dot<0?"":file.substring(dot+1)){
            case "java","kt","kts","groovy","scala","py","js","jsx","ts","tsx","c","cpp","h","hpp","cs","go","rs","rb","php","swift","lua" -> "code";
            case "json","yaml","toml" -> file.substring(dot+1);
            case "yml" -> "yaml";
            case "md","markdown" -> "markdown";
            default -> null;
        };
    }
    private static void collect(List<LocalHit> hits,Draft draft,List<OutlineView.Symbol> symbols,String name){
        for(var symbol:symbols){if(hits.size()>=500)return;if(symbol.name().toLowerCase(Locale.ROOT).contains(name))hits.add(new LocalHit(draft,symbol));collect(hits,draft,symbol.children(),name);}
    }    // Preserve workspace/symbol responses from LSP servers implementing the older result shape.
    @SuppressWarnings("deprecation")
    private void addLegacy(List<ProjectTools.Item> items,SymbolInformation symbol,long ticket,List<Draft> docs){
        add(items,symbol.getName(),symbol.getKind(),symbol.getLocation(),ticket,docs);
    }
    private void add(List<ProjectTools.Item> items,String name,SymbolKind kind,Location location,long ticket,List<Draft> docs){
        if(items.size()>=500||name==null||location==null||location.getRange()==null||location.getRange().getStart()==null)return;
        try{
            java.net.URI uri=java.net.URI.create(location.getUri());if(!"file".equalsIgnoreCase(uri.getScheme()))return;
            Path path=Path.of(uri).toAbsolutePath().normalize();if(!path.startsWith(project)||path.equals(project))return;
            var p=location.getRange().getStart();if(p.getLine()<0||p.getCharacter()<0)return;
            var captured=docs.stream().filter(d->path.equals(d.path())).findFirst().orElse(null);
            items.add(new ProjectTools.Item(name+(kind==null?"":" ("+kind+")")+" — "+project.relativize(path)+":"+(p.getLine()+1),()->{
                if(!valid(ticket))return;
                if(captured!=null&&captured.tab()!=null&&(captured.tab().revision!=captured.revision()||!editor.documents.containsValue(captured.tab()))){changed();return;}
                try{if(!path.toRealPath().startsWith(project.toRealPath()))return;
                    if(captured!=null&&captured.tab()==null){
                        var opened=editor.documents.values().stream().filter(d->path.equals(d.path)).findFirst();
                        if(opened.isPresent() && !opened.get().area.getText().equals(captured.text()) || !readBounded(path).equals(captured.text())){changed();return;}
                    }
                }catch(Exception failure){changed();status.setText("Symbol file no longer available; refreshing...");return;}
                dialog.dispose();editor.project.go(path,p.getLine(),p.getCharacter());
            }));
        }catch(RuntimeException ignored){}
    }
}
