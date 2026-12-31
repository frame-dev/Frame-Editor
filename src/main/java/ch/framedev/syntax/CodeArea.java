package ch.framedev.syntax;

import static org.fife.ui.rsyntaxtextarea.TokenTypes.*;

import org.fife.ui.rsyntaxtextarea.RSyntaxTextArea;
import org.fife.ui.rsyntaxtextarea.Token;
import org.fife.ui.rsyntaxtextarea.TokenMakerFactory;
import org.fife.ui.rsyntaxtextarea.RSyntaxDocument;

import java.awt.*;
import java.awt.event.*;
import java.util.ArrayList;
import java.util.Set;
import java.util.TreeSet;

import javax.swing.*;
import javax.swing.text.BadLocationException;
import javax.swing.text.Segment;
import java.awt.geom.Rectangle2D;

/** Add context-sensitive colors without changing the tokens used by folding and navigation. */
public final class CodeArea extends RSyntaxTextArea {
    private final ArrayList<Integer> extras = new ArrayList<>();
    // A byte per source offset avoids boxed HashMap entries and gives constant-time
    // color lookup during painting. Zero means the offset is not a bracket.
    private static final byte[] NO_DEPTHS = new byte[0];
    private byte[] depths = NO_DEPTHS;
    private byte[] scanning;
    private int scanLine, scanLevel;
    private final Timer rebuild = new Timer(120, a -> rebuildDepths());
    private final Timer slice = new Timer(1, a -> scanDepths());
    private boolean rainbow;
    private java.util.function.Predicate<KeyEvent> inlineKeys;
    private Runnable inlineDismiss;
    private java.util.function.BooleanSupplier inlineVisible;
    private String inlineText;
    private JScrollPane inlineHeaderPane;
    private JViewport inlineHeader;
    private int inlineOffset;
    private int swallowedSuggestionKey=KeyEvent.VK_UNDEFINED;
    private long inlineEditRevision;
    private Runnable inlineTyped,inlineTypingCancelled;
    private java.util.function.Predicate<KeyEvent> inlineTypingAllowed;

    public CodeArea() {
        rebuild.setRepeats(false);
        getDocument()
                .addDocumentListener(
                        new javax.swing.event.DocumentListener() {
                            public void insertUpdate(javax.swing.event.DocumentEvent event) {
                                changed();
                            }

                            public void removeUpdate(javax.swing.event.DocumentEvent event) {
                                changed();
                            }

                            public void changedUpdate(javax.swing.event.DocumentEvent event) {}

                            void changed() {
                                inlineEditRevision++;
                                clearCarets();
                                if (rainbow) invalidateDepths();
                            }
                        });
    }

    public void rainbow(boolean enabled) {
        rainbow = enabled;
        invalidateDepths();
    }

    private void invalidateDepths() {
        // Text offsets from the previous revision must never color the new one.
        depths = NO_DEPTHS;
        scanning = null;
        slice.stop();
        rebuild.stop();
        if (rainbow && getDocument().getLength() <= 1_000_000) rebuild.restart();
        repaint();
    }

    private void rebuildDepths() {
        slice.stop();
        if (!rainbow || getDocument().getLength() > 1_000_000) return;
        scanning = new byte[getDocument().getLength()];
        scanLine = 0;
        scanLevel = 0;
        scanDepths();
    }

    private void scanDepths() {
        if (scanning == null || !rainbow) { slice.stop(); return; }
        // Token lists belong to RSyntaxTextArea and must be accessed on the EDT.
        // Bound each chunk by both elapsed time and line count so typing, caret
        // movement and repaint events can run between chunks.
        long deadline = System.nanoTime() + 5_000_000L;
        int limit = Math.min(getLineCount(), scanLine + 4096);
        while (scanLine < limit) {
            for (Token t = getTokenListForLine(scanLine); t != null && t.isPaintable(); t = t.getNextToken()) {
                if (t.length() != 1 || t.isComment() || t.getType() == LITERAL_STRING_DOUBLE_QUOTE) continue;
                int offset = t.getOffset();
                if (offset < 0 || offset >= scanning.length) continue;
                char c = t.charAt(0);
                if ("([{".indexOf(c) >= 0) scanning[offset] = (byte) (scanLevel++ % 3 + 1);
                if (")]}".indexOf(c) >= 0) {
                    scanLevel = Math.max(0, scanLevel - 1);
                    scanning[offset] = (byte) (scanLevel % 3 + 1);
                }
            }
            scanLine++;
            if (System.nanoTime() >= deadline) break;
        }
        if (scanLine == getLineCount()) {
            depths = scanning;
            scanning = null;
            slice.stop();
            repaint();
        } else if (!slice.isRunning()) slice.start();
    }

