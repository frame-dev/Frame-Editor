package ch.framedev.assistant;

import org.commonmark.ext.gfm.tables.*;
import org.commonmark.node.*;
import ch.framedev.ui.RichCodeBlock;
import org.commonmark.parser.Parser;
import javax.swing.*;
import javax.swing.text.*;
import java.awt.*;
import java.awt.event.ComponentAdapter;
import java.awt.event.ComponentEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.event.MouseWheelEvent;
import java.util.ArrayList;
import java.util.List;

/**
 * Theme-native, read-only assistant transcript. Markdown is rendered as styled
 * text, never HTML or a browser document: links/images cannot load or execute.
 * Only the changed tail is re-rendered as streaming responses arrive.
 */
// Runtime-only Swing component; Frame persists data, not the live component graph.
@SuppressWarnings("serial")
public final class AssistantTranscript extends JTextPane {
    private static final int LIMIT=250_000, MESSAGE_LIMIT=80_000;
    private static final int MAX_TABLE_COLUMNS=40, MAX_TABLE_CELLS=3000;
    private static final String TABLE=RichCodeBlock.TABLE_ROW, TABLE_HEADER=RichCodeBlock.TABLE_HEADER;
    private static final Parser MARKDOWN=Parser.builder().extensions(List.of(TablesExtension.create())).build();
    private enum Kind { LITERAL, MARKDOWN, ACTIVITY }
    private static final String ACTIVITY_LINK="frame.assistant.activity";
    private static final class Activity {
        final String key, group, summary;
        String status="",lastLabel="";
        boolean expanded, finished;
        Activity(String key,String group,String summary){this.key=key;this.group=group;this.summary=summary;}
    }
    private record Message(String role,StringBuilder text,Kind kind,Activity activity,java.util.Map<Integer,Boolean> codeExpansion) {
        Message(String role,StringBuilder text,Kind kind){this(role,text,kind,null,new java.util.HashMap<>());}
        Message(String role,StringBuilder text,Kind kind,Activity activity){this(role,text,kind,activity,new java.util.HashMap<>());}
    }
    private record CodeToggle(Message message,int ordinal,boolean expanded) {}
    private record TextAnchor(Message message,int offset) {}
    private Message renderingMarkdown;
    private int codeOrdinal;
    private final List<Message> messages=new ArrayList<>();
    private final List<Integer> starts=new ArrayList<>();
    private final javax.swing.Timer refresh=new javax.swing.Timer(90,event->render());
    private final String assistant;
    private int dirty=0, total=0, previousWidth;
    private boolean renderedTables,preserveViewport,rethemeQueued;
    private long viewGeneration,scrollGeneration;
    public AssistantTranscript(String assistant){
        this.assistant=assistant;RichCodeBlock.install(this);setEditable(false);setName("assistantTranscript");
        getAccessibleContext().setAccessibleName(assistant+" conversation");
        addPropertyChangeListener(event->{if(java.util.Set.of("foreground","background","font","selectionColor","selectedTextColor").contains(event.getPropertyName()))themeChanged();});
        setMargin(new Insets(10,12,10,12));refresh.setRepeats(false);
        // A read-only transcript must not jump to the caret whenever a streaming
        // document update arrives while the user is reading earlier output.
        if(getCaret() instanceof DefaultCaret caret)caret.setUpdatePolicy(DefaultCaret.NEVER_UPDATE);
        enableEvents(AWTEvent.MOUSE_WHEEL_EVENT_MASK);
        addMouseListener(new MouseAdapter(){
            @Override public void mouseClicked(MouseEvent e){
                if(SwingUtilities.isLeftMouseButton(e)&&e.getClickCount()==1&&getSelectionStart()==getSelectionEnd())
                    toggleActivityAt(viewToModel2D(e.getPoint()));
            }
        });
        addMouseMotionListener(new MouseAdapter(){
            @Override public void mouseMoved(MouseEvent e){
                int offset=viewToModel2D(e.getPoint());
                boolean fold=offset>=0&&offset<getDocument().getLength()
                        &&getStyledDocument().getCharacterElement(offset).getAttributes().getAttribute(ACTIVITY_LINK)!=null;
                setCursor(Cursor.getPredefinedCursor(fold?Cursor.HAND_CURSOR:Cursor.TEXT_CURSOR));
            }
        });
        getInputMap().put(KeyStroke.getKeyStroke("ENTER"),"frame.toggleActivity");
        getActionMap().put("frame.toggleActivity",new AbstractAction(){
            @Override public void actionPerformed(java.awt.event.ActionEvent e){toggleActivityAt(getCaretPosition());}
        });
        addComponentListener(new ComponentAdapter(){
            @Override public void componentResized(ComponentEvent event){
                // Reflow tables when the workbench is docked/resized, without
                // needlessly re-parsing prose on ordinary viewport changes.
                if(Math.abs(availableWidth()-previousWidth)>2){
                    dirty=0;schedule();
                }
            }
        });
    }
    /** Styled document runs have explicit colors. Re-render retained messages when the
     * workbench changes its palette, including detached tools painted after updateUI. */
    @Override public void updateUI(){
        super.updateUI();
        if(messages!=null)themeChanged();
    }
    private void themeChanged(){
        if(rethemeQueued)return;
        rethemeQueued=true;
        SwingUtilities.invokeLater(()->{
            try{
                if(getBackground()!=null&&getForeground()!=null){
                    Color selected=RichCodeBlock.readable(getForeground(),getSelectionColor());
                    if(!selected.equals(getSelectedTextColor()))setSelectedTextColor(selected);
                }
                if(!messages.isEmpty()){preserveViewport=true;dirty=0;flush();}
            }finally{rethemeQueued=false;}
        });
    }
    /** Start a new user message and an assistant reply. User content stays literal. */
    public void begin(String prompt){add("You",prompt,Kind.LITERAL);add(assistant,"",Kind.MARKDOWN);}
    public void appendAnswer(String text){
        if(text==null||text.isEmpty())return;
        if(messages.isEmpty()||messages.getLast().kind()!=Kind.MARKDOWN)add(assistant,"",Kind.MARKDOWN);
        appendLast(text);
    }
    /** Stream literal action details; callers may provide a stable item key for interleaved actions. */
    public void appendActivity(String label,String text){appendActivity("",label,text);}
    public void appendActivity(String key,String label,String text){
        if(text==null||text.isEmpty())return;
        label=cleanLabel(label);
        key=key==null?"":key;
        if(key.length()>256)key=key.substring(0,256);
        // Don't leave an empty answer heading before an action-only reply.
        if(!messages.isEmpty()&&messages.getLast().kind()==Kind.MARKDOWN&&messages.getLast().text().isEmpty()){
            messages.removeLast();dirty=Math.min(dirty,messages.size());
        }
        String group=group(label);
        boolean start=isStart(label),finish=isFinish(label);
        int index=findActivity(key,group,label,start);
        if(index<0){
            var a=new Activity(key,group,summary(label,text));
            var message=new Message(label,new StringBuilder(),Kind.ACTIVITY,a);
            messages.add(message);index=messages.size()-1;
        }
        Message message=messages.get(index);
        Activity activity=message.activity();
        if(start&&!activity.finished)activity.status="Running";
        if(finish){
            activity.finished=true;
            activity.status=label.startsWith("File changes")?shorten(label.substring("File changes".length()).replaceFirst("^[\\s\\p{Punct}\\p{S}]+","").strip(),45):
                    shorten(text.strip().replaceAll("\\s+"," "),92);
        }
        // Output chunks stay together, even when several tool items are
        // interleaved. The original command and its full output are selectable
        // literal text only after an explicit expansion.
        String details=text;
        if(finish)details=label+": "+text;
        if(!activity.lastLabel.equals(label)&&!message.text().isEmpty()
                &&message.text().charAt(message.text().length()-1)!='\n')
            details="\n"+details;
        activity.lastLabel=label;
        appendTo(index,details);
    }
    private static String cleanLabel(String label){
        label=label==null?"Activity":label.replaceAll("[\\p{Cntrl}\\p{Zl}\\p{Zp}]"," ").strip();
        return label.isBlank()?"Activity":shorten(label,100);
    }
    private static boolean isStart(String label){
        return switch(label){case "Running command","Editing files","Using tool","Searching web"->true;default->false;};
    }
    private static boolean isFinish(String label){
        return label.equals("Command finished")||label.equals("Tool finished")||label.equals("Web search finished")
                ||label.startsWith("File changes");
    }
    private static String group(String label){
        return switch(label){
            case "Running command","Command output","Command finished"->"Command";
            case "Using tool","Tool output","Tool finished"->"Tool";
            case "Editing files","File change output"->"Files";
            case "Searching web","Web search finished"->"Web search";
            default->label.startsWith("File changes")?"Files":label;
        };
    }
    private int findActivity(String key,String group,String label,boolean start){
        for(int i=messages.size()-1;i>=0;i--){
            Message m=messages.get(i);
            if(m.kind()==Kind.LITERAL&&m.role().equals("You"))break;
            Activity a=m.activity();if(a==null)continue;
            if(!key.isBlank()){if(a.key.equals(key))return i;continue;}
            if(!a.key.isBlank()||!a.group.equals(group))continue;
            if(!start&&!a.finished&&(i==messages.size()-1||!label.equals(group)||group.equals("Command")))return i;
            break;
        }
        return -1;
    }
    private static String summary(String label,String text){
        String clean=text.strip().replaceAll("\\s+"," ");
        if(label.equals("Running command")||label.equals("Command")){
            // Codex sometimes reports the whole absolute launcher path; the
            // shell payload is more useful in the narrow collapsed row.
            var wrapped=java.util.regex.Pattern.compile("(?i)\\s-(?:command|c)\\s+").matcher(clean);
            if(wrapped.find()&&wrapped.end()<clean.length())clean=clean.substring(wrapped.end());
            return shorten(clean,112);
        }
        if(label.equals("Editing files")||label.startsWith("File changes"))
            return "Files changed";
        if(label.equals("Using tool")||label.equals("Tool finished")||label.equals("Searching web"))
            return shorten(clean,112);
        return label;
    }
    // ASCII remains legible even in fonts without disclosure triangles.
    private static String disclosure(boolean expanded){return expanded?"[-]  ":"[+]  ";}
    private static String shorten(String text,int limit){
        if(text.length()<=limit)return text;
        int cut=limit-1;if(Character.isHighSurrogate(text.charAt(cut-1)))cut--;
        return text.substring(0,cut)+"\u2026";
    }
    private void appendTo(int index,String text){
        var current=messages.get(index).text();
        current.append(text);total+=text.length();
        if(current.length()>MESSAGE_LIMIT){int cut=current.length()-MESSAGE_LIMIT;current.delete(0,cut);total-=cut;}
        dirty=Math.min(dirty,index);trim();schedule();
    }
    /** Testable keyboard/mouse target; the attribute is host-created, not user Markdown. */
    boolean toggleActivityAt(int offset){
        if(offset<0||offset>=getDocument().getLength())return false;
        Object value=getStyledDocument().getCharacterElement(offset).getAttributes().getAttribute(ACTIVITY_LINK);
        for(int i=0;i<messages.size();i++){
            Message message=messages.get(i);
            if(value instanceof Activity a&&message.activity()==a){
                a.expanded=!a.expanded;preserveViewport=true;dirty=Math.min(dirty,i);flush();return true;
            }
            if(value instanceof CodeToggle code&&message==code.message()){
                message.codeExpansion().put(code.ordinal(),!code.expanded());
                preserveViewport=true;dirty=Math.min(dirty,i);flush();return true;
            }
        }
        return false;
    }
    @Override public boolean getScrollableTracksViewportWidth(){return true;}
    @Override protected void processMouseWheelEvent(MouseWheelEvent event){
        super.processMouseWheelEvent(event);
        if(event.isConsumed()||event.isControlDown())return;
        JScrollPane scroll=(JScrollPane)SwingUtilities.getAncestorOfClass(JScrollPane.class,this);
        if(scroll!=null&&scroll.isWheelScrollingEnabled()){
            scrollGeneration++;
            scroll.dispatchEvent(SwingUtilities.convertMouseEvent(this,event,scroll));
            event.consume();
        }
    }
    private void appendLast(String text){
        appendTo(messages.size()-1,text);
    }
    public void note(String text){if(text!=null&&!text.isBlank())add("Status",text.strip(),Kind.LITERAL);}
    public void clearConversation(){refresh.stop();messages.clear();starts.clear();dirty=0;total=0;renderedTables=false;viewGeneration++;setText("");}
    private void add(String role,String text,Kind kind){
        if(text.length()>MESSAGE_LIMIT)text=text.substring(text.length()-MESSAGE_LIMIT);
        messages.add(new Message(role,new StringBuilder(text),kind));total+=text.length();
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
    /** Rescale the rendered conversation, including existing Markdown and code, without changing its content. */
    public void setTextFontSize(float size){
        if(!Float.isFinite(size)||size<6||size>72)throw new IllegalArgumentException("Invalid transcript font size");
        setFont(getFont().deriveFont(size));dirty=0;flush();
    }
    private void render(){
        int first=Math.min(dirty,messages.size());if(first==messages.size())return;
        var doc=getStyledDocument();
        int selectedStart=getSelectionStart(),selectedEnd=getSelectionEnd();
        TextAnchor startAnchor=anchor(selectedStart),endAnchor=anchor(selectedEnd);
        String selectedText=getSelectedText();
        JViewport viewport=(JViewport)SwingUtilities.getAncestorOfClass(JViewport.class,this);
        Point previous=viewport==null?null:viewport.getViewPosition();
        boolean nearBottom=viewport==null?getCaretPosition()==doc.getLength():
                previous.y+viewport.getExtentSize().height>=viewport.getViewSize().height-32;
        boolean follow=!preserveViewport&&selectedStart==selectedEnd&&nearBottom;
        preserveViewport=false;
        long renderGeneration=++viewGeneration, wheelGeneration=scrollGeneration;
        try{
            int offset=first<starts.size()?starts.get(first):doc.getLength();
            if(first==0){offset=0;renderedTables=false;}
            previousWidth=availableWidth();
            doc.remove(offset,doc.getLength()-offset);
            doc.setParagraphAttributes(doc.getLength(),0,new SimpleAttributeSet(),true);
            while(starts.size()>first)starts.removeLast();
            for(int i=first;i<messages.size();i++){
                var message=messages.get(i);starts.add(doc.getLength());
                if(message.kind()==Kind.ACTIVITY){renderActivity(message);continue;}
                SimpleAttributeSet header=base();StyleConstants.setBold(header,true);StyleConstants.setForeground(header,accent());
                if(i>0&&messages.get(i-1).kind()!=Kind.ACTIVITY)insert("\n",base());
                int headerStart=doc.getLength();
                insert(message.role()+"\n",header);
                paragraph(headerStart,0,3,3);
                switch(message.kind()){
                    case MARKDOWN -> {
                        renderingMarkdown=message;codeOrdinal=0;
                        try{renderNode(MARKDOWN.parse(message.text().toString()),base(),0);}
                        finally{renderingMarkdown=null;}
                    }
                    case LITERAL -> insert(message.text().toString(),base());
                    default -> { }
                }
                insert("\n",base());
            }
            dirty=messages.size();
            if(follow)getCaret().setDot(doc.getLength());
            else restoreSelection(startAnchor,endAnchor,selectedStart,selectedEnd,selectedText);
            if(viewport!=null){
                // Let Swing reflow the native paragraphs first; apply the view
                // position after layout without pulling the reader to the end.
                SwingUtilities.invokeLater(()->{
                    if(viewGeneration!=renderGeneration||scrollGeneration!=wheelGeneration
                            ||viewport.getView()!=this)return;
                    int bottom=Math.max(0,getPreferredSize().height-viewport.getExtentSize().height);
                    viewport.setViewPosition(new Point(0,follow?bottom:Math.min(previous.y,bottom)));
                });
            }
        }catch(BadLocationException ex){throw new IllegalStateException("Transcript render failed",ex);}
    }
    private TextAnchor anchor(int offset){
        for(int i=Math.min(starts.size(),messages.size())-1;i>=0;i--)
            if(starts.get(i)<=offset)return new TextAnchor(messages.get(i),offset-starts.get(i));
        return null;
    }
    private int messageIndex(Message target){
        if(target!=null)for(int i=0;i<messages.size();i++)if(messages.get(i)==target)return i;
        return -1;
    }
    private int resolve(TextAnchor anchor,int fallback){
        if(anchor==null)return Math.min(fallback,length());
        int index=messageIndex(anchor.message());
        if(index<0)return Math.min(fallback,length());
        int start=starts.get(index),end=index+1<starts.size()?starts.get(index+1):length();
        return Math.min(end,start+Math.max(0,anchor.offset()));
    }
    private void restoreSelection(TextAnchor startAnchor,TextAnchor endAnchor,int oldStart,int oldEnd,String oldText)
            throws BadLocationException {
        int start=resolve(startAnchor,oldStart),end=resolve(endAnchor,oldEnd);
        if(oldText==null||oldText.isEmpty()){getCaret().setDot(start);return;}
        var doc=getStyledDocument();
        if(end>=start&&end-start==oldText.length()&&oldText.equals(doc.getText(start,end-start))){select(start,end);return;}
        // Wrapping/reflow or expansion of an earlier group can shift selection
        // offsets. Find the original literal inside its own message, never
        // accidentally select unrelated text if the selected section is folded.
        if(startAnchor!=null&&endAnchor!=null&&startAnchor.message()==endAnchor.message()){
            int index=messageIndex(startAnchor.message());
            if(index>=0){
                int base=starts.get(index),limit=index+1<starts.size()?starts.get(index+1):length();
                String rendered=doc.getText(base,limit-base);
                int relative=Math.min(rendered.length(),Math.max(0,start-base));
                int before=rendered.lastIndexOf(oldText,relative),after=rendered.indexOf(oldText,relative);
                int found=before<0?after:after<0?before:relative-before<=after-relative?before:after;
                if(found>=0){select(base+found,base+found+oldText.length());return;}
            }
        }
        getCaret().setDot(start);
    }
    private String fitLine(String value,Font font,int width){
        FontMetrics metrics=getFontMetrics(font);
        if(metrics.stringWidth(value)<=width)return value;
        String suffix="\u2026";
        int count=value.codePointCount(0,value.length()),low=0,high=count;
        while(low<high){
            int mid=(low+high+1)/2;
            String candidate=value.substring(0,value.offsetByCodePoints(0,mid))+suffix;
            if(metrics.stringWidth(candidate)<=width)low=mid;else high=mid-1;
        }
        return value.substring(0,value.offsetByCodePoints(0,low))+suffix;
    }
    private static String actionTitle(Activity activity){
        if(!activity.group.equals("Command"))return switch(activity.group){
            case "Files" -> "File changes";
            case "Tool" -> "Tool activity";
            case "Web search" -> "Web search";
            default -> activity.group;
        };
        String command=activity.summary.strip().toLowerCase(java.util.Locale.ROOT);
        if(command.matches(".*\\b(mvn|mvnw|gradle|gradlew)(\\.cmd|\\.bat)?\\b.*"))return "Build / test";
        if(command.matches(".*\\bgit\\b.*"))return "Git command";
        if(command.matches(".*\\b(get-content|cat|head|tail)\\b.*"))return "Read file";
        if(command.matches(".*\\b(get-childitem|ls|dir)\\b.*"))return "List files";
        return "Shell command";
    }
    private void renderActivity(Message message)throws BadLocationException{
        Activity activity=message.activity();
        int start=length(),width=availableWidth()-24;
        var title=base();StyleConstants.setBold(title,true);StyleConstants.setForeground(title,blended(getForeground(),90));
        title.addAttribute(ACTIVITY_LINK,activity);
        var status=base();StyleConstants.setForeground(status,blended(getForeground(),70));status.addAttribute(ACTIVITY_LINK,activity);
        String label=disclosure(activity.expanded)+actionTitle(activity);
        String state=activity.status;
        if(!state.isBlank()){
            var exit=java.util.regex.Pattern.compile("(?i)\\bexit\\s+(-?\\d+)").matcher(state);
            if(exit.find()){
                state="exit "+exit.group(1);
                boolean successful=exit.group(1).equals("0");
                boolean dark=getBackground().getRed()+getBackground().getGreen()+getBackground().getBlue()<384;
                StyleConstants.setForeground(status,readable(successful?(dark?new Color(151,205,164):new Color(35,111,62)):(dark?new Color(255,165,165):new Color(170,47,47))));
            }
        }
        Font bold=getFont().deriveFont(Font.BOLD);
        String suffix=state.isBlank()?"":"  \u00B7  "+fitLine(state,getFont(),Math.max(32,width/3));
        label=fitLine(label,bold,Math.max(25,width-getFontMetrics(getFont()).stringWidth(suffix)-4));
        insert(label,title);insert(suffix,status);insert("\n",title);
        activityParagraph(start,false);
        if(!activity.summary.isBlank()&&!activity.summary.equals(actionTitle(activity))){
            int previewStart=length();
            var preview=base();StyleConstants.setFontFamily(preview,Font.MONOSPACED);
            StyleConstants.setFontSize(preview,Math.max(6,getFont().getSize()-1));
            StyleConstants.setForeground(preview,blended(getForeground(),72));preview.addAttribute(ACTIVITY_LINK,activity);
            Font mono=new Font(Font.MONOSPACED,Font.PLAIN,StyleConstants.getFontSize(preview));
            insert(fitLine(activity.summary,mono,Math.max(20,width-12))+"\n",preview);
            activityParagraph(previewStart,true);
        }
        if(activity.expanded){
            RichCodeBlock.append(this,message.text().toString(),"details",base());
        }
    }
    private void activityParagraph(int start,boolean preview){
        var style=new SimpleAttributeSet();
        style.addAttribute(RichCodeBlock.ACTIVITY_ROW,true);
        style.addAttribute(RichCodeBlock.ACTIVITY_PREVIEW,preview);
        StyleConstants.setLeftIndent(style,preview?16:6);
        StyleConstants.setRightIndent(style,6);
        StyleConstants.setSpaceAbove(style,preview?0:5);
        StyleConstants.setSpaceBelow(style,preview?5:1);
        applyParagraph(start,style);
    }
    private SimpleAttributeSet base(){
        var attributes=new SimpleAttributeSet();Font font=getFont();
        StyleConstants.setFontFamily(attributes,font.getFamily());StyleConstants.setFontSize(attributes,font.getSize());
        StyleConstants.setForeground(attributes,readable(getForeground()));return attributes;
    }
    private Color accent(){
        Color color=UIManager.getColor("Component.accentColor");
        return readable(color==null?getForeground():color);
    }
    private Color blended(Color foreground,int weight){
        Color bg=getBackground();
        return readable(RichCodeBlock.blend(bg,foreground,weight));
    }
    private Color readable(Color foreground){
        Color bg=getBackground();
        // Code spans, prose and headers may sit on softly tinted table or
        // activity cards. Ensure the semantic text meets the contrast minimum
        // against both the plain pane and the strongest of those surfaces.
        Color result=RichCodeBlock.readable(foreground,bg);
        Color tint=RichCodeBlock.blend(bg,getForeground(),9);
        result=RichCodeBlock.readable(result,tint);
        return RichCodeBlock.readable(result,bg);
    }
    private SimpleAttributeSet code(AttributeSet original){
        var attrs=new SimpleAttributeSet(original);
        StyleConstants.setFontFamily(attrs,Font.MONOSPACED);
        StyleConstants.setForeground(attrs,blended(accent(),78));
        return attrs;
    }
    private int length(){return getDocument().getLength();}
    private int availableWidth(){
        Insets insets=getInsets();
        return Math.max(100,(getWidth()>0?getWidth():480)-insets.left-insets.right);
    }
    private void insert(String text,AttributeSet attrs)throws BadLocationException{getStyledDocument().insertString(length(),text,attrs);}
    private void paragraph(int start,float indent,float above,float below){
        var style=new SimpleAttributeSet();
        StyleConstants.setLeftIndent(style,indent);StyleConstants.setSpaceAbove(style,above);StyleConstants.setSpaceBelow(style,below);
        applyParagraph(start,style);
    }
    private void applyParagraph(int start,AttributeSet style){
        var doc=getStyledDocument();int end=length();
        if(end>start)doc.setParagraphAttributes(start,end-start,style,true);
        doc.setParagraphAttributes(end,0,new SimpleAttributeSet(),true);
    }
    private void children(Node parent,AttributeSet attrs,int depth)throws BadLocationException{
        for(Node n=parent.getFirstChild();n!=null;n=n.getNext())renderNode(n,attrs,depth);
    }
    private void renderNode(Node node,AttributeSet attrs,int depth)throws BadLocationException{
        if(depth>100)return;
        switch(node){
            case Text t -> insert(t.getLiteral(),attrs);
            case SoftLineBreak ignored -> insert(" ",attrs);
            case HardLineBreak ignored -> insert("\n",attrs);
            case Paragraph p -> {int start=length();children(p,attrs,depth+1);insert("\n",attrs);paragraph(start,0,0,6);}
            case Heading h -> {
                int start=length();
                var style=new SimpleAttributeSet(attrs);StyleConstants.setBold(style,true);
                StyleConstants.setFontSize(style,getFont().getSize()+Math.max(1,9-2*h.getLevel()));
                children(h,style,depth+1);insert("\n",style);paragraph(start,0,7,4);
            }
            case Emphasis e -> {var style=new SimpleAttributeSet(attrs);StyleConstants.setItalic(style,true);children(e,style,depth+1);}
            case StrongEmphasis e -> {var style=new SimpleAttributeSet(attrs);StyleConstants.setBold(style,true);children(e,style,depth+1);}
            case Code c -> insert(c.getLiteral(),code(attrs));
            case FencedCodeBlock block -> renderCode(block.getLiteral(),block.getInfo(),attrs);
            case IndentedCodeBlock block -> renderCode(block.getLiteral(),"",attrs);
            case BulletList list -> renderList(list,attrs,depth);
            case OrderedList list -> renderList(list,attrs,depth);
            case BlockQuote quote -> {
                var style=new SimpleAttributeSet(attrs);StyleConstants.setItalic(style,true);
                StyleConstants.setForeground(style,blended(getForeground(),85));
                int start=length();children(quote,style,depth+1);
                var doc=getStyledDocument();var root=doc.getDefaultRootElement();
                // Indent prose while preserving nested code/table paragraph styles.
                for(int i=root.getElementIndex(start);i<=root.getElementIndex(Math.max(start,length()-1));i++){
                    Element p=root.getElement(i);
                    if(Boolean.TRUE.equals(p.getAttributes().getAttribute(RichCodeBlock.BLOCK))
                            ||Boolean.TRUE.equals(p.getAttributes().getAttribute(TABLE)))continue;
                    var indent=new SimpleAttributeSet();
                    StyleConstants.setLeftIndent(indent,StyleConstants.getLeftIndent(p.getAttributes())+12);
                    doc.setParagraphAttributes(p.getStartOffset(),Math.min(length(),p.getEndOffset())-p.getStartOffset(),indent,false);
                }
            }
            case Link link -> {
                var style=new SimpleAttributeSet(attrs);StyleConstants.setUnderline(style,true);
                StyleConstants.setForeground(style,accent());children(link,style,depth+1);
            }
            case org.commonmark.node.Image image -> {insert("[Image omitted: ",attrs);children(image,attrs,depth+1);insert("]",attrs);}
            case HtmlInline html -> insert(html.getLiteral(),attrs);
            case HtmlBlock html -> insert(html.getLiteral(),attrs);
            case ThematicBreak ignored -> {
                int start=length();var style=new SimpleAttributeSet(attrs);
                StyleConstants.setForeground(style,blended(getForeground(),40));
                insert("────────────────\n",style);paragraph(start,0,5,5);
            }
            case TableBlock table -> renderTable(table,attrs,depth);
            default -> children(node,attrs,depth+1);
        }
    }
    private void renderCode(String literal,String info,AttributeSet attrs)throws BadLocationException{
        if(renderingMarkdown==null){RichCodeBlock.append(this,literal,info,attrs);return;}
        int ordinal=codeOrdinal++;
        int lines=literal.isEmpty()?0:(int)literal.chars().filter(c->c=='\n').count()+(literal.endsWith("\n")?0:1);
        boolean expanded=renderingMarkdown.codeExpansion().getOrDefault(ordinal,lines<=6&&literal.length()<=240);
        String language=RichCodeBlock.language(info);if(language.isBlank())language="code";
        String title=disclosure(expanded)+language+(expanded?"":"  \u00B7  "+lines+(lines==1?" line":" lines"));
        var header=new SimpleAttributeSet();
        header.addAttribute(ACTIVITY_LINK,new CodeToggle(renderingMarkdown,ordinal,expanded));
        RichCodeBlock.append(this,literal,info,attrs,title,header,expanded);
    }
    private void renderList(ListBlock list,AttributeSet attrs,int depth)throws BadLocationException{
        int level=0;for(Node parent=list.getParent();parent!=null;parent=parent.getParent())if(parent instanceof ListBlock)level++;
        float indent=Math.min(level,8)*16f;
        int count=list instanceof OrderedList ordered?ordered.getMarkerStartNumber():0;
        for(Node item=list.getFirstChild();item!=null;item=item.getNext()){
            String marker=list instanceof OrderedList?count+++".  ":"•  ";
            boolean first=true;
            for(Node block=item.getFirstChild();block!=null;block=block.getNext()){
                if(block instanceof Paragraph p){
                    int start=length();
                    if(first){
                        String task=taskMarker(p);
                        if(task!=null){marker=task+"  ";var checkStyle=new SimpleAttributeSet(attrs);StyleConstants.setBold(checkStyle,true);StyleConstants.setForeground(checkStyle,accent());insert("  "+marker,checkStyle);renderTaskParagraph(p,attrs,depth+1);}
                        else{insert("  "+marker,attrs);children(p,attrs,depth+1);}
                    }else children(p,attrs,depth+1);
                    insert("\n",attrs);
                    var layout=new SimpleAttributeSet();
                    float hanging=getFontMetrics(getFont()).stringWidth("  "+marker);
                    StyleConstants.setLeftIndent(layout,indent+hanging);
                    StyleConstants.setFirstLineIndent(layout,first?-hanging:0);
                    StyleConstants.setSpaceBelow(layout,list.isTight()?2:5);
                    applyParagraph(start,layout);
                }else{
                    if(first){int start=length();insert("  "+marker+"\n",attrs);paragraph(start,indent,0,2);}
                    renderNode(block,attrs,depth+1);
                }
                first=false;
            }
        }
    }
    private static String taskMarker(Paragraph p){
        if(!(p.getFirstChild() instanceof Text text))return null;
        String s=text.getLiteral();
        if(s.startsWith("[ ] "))return "[ ]";
        if(s.startsWith("[x] ")||s.startsWith("[X] "))return "[x]";
        return null;
    }
    private void renderTaskParagraph(Paragraph p,AttributeSet attrs,int depth)throws BadLocationException{
        // Only the first literal marker is replaced; other inline Markdown stays styled.
        Text marker=(Text)p.getFirstChild();insert(marker.getLiteral().substring(4),attrs);
        for(Node n=marker.getNext();n!=null;n=n.getNext())renderNode(n,attrs,depth);
    }

    private void renderTable(TableBlock table,AttributeSet attrs,int depth)throws BadLocationException{
        renderedTables=true;
        List<List<TableCell>> rows=new ArrayList<>();int cells=0;boolean omitted=false;
        for(Node section=table.getFirstChild();section!=null;section=section.getNext()){
            for(Node row=section.getFirstChild();row!=null;row=row.getNext()){
                if(!(row instanceof TableRow))continue;
                List<TableCell> contents=new ArrayList<>();
                for(Node cell=row.getFirstChild();cell!=null;cell=cell.getNext()){
                    if(cell instanceof TableCell tc){
                        if(contents.size()>=MAX_TABLE_COLUMNS){omitted=true;break;}
                        contents.add(tc);
                    }
                }
                if(cells+contents.size()>MAX_TABLE_CELLS){omitted=true;break;}
                if(!contents.isEmpty()){rows.add(contents);cells+=contents.size();}
            }
            if(cells>=MAX_TABLE_CELLS){omitted=true;break;}
        }
        if(rows.isEmpty())return;
        int columns=rows.getFirst().size();
        var widths=new int[columns];
        Font font=getFont();FontMetrics normal=getFontMetrics(font),bold=getFontMetrics(font.deriveFont(Font.BOLD));
        int gap=Math.max(18,normal.charWidth(' ')*4);
        for(var row:rows)for(int c=0;c<Math.min(columns,row.size());c++){
            TableCell cell=row.get(c);
            // Measure conservatively in both prose and monospace; avoid tab
            // collisions even when code spans and bold headers share a row.
            String text=plain(cell,0).replace('\t',' ');
            int width=Math.max(Math.max(normal.stringWidth(text),bold.stringWidth(text)),
                    getFontMetrics(new Font(Font.MONOSPACED,Font.BOLD,font.getSize())).stringWidth(text));
            widths[c]=Math.max(widths[c],Math.max(8,width)+gap);
        }
        int width=8;for(int w:widths)width+=w;
        if(width<=availableWidth())renderAlignedRows(rows,columns,widths,attrs,depth);
        else renderStackedRows(rows,columns,attrs,depth);
        if(omitted){insert("[Additional table cells omitted from the bounded transcript]\n",attrs);}
    }
    private static String plain(Node node,int depth){
        if(depth>100)return "";
        if(node instanceof Text t)return t.getLiteral();
        if(node instanceof Code c)return c.getLiteral();
        if(node instanceof HtmlInline h)return h.getLiteral();
        if(node instanceof org.commonmark.node.Image){StringBuilder alt=new StringBuilder();for(Node n=node.getFirstChild();n!=null;n=n.getNext())alt.append(plain(n,depth+1));return "[Image omitted: "+alt+"]";}
        if(node instanceof SoftLineBreak||node instanceof HardLineBreak)return " ";
        StringBuilder value=new StringBuilder();
        for(Node n=node.getFirstChild();n!=null;n=n.getNext())value.append(plain(n,depth+1));
        return value.toString();
    }
    private SimpleAttributeSet tableText(AttributeSet attrs,boolean header){
        var style=new SimpleAttributeSet(attrs);
        if(header){StyleConstants.setBold(style,true);StyleConstants.setForeground(style,accent());}
        return style;
    }
    private void renderAlignedRows(List<List<TableCell>> rows,int columns,int[] widths,AttributeSet attrs,int depth)throws BadLocationException{
        TabStop[] tabs=new TabStop[columns];
        int left=8;int gap=Math.max(18,getFontMetrics(getFont()).charWidth(' ')*4);
        for(int c=0;c<columns;c++){
            TableCell.Alignment alignment=rows.getFirst().get(c).getAlignment();
            tabs[c]=switch(alignment==null?TableCell.Alignment.LEFT:alignment){
                case LEFT -> new TabStop(left,TabStop.ALIGN_LEFT,TabStop.LEAD_NONE);
                case CENTER -> new TabStop(left+(widths[c]-gap)/2f,TabStop.ALIGN_CENTER,TabStop.LEAD_NONE);
                case RIGHT -> new TabStop(left+widths[c]-gap/2f,TabStop.ALIGN_RIGHT,TabStop.LEAD_NONE);
            };
            left+=widths[c];
        }
        for(int r=0;r<rows.size();r++){
            var row=rows.get(r);int start=length();boolean header=r==0;var style=tableText(attrs,header);
            for(int c=0;c<columns;c++){
                insert("\t",style);
                if(c<row.size())children(row.get(c),style,depth+1);
            }
            insert("\n",style);
            tableParagraph(start,header,new TabSet(tabs),r==rows.size()-1);
        }
    }
    private void renderStackedRows(List<List<TableCell>> rows,int columns,AttributeSet attrs,int depth)throws BadLocationException{
        // A narrow dock cannot keep arbitrarily wide columns legible. Use
        // accessible labelled rows instead of clipping or wrapping cells into
        // neighbouring columns. All values remain native selectable text.
        var headers=rows.getFirst();
        if(rows.size()==1){
            for(TableCell header:headers){int start=length();children(header,tableText(attrs,true),depth+1);insert("\n",attrs);tableParagraph(start,true,null,false);}
            return;
        }
        for(int r=1;r<rows.size();r++){
            var row=rows.get(r);
            for(int c=0;c<columns;c++){
                int start=length();String label=plain(headers.get(c),0).strip();
                if(label.isBlank())label="Column "+(c+1);
                // Header labels are bounded per repeated row (original table
                // source still follows the per-message retention limit).
                if(label.length()>80)label=label.substring(0,80)+"…";
                insert(label+": ",tableText(attrs,true));
                if(c<row.size())children(row.get(c),attrs,depth+1);
                insert("\n",attrs);
                tableParagraph(start,c==0,null,c==columns-1);
            }
        }
    }
    private void tableParagraph(int start,boolean header,TabSet tabs,boolean last){
        var style=new SimpleAttributeSet();style.addAttribute(TABLE,true);style.addAttribute(TABLE_HEADER,header);style.addAttribute(RichCodeBlock.TABLE_LAST,last);
        if(tabs!=null)StyleConstants.setTabSet(style,tabs);else StyleConstants.setLeftIndent(style,8);
        StyleConstants.setSpaceAbove(style,header?6:4);StyleConstants.setSpaceBelow(style,last?7:4);
        applyParagraph(start,style);
    }
}
