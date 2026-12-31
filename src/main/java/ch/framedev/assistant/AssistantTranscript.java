package ch.framedev.assistant;

import org.commonmark.node.*;
import org.commonmark.parser.Parser;
import javax.swing.*;
import javax.swing.text.*;
import java.awt.*;
import java.util.ArrayList;
import java.util.List;

/**
 * Theme-native, read-only assistant transcript. Markdown is rendered as styled
 * text, never HTML or a browser document: links/images cannot load or execute.
 * Only the changed tail is re-rendered as streaming responses arrive.
 */
public final class AssistantTranscript extends JTextPane {
    private static final int LIMIT=250_000, MESSAGE_LIMIT=80_000;
    private static final Parser MARKDOWN=Parser.builder().build();
    private record Message(String role,StringBuilder text,boolean markdown) {}
    private final List<Message> messages=new ArrayList<>();
    private final List<Integer> starts=new ArrayList<>();
    private final javax.swing.Timer refresh=new javax.swing.Timer(90,event->render());
    private final String assistant;
    private int dirty=0, total=0;
    public AssistantTranscript(String assistant){
        this.assistant=assistant;setEditable(false);setName("assistantTranscript");
        getAccessibleContext().setAccessibleName(assistant+" conversation");
        setMargin(new Insets(10,12,10,12));refresh.setRepeats(false);
    }
    /** Start a new user message and an assistant reply. User content stays literal. */
    public void begin(String prompt){add("You",prompt,false);add(assistant,"",true);}
    public void appendAnswer(String text){
        if(text==null||text.isEmpty())return;
        if(messages.isEmpty()||!messages.getLast().role().equals(assistant))add(assistant,"",true);
        int index=messages.size()-1;var current=messages.get(index).text();
        current.append(text);total+=text.length();
        if(current.length()>MESSAGE_LIMIT){int cut=current.length()-MESSAGE_LIMIT;current.delete(0,cut);total-=cut;}
        dirty=Math.min(dirty,index);trim();schedule();
    }
    public void note(String text){if(text!=null&&!text.isBlank())add("Status",text.strip(),false);}
    public void clearConversation(){refresh.stop();messages.clear();starts.clear();dirty=0;total=0;setText("");}
    private void add(String role,String text,boolean markdown){
        if(text.length()>MESSAGE_LIMIT)text=text.substring(text.length()-MESSAGE_LIMIT);
        messages.add(new Message(role,new StringBuilder(text),markdown));total+=text.length();
        dirty=Math.min(dirty,messages.size()-1);trim();schedule();
    }
    private void trim(){
        boolean removed=false;
        while(total>LIMIT||messages.size()>100){total-=messages.removeFirst().text().length();removed=true;}
        if(removed){dirty=0;starts.clear();}
    }
    private void schedule(){if(!refresh.isRunning())refresh.start();}
    /** Immediately render queued chunks, normally after a stream finishes or in tests. */
    public void flush(){refresh.stop();render();}
    private void render(){
        int first=Math.min(dirty,messages.size());if(first==messages.size())return;
        var doc=getStyledDocument();
        try{
            int offset=first<starts.size()?starts.get(first):doc.getLength();
            if(first==0)offset=0;
            doc.remove(offset,doc.getLength()-offset);
            while(starts.size()>first)starts.removeLast();
            for(int i=first;i<messages.size();i++){
                var message=messages.get(i);starts.add(doc.getLength());
                SimpleAttributeSet header=base();StyleConstants.setBold(header,true);StyleConstants.setForeground(header,accent());
                if(i>0)insert("\n",base());
                insert(message.role()+"\n",header);
                if(message.markdown())renderNode(MARKDOWN.parse(message.text().toString()),base(),0);
                else insert(message.text().toString(),base());
                insert("\n",base());
            }
            dirty=messages.size();
            setCaretPosition(doc.getLength());
        }catch(BadLocationException ex){throw new IllegalStateException("Transcript render failed",ex);}
    }
    private SimpleAttributeSet base(){
        var attributes=new SimpleAttributeSet();Font font=getFont();
        StyleConstants.setFontFamily(attributes,font.getFamily());StyleConstants.setFontSize(attributes,font.getSize());
        StyleConstants.setForeground(attributes,getForeground());return attributes;
    }
    private Color accent(){
        Color color=UIManager.getColor("Component.accentColor");
        return color==null?getForeground():color;
    }
    private SimpleAttributeSet code(AttributeSet original){
        var attrs=new SimpleAttributeSet(original);
        StyleConstants.setFontFamily(attrs,Font.MONOSPACED);
        Color bg=getBackground(),fg=getForeground();
        int weight=12;
        StyleConstants.setBackground(attrs,new Color((bg.getRed()*(100-weight)+fg.getRed()*weight)/100,
                (bg.getGreen()*(100-weight)+fg.getGreen()*weight)/100,(bg.getBlue()*(100-weight)+fg.getBlue()*weight)/100));
        return attrs;
    }
    private void insert(String text,AttributeSet attrs)throws BadLocationException{getStyledDocument().insertString(getDocument().getLength(),text,attrs);}
    private void children(Node parent,AttributeSet attrs,int depth)throws BadLocationException{
        for(Node n=parent.getFirstChild();n!=null;n=n.getNext())renderNode(n,attrs,depth);
    }
    private void renderNode(Node node,AttributeSet attrs,int depth)throws BadLocationException{
        if(depth>100)return;
        switch(node){
            case Text t -> insert(t.getLiteral(),attrs);
            case SoftLineBreak ignored -> insert(" ",attrs);
            case HardLineBreak ignored -> insert("\n",attrs);
            case Paragraph p -> {children(p,attrs,depth+1);insert("\n",attrs);}
            case Heading h -> {var style=new SimpleAttributeSet(attrs);StyleConstants.setBold(style,true);StyleConstants.setFontSize(style,getFont().getSize()+Math.max(1,4-h.getLevel()));children(h,style,depth+1);insert("\n",attrs);}
            case Emphasis e -> {var style=new SimpleAttributeSet(attrs);StyleConstants.setItalic(style,true);children(e,style,depth+1);}
            case StrongEmphasis e -> {var style=new SimpleAttributeSet(attrs);StyleConstants.setBold(style,true);children(e,style,depth+1);}
            case Code c -> insert(c.getLiteral(),code(attrs));
            case FencedCodeBlock block -> codeBlock(block.getLiteral(),block.getInfo(),attrs);
            case IndentedCodeBlock block -> codeBlock(block.getLiteral(),"",attrs);
            case BulletList list -> {for(Node item=list.getFirstChild();item!=null;item=item.getNext()){insert("  •  ",attrs);children(item,attrs,depth+1);}}
            case OrderedList list -> {int count=list.getMarkerStartNumber();for(Node item=list.getFirstChild();item!=null;item=item.getNext()){insert("  "+count+++".  ",attrs);children(item,attrs,depth+1);}}
            case BlockQuote quote -> {var style=new SimpleAttributeSet(attrs);StyleConstants.setItalic(style,true);children(quote,style,depth+1);}
            case Link link -> {var style=new SimpleAttributeSet(attrs);StyleConstants.setUnderline(style,true);children(link,style,depth+1);}
            case org.commonmark.node.Image image -> {insert("[Image omitted: ",attrs);children(image,attrs,depth+1);insert("]",attrs);}
            case HtmlInline html -> insert(html.getLiteral(),attrs);
            case HtmlBlock html -> insert(html.getLiteral(),attrs);
            case ThematicBreak ignored -> insert("\n────────────────\n",attrs);
            default -> children(node,attrs,depth+1);
        }
    }
    private void codeBlock(String literal,String language,AttributeSet attrs)throws BadLocationException{
        var style=code(attrs);
        if(language!=null&&!language.isBlank()){var label=new SimpleAttributeSet(style);StyleConstants.setBold(label,true);insert(language.strip()+"\n",label);}
        boolean diff="diff".equalsIgnoreCase(language);
        if(!diff){insert(literal,style);insert("\n",attrs);return;}
        boolean dark=getBackground().getRed()+getBackground().getGreen()+getBackground().getBlue()<384;
        for(String line:literal.split("\\n",-1)){
            var row=new SimpleAttributeSet(style);
            if(line.startsWith("+")&&!line.startsWith("+++"))StyleConstants.setForeground(row,dark?new Color(146,220,158):new Color(23,112,51));
            else if(line.startsWith("-")&&!line.startsWith("---"))StyleConstants.setForeground(row,dark?new Color(255,155,155):new Color(165,38,38));
            insert(line+"\n",row);
        }
    }
}