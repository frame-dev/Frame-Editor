package ch.framedev.ui;

import static ch.framedev.config.InterfaceScale.px;

import ch.framedev.editor.DocumentTab;
import ch.framedev.theme.Theme;
import java.awt.*;
import java.awt.Color;
import java.awt.event.*;
import java.util.*;
import java.util.List;
import java.util.concurrent.*;
import java.util.function.BiFunction;
import java.util.regex.Pattern;
import javax.swing.*;
import javax.swing.event.*;
import javax.swing.tree.*;
import org.eclipse.lsp4j.*;

/** Project outline: real document symbols when available, lexical fallback otherwise. */
// Runtime-only Swing component; Frame persists data, not the live component graph.
@SuppressWarnings("serial")
final class OutlineView extends JPanel {
    record Symbol(String name,String kind,int line,int character,List<Symbol> children) {}
    record LocalResult(List<Symbol> symbols,boolean partial) {}
    static final int INLINE_CHARS=64*1024, INLINE_LINES=1000, INLINE_SYMBOLS=256;
    private static final int MAX_LINES=10000, MAX_CHARS=2*1024*1024, MAX_LINE_CHARS=8192, MAX_NESTING=128;
    private static final Pattern TYPE=Pattern.compile("\\b(class|interface|enum|record|struct|trait|namespace)\\s+([\\p{L}_$][\\p{L}\\p{N}_$]*)");
    private static final Pattern FUNCTION=Pattern.compile("\\b(def|function|fun|fn)\\s+([\\p{L}_$][\\p{L}\\p{N}_$]*)\\s*\\(");
    private static final Pattern METHOD=Pattern.compile("^(?:[\\w@<>.,?\\[\\]$]+\\s+)+([\\p{L}_$][\\p{L}\\p{N}_$]*)\\s*\\([^;]*\\)\\s*(?:throws [^{]+)?\\{");
    private static final Pattern FIELD=Pattern.compile("^(?:(?:public|private|protected|static|final|volatile|transient|readonly|const|var|let)\\s+)*(?:[\\w<>?.\\[\\]]+\\s+)?([$\\p{L}_][\\p{L}\\p{N}_$]*)\\s*(?:=|;|:)"); 
    private static final Pattern HEADING=Pattern.compile("^(#{1,6})\\s+(.+)");
    private static final Pattern KEY=Pattern.compile("^[\\\"']?([\\p{L}\\p{N}_.$-]+)[\\\"']?\\s*:");
    private final JTextField filter=new JTextField();
    private final JLabel fileName = new JLabel("No file open"), summary = new JLabel("No symbols");
    private final JLabel title = DockStyle.label("STRUCTURE", "structure");
    private final JPanel header = new JPanel(new BorderLayout(6, 0));
    private final JPanel details = new JPanel(new BorderLayout(4, 5));
    private final JButton expand, hide;
    private final JTree tree=new JTree(new DefaultMutableTreeNode("Symbols"));
    private final JScrollPane scroll=new JScrollPane(tree);
    private final java.util.function.BiConsumer<DocumentTab,Symbol> activate;
    private List<Symbol> symbols=List.of();
    private DocumentTab document;
    private long generation;
    private CompletableFuture<?> symbolsRequest;
    private final ThreadPoolExecutor worker = new ThreadPoolExecutor(1,1,0,TimeUnit.MILLISECONDS,
            new ArrayBlockingQueue<>(1),Thread.ofVirtual().factory());
    private final BiFunction<String,String,LocalResult> lexicalParser;
    // EDT-owned, exact lexical input only. Never retain a DocumentTab or cache server results.
    private static final int CACHE_ENTRIES=4, CACHE_CHARS=512*1024, CACHE_SYMBOLS=12_000;
    private record LexicalKey(String language,String text) {}
    private record LexicalEntry(LocalResult result,int symbols) {}
    private final LinkedHashMap<LexicalKey,LexicalEntry> lexicalCache=new LinkedHashMap<>(4,.75f,true);
    private int cachedChars,cachedSymbols;
    private Future<?> lexicalRequest,renderRequest;
    private long renderGeneration,symbolsGeneration,displayedGeneration=-1;
    private int totalSymbols;
    private boolean rebuilding,collapsed,waitingForLexical,partial;

    OutlineView(Runnable close, java.util.function.BiConsumer<DocumentTab, Symbol> activate) {
        this(close,activate,null);
    }

