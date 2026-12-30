package ch.framedev.ui;

import ch.framedev.editor.DocumentTab;
import ch.framedev.theme.Theme;
import java.awt.*;
import java.awt.Color;
import java.awt.event.*;
import java.util.*;
import java.util.List;
import java.util.regex.Pattern;
import javax.swing.*;
import javax.swing.event.*;
import javax.swing.tree.*;
import org.eclipse.lsp4j.*;

/** Project outline: real document symbols when available, lexical fallback otherwise. */
final class OutlineView extends JPanel {
    record Symbol(String name,String kind,int line,int character,List<Symbol> children) {}
    private static final Pattern TYPE=Pattern.compile("\\b(class|interface|enum|record|struct|trait|namespace)\\s+([\\p{L}_$][\\p{L}\\p{N}_$]*)");
    private static final Pattern FUNCTION=Pattern.compile("\\b(def|function|fun|fn)\\s+([\\p{L}_$][\\p{L}\\p{N}_$]*)\\s*\\(");
    private static final Pattern METHOD=Pattern.compile("^(?:[\\w@<>.,?\\[\\]$]+\\s+)+([\\p{L}_$][\\p{L}\\p{N}_$]*)\\s*\\([^;]*\\)\\s*(?:throws [^{]+)?\\{");
    private static final Pattern FIELD=Pattern.compile("^(?:(?:public|private|protected|static|final|volatile|transient|readonly|const|var|let)\\s+)*(?:[\\w<>?.\\[\\]]+\\s+)?([$\\p{L}_][\\p{L}\\p{N}_$]*)\\s*(?:=|;|:)"); 
    private static final Pattern HEADING=Pattern.compile("^(#{1,6})\\s+(.+)");
    private static final Pattern KEY=Pattern.compile("^[\\\"']?([\\p{L}\\p{N}_.$-]+)[\\\"']?\\s*:");
    private final JTextField filter=new JTextField();
    private final JLabel fileName=new JLabel("No file open"), summary=new JLabel("No symbols");
    private final JTree tree=new JTree(new DefaultMutableTreeNode("Symbols"));
    private final JScrollPane scroll=new JScrollPane(tree);
    private final java.util.function.BiConsumer<DocumentTab,Symbol> activate;
    private List<Symbol> symbols=List.of();
    private DocumentTab document;
    private long generation;
    private boolean rebuilding,collapsed;

    OutlineView(Runnable close,java.util.function.BiConsumer<DocumentTab,Symbol> activate){
        super(new BorderLayout(0,4));this.activate=activate;
        var title=new JLabel("OUTLINE");title.setFont(title.getFont().deriveFont(Font.BOLD,11f));
        var controls=new JPanel(new FlowLayout(FlowLayout.RIGHT,2,0));
        var expand=new JButton("−");expand.setToolTipText("Collapse or expand all symbols");
        expand.setMargin(new Insets(1,6,1,6));
        expand.addActionListener(e->{collapsed=!collapsed;applyExpansion();expand.setText(collapsed?"+":"−");});
        var hide=new JButton("×");hide.setMargin(new Insets(1,6,1,6));hide.setToolTipText("Hide Outline");hide.addActionListener(e->close.run());
        controls.add(expand);controls.add(hide);
        var header=new JPanel(new BorderLayout());header.add(title);header.add(controls,BorderLayout.EAST);
        var top=new JPanel(new BorderLayout(4,4));top.setBorder(BorderFactory.createEmptyBorder(6,10,3,8));
        var info=new JPanel(new BorderLayout());fileName.setFont(fileName.getFont().deriveFont(Font.BOLD,12f));info.add(fileName);info.add(summary,BorderLayout.EAST);
        top.add(header,BorderLayout.NORTH);top.add(info,BorderLayout.CENTER);
        filter.putClientProperty("JTextField.placeholderText","Filter symbols…");filter.setToolTipText("Filter by symbol name or kind");
        filter.putClientProperty("JTextField.leadingIcon",new Glyph("find",14));top.add(filter,BorderLayout.SOUTH);
        add(top,BorderLayout.NORTH);add(scroll);
        setMinimumSize(new Dimension(0,96));
        tree.setRootVisible(false);tree.setShowsRootHandles(true);tree.setRowHeight(25);tree.setBorder(BorderFactory.createEmptyBorder(2,5,5,4));tree.setToggleClickCount(2);tree.getSelectionModel().setSelectionMode(TreeSelectionModel.SINGLE_TREE_SELECTION);
        scroll.setBorder(BorderFactory.createEmptyBorder());
        tree.setCellRenderer((t,value,selected,expanded,leaf,row,focus)->{
            var node=(DefaultMutableTreeNode)value;
            if(!(node.getUserObject() instanceof Symbol symbol)) {
                var label=new JLabel(Objects.toString(node.getUserObject()));label.setOpaque(false);label.setForeground(UIManager.getColor("Frame.muted"));return label;
            }
            var cell=new JPanel(new BorderLayout(6,0));cell.setOpaque(true);cell.setBackground(selected?UIManager.getColor("Tree.selectionBackground"):tree.getBackground());
            var name=new JLabel(symbol.name());name.setIcon(new SymbolIcon(symbol.kind()));name.setIconTextGap(7);name.setFont(tree.getFont());name.setForeground(selected?UIManager.getColor("Tree.selectionForeground"):tree.getForeground());
            var line=new JLabel(Integer.toString(symbol.line()+1));line.setFont(tree.getFont().deriveFont(10f));line.setForeground(selected?UIManager.getColor("Tree.selectionForeground"):UIManager.getColor("Frame.muted"));
            cell.add(name);cell.add(line,BorderLayout.EAST);cell.setBorder(BorderFactory.createEmptyBorder(2,3,2,7));cell.setToolTipText(symbol.kind()+" "+symbol.name()+" • Line "+(symbol.line()+1));return cell;
        });
        tree.addTreeSelectionListener(e->{if(!rebuilding&&tree.getLastSelectedPathComponent() instanceof DefaultMutableTreeNode n&&n.getUserObject() instanceof Symbol s&&document!=null)activate.accept(document,s);});
        filter.getDocument().addDocumentListener(new DocumentListener(){public void insertUpdate(DocumentEvent e){rebuild();}public void removeUpdate(DocumentEvent e){rebuild();}public void changedUpdate(DocumentEvent e){rebuild();}});
        rebuild();
    }