    // Package-private for the rendering regression; zero indicates no color.
    int rainbowDepthAt(int offset) { return offset >= 0 && offset < depths.length ? depths[offset] : 0; }

    public void clearCarets() {
        if (!extras.isEmpty()) {
            extras.clear();
            repaint();
        }
    }

    public boolean multiple() {
        return !extras.isEmpty();
    }

    public void toggleCaret(int pos) {
        if(inlineDismiss!=null)inlineDismiss.run();
        if (pos < 0 || pos > getDocument().getLength() || pos == getCaretPosition()) return;
        if (!extras.remove(Integer.valueOf(pos))) extras.add(pos);
        repaint();
    }

    @Override
    protected void processMouseEvent(MouseEvent event) {
        if(event.getID()==MouseEvent.MOUSE_PRESSED){
            if(inlineTypingCancelled!=null)inlineTypingCancelled.run();
            if(inlineDismiss!=null)inlineDismiss.run();
        }
        if (event.isAltDown() && SwingUtilities.isLeftMouseButton(event)) {
            if (event.getID() == MouseEvent.MOUSE_PRESSED) {
                requestFocusInWindow();
                toggleCaret(viewToModel2D(event.getPoint()));
            }
            event.consume();
            return;
        }
        if (event.getID() == MouseEvent.MOUSE_PRESSED) clearCarets();
        super.processMouseEvent(event);
    }

    @Override
    protected void processKeyEvent(KeyEvent event) {
        if(swallowedSuggestionKey!=KeyEvent.VK_UNDEFINED){
            if(event.getID()==KeyEvent.KEY_TYPED&&(event.getKeyChar()=='\n'||event.getKeyChar()=='\t')){event.consume();return;}
            if(event.getID()==KeyEvent.KEY_RELEASED&&event.getKeyCode()==swallowedSuggestionKey){
                swallowedSuggestionKey=KeyEvent.VK_UNDEFINED;event.consume();return;
            }
            if(event.getID()==KeyEvent.KEY_PRESSED){
                if(event.getKeyCode()==swallowedSuggestionKey){event.consume();return;}
                swallowedSuggestionKey=KeyEvent.VK_UNDEFINED;
            }
        }
        if(event.getID()==KeyEvent.KEY_PRESSED&&inlineTypingCancelled!=null
                &&event.getKeyCode()!=KeyEvent.VK_SHIFT&&event.getKeyCode()!=KeyEvent.VK_CONTROL
                &&event.getKeyCode()!=KeyEvent.VK_ALT&&event.getKeyCode()!=KeyEvent.VK_META
                &&event.getKeyCode()!=KeyEvent.VK_ALT_GRAPH)inlineTypingCancelled.run();
        if(event.getID()==KeyEvent.KEY_PRESSED&&inlineKeys!=null&&inlineKeys.test(event)){
            if(event.getKeyCode()==KeyEvent.VK_ENTER||event.getKeyCode()==KeyEvent.VK_TAB)
                swallowedSuggestionKey=event.getKeyCode();
            event.consume();return;
        }
        if (multiple()) {
            if (event.getID() == KeyEvent.KEY_PRESSED) {
                int key = event.getKeyCode();
                if (key == KeyEvent.VK_BACK_SPACE || key == KeyEvent.VK_DELETE) {
                    typeAtCarets("", key == KeyEvent.VK_BACK_SPACE ? -1 : 1);
                    event.consume();
                    return;
                }
                if (key == KeyEvent.VK_ENTER || key == KeyEvent.VK_TAB) {
                    typeAtCarets(
                            key == KeyEvent.VK_ENTER
                                    ? "\n"
                                    : getTabsEmulated() ? " ".repeat(getTabSize()) : "\t",
                            0);
                    event.consume();
                    return;
                }
                if (key == KeyEvent.VK_ESCAPE
                        || (key >= KeyEvent.VK_LEFT && key <= KeyEvent.VK_DOWN)) clearCarets();
                if (key == KeyEvent.VK_ESCAPE) {
                    event.consume();
                    return;
                }
            }
            if (event.getID() == KeyEvent.KEY_TYPED
                    && !event.isControlDown()
                    && !event.isMetaDown()) {
                if (!Character.isISOControl(event.getKeyChar()))
                    typeAtCarets(String.valueOf(event.getKeyChar()), 0);
                event.consume();
                return;
            }
        }
        boolean typing=inlineTyped!=null&&inlineTypingAllowed!=null&&inlineTypingAllowed.test(event)
                &&isEditable()&&((!event.isControlDown()&&!event.isMetaDown()&&!event.isAltDown())||event.isAltGraphDown())
                &&(event.getID()==KeyEvent.KEY_TYPED&&!Character.isISOControl(event.getKeyChar())
                    ||event.getID()==KeyEvent.KEY_PRESSED&&(event.getKeyCode()==KeyEvent.VK_BACK_SPACE
                        ||event.getKeyCode()==KeyEvent.VK_DELETE||event.getKeyCode()==KeyEvent.VK_ENTER));
        long before=inlineEditRevision;
        super.processKeyEvent(event);
        // Only a real document mutation caused by an ordinary typing key qualifies.
        // Programmatic edits, restores, paste/undo shortcuts and proposal accepts do not.
        if(typing&&before!=inlineEditRevision&&inlineTyped!=null)inlineTyped.run();
    }