    OutlineView(Runnable close, java.util.function.BiConsumer<DocumentTab, Symbol> activate,
                java.util.function.Consumer<JButton> dock) {
        this(close,activate,dock,OutlineView::parseLocal);
    }
    OutlineView(Runnable close, java.util.function.BiConsumer<DocumentTab, Symbol> activate,
                java.util.function.Consumer<JButton> dock, BiFunction<String,String,LocalResult> lexicalParser) {
        super(new BorderLayout());
        this.activate = activate;
        this.lexicalParser=Objects.requireNonNull(lexicalParser);
        setName("structurePanel");
        tree.setName("structureTree");
        tree.getAccessibleContext().setAccessibleName("File structure symbols");
        tree.getAccessibleContext().setAccessibleDescription("Use arrow keys to select symbols and Enter to navigate.");
        filter.setName("structureFilter");
        filter.getAccessibleContext().setAccessibleName("Filter file structure");
        fileName.setName("structureFile");
        summary.setName("structureSummary");
        header.setName("structureHeader");
        var controls = new JPanel(new FlowLayout(FlowLayout.RIGHT, 2, 0));
        expand = new JButton();
        expand.setIcon(new CollapseIcon(false, false));
        expand.setToolTipText("Collapse all symbols");
        expand.getAccessibleContext().setAccessibleName("Collapse or expand all symbols");
        expand.addActionListener(e -> {
            collapsed = !collapsed;
            applyExpansion();
            expand.setIcon(new CollapseIcon(collapsed, false));
            expand.setToolTipText(collapsed ? "Expand all symbols" : "Collapse all symbols");
        });
        hide = new JButton();
        hide.setIcon(new CollapseIcon(false, true));
        hide.setToolTipText("Hide Structure");
        hide.getAccessibleContext().setAccessibleName("Hide Structure");
        hide.addActionListener(e -> close.run());
        for (JButton button : List.of(expand, hide)) {
            DockStyle.tool(button);
            controls.add(button);
        }
        if(dock!=null) {
            var pin=new JButton("Dock");
            pin.setToolTipText("Move Structure left, right, bottom or back to Explorer");
            DockStyle.tool(pin);
            pin.addActionListener(e->dock.accept(pin));
            controls.add(pin);
        }
        header.add(title, BorderLayout.CENTER);
        header.add(controls, BorderLayout.EAST);

        var top = new JPanel(new BorderLayout());
        top.add(header, BorderLayout.NORTH);
        var info = new JPanel(new BorderLayout(6, 0));
        fileName.putClientProperty("html.disable", true);
        fileName.setFont(fileName.getFont().deriveFont(Font.BOLD, px(12f)));
        fileName.setIcon(new Glyph("page", 15));
        fileName.setIconTextGap(px(6));
        summary.setFont(summary.getFont().deriveFont(Font.PLAIN, px(11f)));
        info.add(fileName);
        info.add(summary, BorderLayout.EAST);
        details.add(info, BorderLayout.NORTH);
        filter.putClientProperty("JTextField.placeholderText", "Filter symbols...");
        filter.putClientProperty("JTextField.leadingIcon", new Glyph("find", 14));
        filter.setToolTipText("Filter by symbol name or kind");
        filter.getAccessibleContext().setAccessibleName("Filter structure symbols");
        details.add(filter, BorderLayout.CENTER);
        top.add(details, BorderLayout.CENTER);
        add(top, BorderLayout.NORTH);
        add(scroll);
        setMinimumSize(new Dimension(px(0), px(96)));
        DockStyle.tree(tree);
        tree.setLargeModel(true);
        tree.getSelectionModel().setSelectionMode(TreeSelectionModel.SINGLE_TREE_SELECTION);
        scroll.setBorder(BorderFactory.createEmptyBorder());
        var cell = new DockStyle.Row();
        tree.setCellRenderer((t, value, selected, expanded, leaf, row, focus) -> {
            var node = (DefaultMutableTreeNode) value;
            if (!(node.getUserObject() instanceof Symbol symbol))
                return cell.render(t, Objects.toString(node.getUserObject()), null, "", null, selected, false, null);
            return cell.render(t, symbol.name(), new SymbolIcon(symbol.kind()), "L" + (symbol.line() + 1), null,
                    selected, false, symbol.kind() + " " + symbol.name() + " | Line " + (symbol.line() + 1));
        });
        ToolTipManager.sharedInstance().registerComponent(tree);
        Runnable navigateSelected=()->{
            if(!rebuilding && displayedGeneration==generation && tree.getLastSelectedPathComponent() instanceof DefaultMutableTreeNode node
                    && node.getUserObject() instanceof Symbol symbol && document!=null)activate.accept(document,symbol);
        };
        tree.addTreeSelectionListener(e->{
            // Arrow keys browse without immediately stealing focus into the editor.
            if(!(tree.isFocusOwner()&&java.awt.EventQueue.getCurrentEvent() instanceof java.awt.event.KeyEvent))navigateSelected.run();
        });
        tree.getInputMap(JComponent.WHEN_FOCUSED).put(KeyStroke.getKeyStroke("ENTER"),"navigateStructureSymbol");
        tree.getActionMap().put("navigateStructureSymbol",new AbstractAction(){
            @Override public void actionPerformed(java.awt.event.ActionEvent event){navigateSelected.run();}
        });
        filter.getDocument().addDocumentListener(new DocumentListener() {
            public void insertUpdate(DocumentEvent e) { rebuild(); }
            public void removeUpdate(DocumentEvent e) { rebuild(); }
            public void changedUpdate(DocumentEvent e) { rebuild(); }
        });
        rebuild();
    }