    private record SymbolIcon(String kind) implements Icon {
        public int getIconWidth(){return 16;} public int getIconHeight(){return 16;}
        public void paintIcon(Component c,Graphics graphics,int x,int y){
            var g=(Graphics2D)graphics.create();g.setRenderingHint(RenderingHints.KEY_ANTIALIASING,RenderingHints.VALUE_ANTIALIAS_ON);
            String k=kind.toLowerCase(Locale.ROOT);
            String letter=k.startsWith("class")?"C":k.startsWith("interface")?"I":k.contains("method")||k.contains("function")?"M":k.contains("field")||k.contains("property")||k.contains("variable")?"V":k.contains("enum")?"E":k.contains("namespace")||k.contains("module")?"N":k.contains("heading")?"#":"S";
            Color color=UIManager.getColor(letter.equals("M")?"Frame.secondary":letter.equals("V")?"Frame.number":"Component.accentColor");
            if(color==null)color=c.getForeground();g.setColor(new Color(color.getRed(),color.getGreen(),color.getBlue(),48));g.fillRoundRect(x+1,y+1,14,14,5,5);g.setColor(color);g.drawRoundRect(x+1,y+1,13,13,5,5);
            g.setFont(new Font(Font.SANS_SERIF,Font.BOLD,10));var metrics=g.getFontMetrics();g.drawString(letter,x+(16-metrics.stringWidth(letter))/2,y+12);g.dispose();
        }
    }

    void applyTheme(Theme theme){theme.paintToolPanel(this);filter.setBackground(theme.color("background"));summary.setForeground(theme.color("comment"));tree.repaint();}
    void populate(DocumentTab d){
        document=d;long request=++generation;
        if(d==null){symbols=List.of();fileName.setText("No file open");rebuild();return;}
        fileName.setText(d.title());fileName.setToolTipText(d.path==null?d.title():d.path.toString());
        symbols=localSymbols(d.language,d.area.getText());rebuild();
        if(d.server==null)return;
        int revision=d.revision;
        d.server.query(d.area.getText(),(service,id)->service.documentSymbol(new DocumentSymbolParams(id))).whenComplete((response,error)->SwingUtilities.invokeLater(()->{
            if(error!=null||response==null||generation!=request||document!=d||d.revision!=revision)return;
            var parsed=new ArrayList<Symbol>();
            for(var item:response){
                if(item.isRight())parsed.add(fromLsp(item.getRight()));
                else if(item.getLeft()!=null&&item.getLeft().getLocation()!=null){
                    var info=item.getLeft();var pos=info.getLocation().getRange().getStart();
                    parsed.add(new Symbol(info.getName(),Objects.toString(info.getKind(),"Symbol"),pos.getLine(),pos.getCharacter(),List.of()));
                }
            }
            if(!parsed.isEmpty()){symbols=List.copyOf(parsed);rebuild();}
        }));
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
    static List<Symbol> localSymbols(String language,String text){
        var root=new Builder("","",0,0,-1);var stack=new ArrayDeque<Builder>();stack.push(root);
        String lang=Objects.toString(language,"").toLowerCase(Locale.ROOT);
        int line=0;
        for(String raw:text.lines().limit(10000).toList()){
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
                if(container)stack.push(node);
            }
            line++;
        }
        return root.children.stream().map(Builder::freeze).toList();
    }

    private static DefaultMutableTreeNode node(Symbol symbol,String query){
        var result=new DefaultMutableTreeNode(symbol);
        for(var child:symbol.children()){var n=node(child,query);if(n!=null)result.add(n);}
        boolean match=query.isEmpty()||symbol.name().toLowerCase(Locale.ROOT).contains(query)||symbol.kind().toLowerCase(Locale.ROOT).contains(query);
        return match||result.getChildCount()>0?result:null;
    }
    private void rebuild(){
        rebuilding=true;
        try{
            var root=new DefaultMutableTreeNode("Outline");String q=filter.getText().strip().toLowerCase(Locale.ROOT);
            for(var symbol:symbols){var n=node(symbol,q);if(n!=null)root.add(n);}
            if(root.getChildCount()==0)root.add(new DefaultMutableTreeNode(q.isBlank()?"No symbols found":"No matching symbols"));
            tree.setModel(new DefaultTreeModel(root));
            summary.setText(count(symbols)+" symbols");applyExpansion();
        }finally{rebuilding=false;}
    }
    private static int count(List<Symbol> list){return list.stream().mapToInt(s->1+count(s.children())).sum();}
    private void applyExpansion(){
        if(collapsed&&filter.getText().isBlank()){for(int i=tree.getRowCount()-1;i>=0;i--)tree.collapseRow(i);}
        else for(int i=0;i<tree.getRowCount()&&i<1500;i++)tree.expandRow(i);
    }
}