    public void inlineTypingInteraction(Runnable typed,Runnable cancelled,
                                        java.util.function.Predicate<KeyEvent> allowed){
        inlineTyped=typed;inlineTypingCancelled=cancelled;inlineTypingAllowed=allowed;
    }

    public void typeAtCarets(String text, int delete) {
        var all = new TreeSet<>(extras);
        int primary = getCaretPosition();
        all.add(primary);
        int delta = 0, next = primary;
        var secondary = new ArrayList<Integer>();
        beginAtomicEdit();
        try {
            for (int position : all) {
                int start = position + delta;
                if (delete < 0 && position > 0) {
                    start--;
                    replaceRange("", start, start + 1);
                    delta--;
                } else if (delete > 0 && start < getDocument().getLength()) {
                    replaceRange("", start, start + 1);
                    delta--;
                } else if (delete == 0) {
                    replaceRange(text, start, start);
                    delta += text.length();
                    start += text.length();
                }
                if (position == primary) next = start;
                else secondary.add(start);
            }
            setCaretPosition(next);
            extras.clear();
            secondary.remove(Integer.valueOf(next));
            extras.addAll(secondary);
        } finally {
            endAtomicEdit();
            repaint();
        }
    }

    @Override
    protected void paintComponent(Graphics g) {
        super.paintComponent(g);
        paintInlineSuggestion(g);
        g.setColor(getCaretColor());
        for (int position : extras)
            try {
                var r = modelToView2D(position);
                if (r != null) g.fillRect((int) r.getX(), (int) r.getY(), 2, (int) r.getHeight());
            } catch (BadLocationException ignored) {
            }
    }