    /** The controls use simple vector shapes instead of platform-dependent text glyphs. */
    private record CollapseIcon(boolean collapsed, boolean close) implements Icon {
        public int getIconWidth() { return px(14); }
        public int getIconHeight() { return px(14); }
        public void paintIcon(Component c, Graphics graphics, int x, int y) {
            var g = (Graphics2D) graphics.create();
            g.translate(x, y);g.scale(getIconWidth()/14.0,getIconHeight()/14.0);
            g.setColor(c.getForeground());
            g.setStroke(new BasicStroke(1.5f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            if (close) {
                g.drawLine(3, 3, 11, 11);
                g.drawLine(3, 11, 11, 3);
            } else {
                g.drawRoundRect(2, 2, 10, 10, 3, 3);
                g.drawLine(5, 7, 9, 7);
                if (collapsed) g.drawLine(7, 5, 7, 9);
            }
            g.dispose();
        }
    }
    private record SymbolIcon(String kind) implements Icon {
        public int getIconWidth(){return px(16);} public int getIconHeight(){return px(16);}
        public void paintIcon(Component c,Graphics graphics,int x,int y){
            var g=(Graphics2D)graphics.create();g.translate(x,y);g.scale(getIconWidth()/16.0,getIconHeight()/16.0);x=0;y=0;g.setRenderingHint(RenderingHints.KEY_ANTIALIASING,RenderingHints.VALUE_ANTIALIAS_ON);
            String k=kind.toLowerCase(Locale.ROOT);
            String letter=k.startsWith("class")?"C":k.startsWith("interface")?"I":k.contains("method")||k.contains("function")?"M":k.contains("field")||k.contains("property")||k.contains("variable")?"V":k.contains("enum")?"E":k.contains("namespace")||k.contains("module")?"N":k.contains("heading")?"#":"S";
            Color color=UIManager.getColor(letter.equals("M")?"Frame.secondary":letter.equals("V")?"Frame.number":"Component.accentColor");
            color=DockStyle.readable(color==null?c.getForeground():color,c.getBackground());g.setColor(new Color(color.getRed(),color.getGreen(),color.getBlue(),36));g.fillRoundRect(x+1,y+1,14,14,5,5);g.setColor(color);g.drawRoundRect(x+1,y+1,13,13,5,5);
            g.setFont(new Font(Font.SANS_SERIF,Font.BOLD,10));var metrics=g.getFontMetrics();g.drawString(letter,x+(16-metrics.stringWidth(letter))/2,y+12);g.dispose();
        }
    }

    void applyTheme(Theme theme) {
        SwingUtilities.updateComponentTreeUI(this);
        theme.paintToolPanel(this);
        title.setForeground(DockStyle.readable(theme.color("accent"), theme.color("sidebar")));
        summary.setForeground(DockStyle.muted(theme.color("sidebar")));
        fileName.setForeground(theme.color("foreground"));
        filter.setBackground(theme.color("background"));
        filter.setForeground(theme.color("foreground"));
        filter.setCaretColor(theme.color("caret"));
        header.setBorder(BorderFactory.createCompoundBorder(DockStyle.divider(0, 0, 1, 0),
                BorderFactory.createEmptyBorder(px(4), px(10), px(4), px(7))));
        details.setBorder(BorderFactory.createCompoundBorder(DockStyle.divider(0, 0, 1, 0),
                BorderFactory.createEmptyBorder(px(6), px(10), px(7), px(8))));
        DockStyle.tool(expand);
        DockStyle.tool(hide);
        DockStyle.tree(tree);
        scroll.setBorder(BorderFactory.createEmptyBorder());
        tree.repaint();
    }
    private void cancelTask(Future<?> task){
        if(task!=null){
            task.cancel(true);
            if(task instanceof Runnable queued)worker.remove(queued);
        }
    }
    private void cancelLexical(){cancelTask(lexicalRequest);lexicalRequest=null;waitingForLexical=false;}
    private void cancelRender(){renderGeneration++;cancelTask(renderRequest);renderRequest=null;}
    void cancelPending(){
        generation++;
        cancelLexical();
        cancelRender();
        if(symbolsRequest!=null){symbolsRequest.cancel(false);symbolsRequest=null;}
    }
    void clearLexicalCache(){
        cancelPending();lexicalCache.clear();cachedChars=0;cachedSymbols=0;
        // Release the previously presented document/model as well as the cached lexical results.
        if(!worker.isShutdown())populate(null);
    }
    private void remember(LexicalKey key,LocalResult result,int count){
        if(key==null||key.text().length()>CACHE_CHARS||count>CACHE_SYMBOLS)return;
        var existing=lexicalCache.remove(key);
        if(existing!=null){cachedChars-=key.text().length();cachedSymbols-=existing.symbols();}
        while(!lexicalCache.isEmpty()&&(lexicalCache.size()>=CACHE_ENTRIES
                ||cachedChars+key.text().length()>CACHE_CHARS||cachedSymbols+count>CACHE_SYMBOLS)){
            var iterator=lexicalCache.entrySet().iterator();var eldest=iterator.next();
            cachedChars-=eldest.getKey().text().length();cachedSymbols-=eldest.getValue().symbols();iterator.remove();
        }
        lexicalCache.put(key,new LexicalEntry(result,count));cachedChars+=key.text().length();cachedSymbols+=count;
    }
    void dispose(){clearLexicalCache();worker.shutdownNow();}
    boolean backgroundIdle(){return worker.getActiveCount()==0&&worker.getQueue().isEmpty();}
    void populate(DocumentTab d){
        if(worker.isShutdown())return;
        cancelPending();
        document=d;long request=generation;
        symbols=List.of();totalSymbols=0;partial=false;symbolsGeneration=generation;
        if(d==null){fileName.setText("No file open");fileName.setIcon(new Glyph("page",15));fileName.setToolTipText(null);rebuild();return;}
        fileName.setText(d.title());fileName.setIcon(Glyph.file(d.title(),15));fileName.setToolTipText(d.path==null?d.title():d.path.toString());
        int revision=d.revision;
        var buffer=d.area.getDocument();
        int length=buffer.getLength(), lines=d.area.getLineCount();
        int lastLine=Math.max(0,Math.min(lines,MAX_LINES)-1);
        var rows=buffer.getDefaultRootElement();
        int prefix=Math.min(length,rows.getElement(lastLine).getEndOffset());
        if(prefix>MAX_CHARS)prefix=rows.getElement(rows.getElementIndex(MAX_CHARS)).getStartOffset();
        // Copy only the bounded lexical prefix if no server needs the whole snapshot.
        // A server request and the local parser share one captured editor revision.
        var server=d.server;
        boolean semantic=server!=null&&(server.connectionGeneration()<0||server.supports(ch.framedev.editor.LanguageServers.SemanticOperation.DOCUMENT_SYMBOLS));
        String full=semantic?d.area.getText():null;
        String text;
        try{text=full==null?buffer.getText(0,prefix):full.substring(0,prefix);}
        catch(javax.swing.text.BadLocationException impossible){rebuild();return;}
        String language=d.language;
        boolean clipped=prefix<length;
        // Exact text and language even when a caller changes a document without a revision increment.
        // LSP requests remain live; only standalone lexical fallback is reusable.
        var key=!semantic&&text.length()<=CACHE_CHARS?new LexicalKey(language,text):null;
        var cached=key==null?null:lexicalCache.get(key);
        if(cached!=null){
            publishLocal(cached.result(),clipped,cached.symbols());
        }else if(length<=INLINE_CHARS&&lines<=INLINE_LINES){
            var local=lexicalParser.apply(language,text);int count=count(local.symbols());
            remember(key,local,count);publishLocal(local,clipped,count);
        }else{
            waitingForLexical=true;
            rebuild();
            lexicalRequest=worker.submit(()->{
                var local=lexicalParser.apply(language,text);
                int count=count(local.symbols());
                if(Thread.currentThread().isInterrupted())return;
                SwingUtilities.invokeLater(()->{
                    if(generation!=request||document!=d||d.revision!=revision||!waitingForLexical)return;
                    lexicalRequest=null;
                    remember(key,local,count);publishLocal(local,clipped,count);
                });
            });
        }
        if(!semantic)return;
        var pending=server.query(full,(service,id)->server.supports(ch.framedev.editor.LanguageServers.SemanticOperation.DOCUMENT_SYMBOLS)
                ?service.documentSymbol(new DocumentSymbolParams(id)):java.util.concurrent.CompletableFuture.completedFuture(List.of()));
        symbolsRequest=pending;
        pending.whenComplete((response,error)->SwingUtilities.invokeLater(()->{
            if(symbolsRequest==pending)symbolsRequest=null;
            if(error!=null||response==null||generation!=request||document!=d||d.revision!=revision)return;
            var parsed=new ArrayList<Symbol>();
            for(var item:response){
                if(item.isRight())parsed.add(fromLsp(item.getRight()));
                else {
                    var legacy=flatSymbol(item.getLeft());
                    if(legacy!=null)parsed.add(legacy);
                }
            }
            if(!parsed.isEmpty()){
                cancelLexical();symbols=List.copyOf(parsed);totalSymbols=count(symbols);partial=false;rebuild();
            }
        }));
    }
    private void publishLocal(LocalResult local,boolean clipped,int count){
        waitingForLexical=false;symbols=local.symbols();partial=clipped||local.partial();totalSymbols=count;rebuild();
    }
    // LSP still permits the older flat SymbolInformation response alongside DocumentSymbol.
    @SuppressWarnings("deprecation")
    private static Symbol flatSymbol(SymbolInformation info){
        if(info==null||info.getLocation()==null)return null;
        var pos=info.getLocation().getRange().getStart();
        return new Symbol(info.getName(),Objects.toString(info.getKind(),"Symbol"),pos.getLine(),pos.getCharacter(),List.of());
    }
    private static Symbol fromLsp(DocumentSymbol value){
        var position=(value.getSelectionRange()==null?value.getRange():value.getSelectionRange()).getStart();
        var children=value.getChildren()==null?List.<Symbol>of():value.getChildren().stream().map(OutlineView::fromLsp).toList();
        return new Symbol(value.getName(),Objects.toString(value.getKind(),"Symbol"),position.getLine(),position.getCharacter(),children);
    }
    private static final class Builder {
        final String name,kind;final int line,column,depth;final List<Builder> children=new ArrayList<>();
        Builder(String name,String kind,int line,int column,int depth){this.name=name;this.kind=kind;this.line=line;this.column=column;this.depth=depth;}
        Symbol freeze(){return new Symbol(name,kind,line,column,children.stream().map(Builder::freeze).toList());}
    }
    static List<Symbol> localSymbols(String language,String text){return parseLocal(language,text).symbols();}
    private static LocalResult parseLocal(String language,String text){
        var root=new Builder("","",0,0,-1);var stack=new ArrayDeque<Builder>();stack.push(root);
        String lang=Objects.toString(language,"").toLowerCase(Locale.ROOT);
        int line=0;boolean partial=false;
        var lines=text.lines().iterator();
        while(lines.hasNext()&&line<MAX_LINES){
            if(Thread.currentThread().isInterrupted())throw new CancellationException();
            String raw=lines.next();
            if(raw.length()>MAX_LINE_CHARS){partial=true;line++;continue;}
            String s=raw.strip();int indent=raw.length()-raw.stripLeading().length();
            String name=null,kind=null;int depth=indent;boolean container=false;
            var types=TYPE.matcher(s);var functions=FUNCTION.matcher(s);var methods=METHOD.matcher(s);var heading=HEADING.matcher(s);var key=KEY.matcher(s);var field=FIELD.matcher(s);
            if(lang.equals("markdown")&&heading.find()){name=heading.group(2);kind="Heading";depth=heading.group(1).length();container=true;}
            else if((lang.equals("yaml")||lang.equals("json")||lang.equals("toml"))&&key.find()){name=key.group(1);kind="Property";container=true;}
            else if(types.find()){name=types.group(2);kind=types.group(1);container=true;}
            else if(functions.find()){name=functions.group(2);kind="Function";}
            else if(methods.find()&&!Set.of("if","for","while","switch","catch","synchronized").contains(methods.group(1))){name=methods.group(1);kind="Method";}
            else if(!stack.peek().kind.isBlank()&&field.find()&& !s.contains("(")&&!s.startsWith("return ")&&!s.startsWith("//")){name=field.group(1);kind="Field";}
            if(name!=null){
                while(stack.size()>1&&stack.peek().depth>=depth)stack.pop();
                var node=new Builder(name,kind,line,Math.max(0,raw.indexOf(name)),depth);stack.peek().children.add(node);
                if(container){if(stack.size()<MAX_NESTING)stack.push(node);else partial=true;}
            }
            line++;
        }
        return new LocalResult(root.children.stream().map(Builder::freeze).toList(),partial||lines.hasNext());
    }

    private static DefaultMutableTreeNode node(Symbol symbol,String query){
        if(Thread.currentThread().isInterrupted())throw new CancellationException();
        var result=new DefaultMutableTreeNode(symbol);
        for(var child:symbol.children()){var n=node(child,query);if(n!=null)result.add(n);}
        boolean match=query.isEmpty()||symbol.name().toLowerCase(Locale.ROOT).contains(query)||symbol.kind().toLowerCase(Locale.ROOT).contains(query);
        return match||result.getChildCount()>0?result:null;
    }
    private static DefaultTreeModel buildModel(List<Symbol> symbols,String query){
        var root=new DefaultMutableTreeNode("Outline");
        for(var symbol:symbols){var n=node(symbol,query);if(n!=null)root.add(n);}
        if(root.getChildCount()==0)root.add(new DefaultMutableTreeNode(query.isBlank()?"No symbols found":"No matching symbols"));
        return new DefaultTreeModel(root);
    }
    private void rebuild(){
        if(worker.isShutdown())return;
        cancelRender();
        if(waitingForLexical||symbolsGeneration!=generation){
            var root=new DefaultMutableTreeNode("Outline");root.add(new DefaultMutableTreeNode("Updating symbols..."));
            installModel(new DefaultTreeModel(root),false);
            return;
        }
        var currentSymbols=symbols;
        String query=filter.getText().strip().toLowerCase(Locale.ROOT);
        if(totalSymbols<=INLINE_SYMBOLS){
            installModel(buildModel(currentSymbols,query),true);
            return;
        }
        long request=renderGeneration;
        renderRequest=worker.submit(()->{
            var model=buildModel(currentSymbols,query);
            if(Thread.currentThread().isInterrupted())return;
            SwingUtilities.invokeLater(()->{
                if(renderGeneration!=request)return;
                renderRequest=null;installModel(model,true);
            });
        });
    }
    private void installModel(DefaultTreeModel model,boolean ready){
        rebuilding=true;
        try{
            tree.setModel(model);
            displayedGeneration=ready?generation:-1;
            summary.setText(ready?totalSymbols+" symbols"+(partial?" (partial)":""):"Updating...");
            summary.setToolTipText(partial?"Lexical outline limited to 10,000 lines, 2 MiB, 8 KiB per line and bounded nesting.":null);
            applyExpansion();
        }finally{rebuilding=false;}
    }
    private static int count(List<Symbol> list){return list.stream().mapToInt(s->1+count(s.children())).sum();}
    private void applyExpansion(){
        if(collapsed&&filter.getText().isBlank()){for(int i=tree.getRowCount()-1;i>=0;i--)if(tree.isExpanded(i))tree.collapseRow(i);}
        else for(int i=0;i<tree.getRowCount()&&i<1500;i++){
            var path=tree.getPathForRow(i);
            if(path!=null&&!tree.getModel().isLeaf(path.getLastPathComponent())&&!tree.isExpanded(path))tree.expandPath(path);
        }
    }
}