    /** Host-owned preview/shortcut hooks. No changes to Swing's completion or indentation bindings. */
    public void inlineSuggestionInteraction(java.util.function.Predicate<KeyEvent> keys,Runnable dismiss,
                                            java.util.function.BooleanSupplier visible){
        inlineKeys=keys;inlineDismiss=dismiss;inlineVisible=visible;
    }
    public void clearInlineSuggestion(){
        inlineText=null;inlineKeys=null;inlineDismiss=null;inlineVisible=null;removeInlineHeader();repaint();
    }
    private void removeInlineHeader(){
        if(inlineHeaderPane!=null&&inlineHeaderPane.getColumnHeader()==inlineHeader)
            inlineHeaderPane.setColumnHeader(null);
        inlineHeaderPane=null;inlineHeader=null;
    }
    private static String plainHtml(String value){
        return value.replace("&","&amp;").replace("<","&lt;").replace(">","&gt;").replace("\"","&quot;");
    }
    /** Last resort is dedicated scroll-pane chrome, never a layer over source. */
    private boolean installInlineHeader(String text){
        if(!(SwingUtilities.getAncestorOfClass(JScrollPane.class,this) instanceof JScrollPane pane)
                ||pane.getColumnHeader()!=null||!pane.isShowing()||pane.getWidth()<150||pane.getHeight()<80)return false;
        String[] rows=text.split("\n",-1);
        String first=java.util.Arrays.stream(rows).filter(row->!row.isBlank()).findFirst().orElse("");
        if(first.isEmpty())return false;
        Font font=getFont();FontMetrics metrics=getFontMetrics(font);
        String lead="Tab: "+rows.length+(rows.length==1?" line · ":" lines · ");
        int available=pane.getWidth()-38-metrics.stringWidth(lead)-metrics.stringWidth("…");
        if(available<metrics.charWidth('M')*2)return false;
        StringBuilder summary=new StringBuilder();
        for(int i=0;i<first.length();){
            int cp=first.codePointAt(i);String part=new String(Character.toChars(cp));i+=part.length();
            if(metrics.stringWidth(summary.toString()+part)>available)break;summary.append(part);
        }
        JLabel label=new JLabel(lead+summary+"…");
        label.setFont(font);label.setOpaque(true);label.setBackground(mix(getBackground(),getForeground(),8));
        label.setForeground(getForeground());label.setBorder(BorderFactory.createEmptyBorder(3,8,3,8));
        label.setFocusable(false);label.setToolTipText("<html><pre>"+plainHtml(text)+"</pre></html>");
        label.getAccessibleContext().setAccessibleDescription("Inline suggestion. Hover for entire insertion. Tab accepts; Escape dismisses.");
        JViewport header=new JViewport(){
            @Override public void setViewPosition(Point p){super.setViewPosition(new Point(0,p.y));}
        };
        header.setView(label);header.setFocusable(false);
        inlineHeaderPane=pane;inlineHeader=header;
        pane.setColumnHeader(header);
        header.setVisible(inlineVisible!=null&&inlineVisible.getAsBoolean());pane.revalidate();
        return true;
    }
    public boolean showInlinePreview(int offset,String text){
        removeInlineHeader();
        if(inlineLayout(offset,text)==null){
            Rectangle visible=getVisibleRect();
            if(text==null||text.isBlank()||offset!=getCaretPosition()||multiple()||visible.isEmpty()
                    ||!installInlineHeader(text)){
                java.util.logging.Logger.getLogger(CodeArea.class.getName()).fine("Inline preview unavailable: "+
                        (text==null||text.isBlank()?"empty insertion":offset!=getCaretPosition()||multiple()?"invalid caret":
                        visible.isEmpty()?"empty viewport":"no safe visible space; widen the editor"));
                return false;
            }
        }
        inlineOffset=offset;inlineText=text;repaint();return true;
    }
    public boolean inlinePreviewVisible(){
        return inlineText!=null&&inlineVisible!=null&&inlineVisible.getAsBoolean()
                &&(inlineHeader!=null?inlineHeader.isShowing():inlineLayout(inlineOffset,inlineText)!=null);
    }
    private record GhostPart(String text,int tokenType) {}
    private record GhostRow(int x,int y,java.util.List<GhostPart> parts) {}
    private record PreviewLayout(Rectangle bounds,Font headerFont,java.util.List<String> headings,
                                 java.util.List<String> lines,java.util.List<GhostRow> ghostRows) {}
    private static java.util.List<String> wrapPreview(String value,FontMetrics metrics,int width,int tabWidth){
        var rows=new ArrayList<String>();
        for(String original:value.split("\n",-1)){
            var row=new StringBuilder();int used=0,column=0;
            for(int i=0;i<original.length();){
                int cp=original.codePointAt(i);i+=Character.charCount(cp);
                String token=cp=='\t'?" ".repeat(tabWidth-column%tabWidth):new String(Character.toChars(cp));
                int pixels=metrics.stringWidth(token);
                if(used+pixels>width&&!row.isEmpty()){
                    rows.add(row.toString());row.setLength(0);used=0;
                }
                row.append(token);used+=pixels;column+=cp=='\t'?token.length():1;
            }
            rows.add(row.toString());
        }
        return rows;
    }
    private PreviewLayout inlineLayout(int offset,String text){
        if(text==null||text.isEmpty()||offset!=getCaretPosition()||multiple())return null;
        Rectangle visible=getVisibleRect();
        try{
            var caret=modelToView2D(offset);
            if(caret==null||!visible.contains((int)caret.getX(),(int)caret.getY()))return null;
            var ghost=ghostLayout(offset,text,caret,visible);
            if(ghost!=null)return ghost;
            var compact=compactGhostLayout(offset,text,caret,visible);
            if(compact!=null)return compact;
            // A detached card is only a fallback over empty editor space. Never
            // hide real source bytes, and never approve a clipped insertion.
            if(visible.width<170||visible.height<90)return null;
            Font codeFont=getFont();FontMetrics codeMetrics=getFontMetrics(codeFont);
            Font headerFont=codeFont.deriveFont(Font.BOLD,Math.max(10f,codeFont.getSize2D()-1f));
            FontMetrics headingMetrics=getFontMetrics(headerFont);
            String heading="Inline suggestion | Tab / Ctrl+Alt+Enter accept | Esc dismiss";
            int padding=10,preferred=headingMetrics.stringWidth(heading);
            for(String line:text.replace("\t"," ".repeat(Math.clamp(getTabSize(),1,16))).split("\n",-1))
                preferred=Math.max(preferred,codeMetrics.stringWidth(line));
            int width=Math.min(Math.min(760,visible.width-12),Math.max(180,preferred+2*padding));
            int contentWidth=width-2*padding;
            var headings=wrapPreview(heading,headingMetrics,contentWidth,4);
            var rows=wrapPreview(text,codeMetrics,contentWidth,Math.clamp(getTabSize(),1,16));
            if(headings.stream().anyMatch(line->headingMetrics.stringWidth(line)>contentWidth)
                    ||rows.stream().anyMatch(line->codeMetrics.stringWidth(line)>contentWidth))return null;
            int height=2*padding+headings.size()*headingMetrics.getHeight()+6+rows.size()*codeMetrics.getHeight();
            int above=(int)caret.getY()-height-5,below=(int)caret.getMaxY()+5;
            int x=Math.clamp((int)caret.getX(),visible.x+4,visible.x+visible.width-width-4);
            Rectangle belowCard=new Rectangle(x,below,width,height),aboveCard=new Rectangle(x,above,width,height);
            Rectangle safe=below+height<=visible.y+visible.height-4&&emptyCardBand(belowCard,visible)?belowCard
                    :above>=visible.y+4&&emptyCardBand(aboveCard,visible)?aboveCard:null;
            if(safe==null)return null;
            return new PreviewLayout(safe,headerFont,headings,rows,java.util.List.of());
        }catch(BadLocationException ignored){return null;}
    }
    private int contentEnd(int line)throws BadLocationException{
        int end=Math.min(getDocument().getLength(),getLineEndOffset(line)),start=getLineStartOffset(line);
        if(end>start&&"\n".equals(getText(end-1,1)))end--;
        return end;
    }
    private static int visualColumn(String text,int column,int tabWidth){
        for(int i=0;i<text.length();){
            int cp=text.codePointAt(i);i+=Character.charCount(cp);
            column+=cp=='\t'?tabWidth-column%tabWidth:1;
        }
        return column;
    }
    private static String expandedTabs(String text,int column,int tabWidth){
        if(text.indexOf('\t')<0)return text;
        var result=new StringBuilder();
        for(int i=0;i<text.length();){
            int cp=text.codePointAt(i);i+=Character.charCount(cp);
            if(cp=='\t'){int spaces=tabWidth-column%tabWidth;result.append(" ".repeat(spaces));column+=spaces;}
            else{result.appendCodePoint(cp);column++;}
        }
        return result.toString();
    }
    private record GhostTokens(java.util.List<GhostPart> parts,int nextState) {}
    private GhostTokens ghostTokens(String prefix,String insertion,int initial,int column,int tabWidth){
        String combined=prefix+insertion;
        var parts=new ArrayList<GhostPart>();int cursor=prefix.length(),startColumn=column;
        try{
            // A separate token maker never changes the real RSyntaxDocument or its cache.
            var maker=TokenMakerFactory.getDefaultInstance().getTokenMaker(getSyntaxEditingStyle());
            char[] data=combined.toCharArray();var segment=new Segment(data,0,data.length);
            for(Token token=maker.getTokenList(segment,initial,0);token!=null&&token.isPaintable();token=token.getNextToken()){
                int start=Math.max(cursor,token.getOffset()),end=Math.min(combined.length(),token.getOffset()+token.length());
                if(end<=start)continue;
                if(start>cursor){
                    String gap=combined.substring(cursor,start);
                    parts.add(new GhostPart(expandedTabs(gap,column,tabWidth),IDENTIFIER));column=visualColumn(gap,column,tabWidth);
                }
                String raw=combined.substring(start,end);
                parts.add(new GhostPart(expandedTabs(raw,column,tabWidth),category(token,getSyntaxEditingStyle())));
                column=visualColumn(raw,column,tabWidth);cursor=end;
            }
            if(cursor<combined.length())parts.add(new GhostPart(expandedTabs(combined.substring(cursor),column,tabWidth),IDENTIFIER));
            return new GhostTokens(java.util.List.copyOf(parts),maker.getLastTokenTypeOnLine(segment,initial));
        }catch(RuntimeException|LinkageError unsupported){
            return new GhostTokens(java.util.List.of(new GhostPart(expandedTabs(insertion,startColumn,tabWidth),IDENTIFIER)),NULL);
        }
    }
    private PreviewLayout ghostLayout(int offset,String text,Rectangle2D caret,Rectangle visible)throws BadLocationException{
        int line=getLineOfOffset(offset),start=getLineStartOffset(line);
        if(offset!=contentEnd(line)||offset-start>4096||text.isBlank())return null;
        int lineHeight=getLineHeight();if(lineHeight<=0)return null;
        String prefix=getText(start,offset-start);
        int tabWidth=Math.clamp(getTabSize(),1,16),state=NULL;
        if(line>0&&getDocument() instanceof RSyntaxDocument document)state=document.getLastTokenTypeOnLine(line-1);
        String[] inserted=text.split("\n",-1);
        var rows=new ArrayList<GhostRow>();FontMetrics metrics=getFontMetrics(getFont());
        int left=Integer.MAX_VALUE,right=Integer.MIN_VALUE,top=(int)caret.getY();
        for(int i=0;i<inserted.length;i++){
            int y=top+i*lineHeight,x;
            if(i==0)x=(int)Math.ceil(caret.getX())+1;
            else if(line+i<getLineCount()){
                int existingStart=getLineStartOffset(line+i),existingEnd=contentEnd(line+i);
                if(existingEnd-existingStart>4096)return null;
                String existing=getText(existingStart,existingEnd-existingStart);
                if(!existing.isBlank()||isWhitespaceVisible()&&!existing.isEmpty())return null;
                Rectangle2D actual=modelToView2D(existingStart);
                // Folded or wrapped source rows cannot be safely used as virtual rows.
                if(actual==null||Math.abs(actual.getY()-y)>1)return null;
                x=(int)Math.ceil(actual.getX());
            }else x=getInsets().left;
            int column=i==0?visualColumn(prefix,0,tabWidth):0;
            var tokens=ghostTokens(i==0?prefix:"",inserted[i],state,column,tabWidth);state=tokens.nextState();
            int width=0;for(var part:tokens.parts())width+=metrics.stringWidth(part.text());
            if(x<visible.x||x+width>visible.x+visible.width-2||y<visible.y||y+lineHeight>visible.y+visible.height)return null;
            rows.add(new GhostRow(x,y,tokens.parts()));left=Math.min(left,x);right=Math.max(right,x+width);
        }
        return new PreviewLayout(new Rectangle(left,top,Math.max(1,right-left),rows.size()*lineHeight),null,
                java.util.List.of(),java.util.List.of(),java.util.List.copyOf(rows));
    }
    /** Short preview of the whole insertion, using only free space after real text.
     * An explicit continuation label prevents a clipped fragment looking complete. */
    private PreviewLayout compactGhostLayout(int offset,String text,Rectangle2D caret,Rectangle visible)throws BadLocationException{
        if(text.isBlank()||getLineHeight()<=0)return null;
        int line=getLineOfOffset(offset),height=getLineHeight();
        String[] inserted=text.split("\n",-1);
        String first=inserted[0];int firstIndex=0;
        while(first.isBlank()&&firstIndex+1<inserted.length)first=inserted[++firstIndex];
        first=expandedTabs(first.stripLeading(),0,Math.clamp(getTabSize(),1,16));
        FontMetrics metrics=getFontMetrics(getFont());
        // Prefer exact insertion EOL; for a mid-line caret use trailing free space,
        // explicitly labelled. Nearby free rows may be used only as a labelled cue.
        for(int distance=0;distance<=5;distance++){
            for(int side=0;side<(distance==0?1:2);side++){
                int row=line+(side==0?distance:-distance);
                if(row<0||row>=getLineCount())continue;
                int end=contentEnd(row);
                var actual=modelToView2D(end);
                if(actual==null)continue;
                int y=(int)actual.getY();
                if(y<visible.y||y+height>visible.y+visible.height)continue;
                boolean anchored=row==line&&offset==end&&Math.abs(caret.getY()-actual.getY())<=1;
                int x=Math.max(visible.x,(int)Math.ceil(actual.getX())+(anchored?1:metrics.charWidth(' ')*2));
                int available=visible.x+visible.width-3-x;
                String lead=anchored?"":"Insert at caret: ";
                String indicator=inserted.length>1?" … +"+(inserted.length-1)+" lines · Tab":" … · Tab";
                int room=available-metrics.stringWidth(lead)-metrics.stringWidth(indicator);
                if(room<metrics.charWidth('M')*2)continue;
                StringBuilder fragment=new StringBuilder();
                for(int i=0;i<first.length();){
                    int cp=first.codePointAt(i),length=Character.charCount(cp);
                    String piece=first.substring(i,i+length);
                    if(metrics.stringWidth(fragment.toString()+piece)>room)break;
                    fragment.append(piece);i+=length;
                }
                if(fragment.isEmpty())continue;
                var parts=new ArrayList<GhostPart>();
                if(!lead.isEmpty())parts.add(new GhostPart(lead,COMMENT_EOL));
                parts.addAll(ghostTokens("",fragment.toString(),NULL,0,Math.clamp(getTabSize(),1,16)).parts());
                // A complete single line fallback still identifies the anchor.
                String tail=inserted.length==1&&fragment.length()==first.length()&&firstIndex==0?" · Tab":indicator;
                parts.add(new GhostPart(tail,COMMENT_EOL));
                int width=0;for(var part:parts)width+=metrics.stringWidth(part.text());
                if(width>available)continue;
                return new PreviewLayout(new Rectangle(x,y,width,height),null,java.util.List.of(),java.util.List.of(),
                        java.util.List.of(new GhostRow(x,y,java.util.List.copyOf(parts))));
            }
        }
        return null;
    }
    private boolean emptyCardBand(Rectangle card,Rectangle visible)throws BadLocationException{
        int firstOffset=viewToModel2D(new Point(visible.x,card.y)),lastOffset=viewToModel2D(new Point(visible.x,card.y+card.height-1));
        if(firstOffset<0||lastOffset<0)return false;
        int first=getLineOfOffset(firstOffset),last=getLineOfOffset(lastOffset);
        if(last-first>300)return false;
        for(int line=first;line<=last;line++){
            int start=getLineStartOffset(line),end=contentEnd(line);
            Rectangle2D a=modelToView2D(start),b=modelToView2D(end);
            if(a==null||b==null)continue;
            if(a.getY()>=card.getMaxY()||b.getMaxY()<=card.getY())continue;
            if(end-start>4096||!getText(start,end-start).isBlank()||isWhitespaceVisible()&&end>start)return false;
        }
        return true;
    }
    private static double linear(int value){double c=value/255.;return c<=.04045?c/12.92:Math.pow((c+.055)/1.055,2.4);}
    private static double luminance(Color c){return .2126*linear(c.getRed())+.7152*linear(c.getGreen())+.0722*linear(c.getBlue());}
    private static double contrast(Color a,Color b){double x=luminance(a),y=luminance(b);return (Math.max(x,y)+.05)/(Math.min(x,y)+.05);}
    private Color ghostColor(int type){
        Color bg=getBackground(),base=type>=0&&type<DEFAULT_NUM_TOKEN_TYPES?getForegroundForTokenType(type):null;
        if(base==null||contrast(base,bg)<3.3)base=getForeground();
        for(int weight=60;weight<=100;weight+=5){Color color=mix(bg,base,weight);if(contrast(color,bg)>=3.3)return color;}
        return contrast(Color.BLACK,bg)>contrast(Color.WHITE,bg)?Color.BLACK:Color.WHITE;
    }
    private void paintInlineSuggestion(Graphics graphics){
        if(inlineHeader!=null){
            boolean show=inlineText!=null&&inlineVisible!=null&&inlineVisible.getAsBoolean();
            JViewport header=inlineHeader;JScrollPane pane=inlineHeaderPane;
            if(header.isVisible()!=show)SwingUtilities.invokeLater(()->{
                if(inlineHeader==header){header.setVisible(inlineText!=null&&inlineVisible!=null&&inlineVisible.getAsBoolean());pane.revalidate();}
            });
            return;
        }
        if(inlineText==null||inlineVisible==null||!inlineVisible.getAsBoolean())return;
        PreviewLayout layout=inlineLayout(inlineOffset,inlineText);
        if(layout==null)return;
        Graphics2D g=(Graphics2D)graphics.create();
        try{
            Rectangle r=layout.bounds();g.clip(getVisibleRect());
            if(!layout.ghostRows().isEmpty()){
                g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING,RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
                g.setFont(getFont());FontMetrics metrics=g.getFontMetrics();
                for(var row:layout.ghostRows()){
                    int x=row.x(),baseline=row.y()+getMaxAscent();
                    for(var part:row.parts()){
                        g.setColor(ghostColor(part.tokenType()));g.drawString(part.text(),x,baseline);x+=metrics.stringWidth(part.text());
                    }
                }
                return;
            }
            Color bg=getBackground(),fg=getForeground();
            Color panel=mix(bg,fg,12);
            Color border=UIManager.getColor("Component.accentColor");
            if(border==null)border=mix(bg,fg,50);
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING,RenderingHints.VALUE_ANTIALIAS_ON);
            g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING,RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            g.setColor(panel);g.fillRoundRect(r.x,r.y,r.width,r.height,10,10);
            g.setColor(border);g.drawRoundRect(r.x,r.y,r.width-1,r.height-1,10,10);
            int top=r.y+10;
            g.setFont(layout.headerFont());FontMetrics heading=g.getFontMetrics();
            g.setColor(fg);
            for(String line:layout.headings()){
                g.drawString(line,r.x+10,top+heading.getAscent());top+=heading.getHeight();
            }
            g.setColor(mix(bg,fg,35));g.drawLine(r.x+10,top+3,r.x+r.width-10,top+3);top+=6;
            g.setFont(getFont());FontMetrics code=g.getFontMetrics();g.setColor(fg);
            for(String line:layout.lines()){
                g.drawString(line,r.x+10,top+code.getAscent());top+=code.getHeight();
            }
        }finally{g.dispose();}
    }

    private static Color mix(Color a,Color b,int weight){
        return new Color((a.getRed()*(100-weight)+b.getRed()*weight)/100,
                (a.getGreen()*(100-weight)+b.getGreen()*weight)/100,
                (a.getBlue()*(100-weight)+b.getBlue()*weight)/100);
    }

    private static final Set<String> CODE =
            Set.of(
                    "text/java",
                    "text/kotlin",
                    "text/groovy",
                    "text/scala",
                    "text/javascript",
                    "text/typescript",
                    "text/python",
                    "text/ruby",
                    "text/php",
                    "text/c",
                    "text/cpp",
                    "text/cs",
                    "text/golang",
                    "text/rust",
                    "text/dart",
                    "text/swift",
                    "text/d",
                    "text/lua");

    @Override
    public Color getForegroundForToken(Token token) {
        if (token.isHyperlink() || !token.isPaintable() || token.length() == 0)
            return super.getForegroundForToken(token);
        if (rainbow && token.length() == 1) {
            int depth = rainbowDepthAt(token.getOffset());
            if (depth != 0)
                return getForegroundForTokenType(
                        switch (depth) {
                            case 1 -> LITERAL_NUMBER_DECIMAL_INT;
                            case 2 -> RESERVED_WORD;
                            default -> LITERAL_STRING_DOUBLE_QUOTE;
                        });
        }
        int category = category(token, getSyntaxEditingStyle());
        return category == token.getType()
                ? super.getForegroundForToken(token)
                : getForegroundForTokenType(category);
    }

    private static int category(Token token, String language) {
        int type = token.getType();
        if (type == RESERVED_WORD
                && (token.is(type, "null")
                        || token.is(type, "None")
                        || token.is(type, "undefined")
                        || token.is(type, "nil"))) return LITERAL_BOOLEAN;
        if (type == IDENTIFIER && token.length() == 1 && ".,;:".indexOf(token.charAt(0)) >= 0)
            return SEPARATOR;
        if (SYNTAX_STYLE_PROPERTIES_FILE.equals(language) && type == RESERVED_WORD)
            return MARKUP_TAG_ATTRIBUTE;
        if (!CODE.contains(language)) return type;
        if (type != IDENTIFIER && type != FUNCTION && type != LITERAL_STRING_DOUBLE_QUOTE)
            return type;
        Token next = token.getNextToken();
        while (next != null && next.isWhitespace()) next = next.getNextToken();
        if (next != null && !next.isPaintable()) next = null;
        if (SYNTAX_STYLE_JAVASCRIPT.equals(language) && next != null && next.isSingleChar(':'))
            return MARKUP_TAG_ATTRIBUTE;
        if (type == LITERAL_STRING_DOUBLE_QUOTE) return type;
        if (Character.isUpperCase(token.charAt(0))) {
            if (token.length() > 1 && isConstant(token)) return LITERAL_BOOLEAN;
            return DATA_TYPE;
        }
        if (next != null && next.isSingleChar('(')) return FUNCTION;
        return type;
    }

    private static boolean isConstant(Token token) {
        for (int i = 1; i < token.length(); i++) {
            char c = token.charAt(i);
            if (!Character.isUpperCase(c) && !Character.isDigit(c) && c != '_') return false;
        }
        return true;
    }
}
