package ch.framedev.ui;

import javax.swing.*;
import static ch.framedev.config.InterfaceScale.px;
import javax.swing.text.*;
import java.awt.*;

/** Shared, selectable fenced-code presentation: native paragraphs, not HTML or embedded browser views. */
public final class RichCodeBlock {
    public static final String BLOCK="frame.codeBlock";
    public static final String ACTIVITY_ROW="frame.assistant.activity.row", ACTIVITY_PREVIEW="frame.assistant.activity.preview";
    public static final String TABLE_ROW="frame.markdown.table", TABLE_HEADER="frame.markdown.table.header", TABLE_LAST="frame.markdown.table.last";
    private static final String FIRST="frame.codeBlock.first",LAST="frame.codeBlock.last",HEADER="frame.codeBlock.header";
    private RichCodeBlock() {}

    /** Install native paragraph painting before text is inserted. */
    public static void install(JTextPane pane) {
        pane.setEditorKit(new StyledEditorKit(){
            private final ViewFactory delegate=super.getViewFactory();
            private final ViewFactory factory=element->switch(element.getName()){
                case AbstractDocument.ParagraphElementName -> new BlockParagraph(element);
                case AbstractDocument.ContentElementName -> new WrappingLabel(element);
                default -> delegate.create(element);
            };
            @Override public ViewFactory getViewFactory(){return factory;}
        });
    }

    /** Theme-derived panel color used for the complete fenced block width, including padding. */
    public static Color background(JTextPane pane){
        return blend(pane.getBackground(),pane.getForeground(),9);
    }
    public static Color blend(Color bg,Color fg,int mix){
        return new Color((bg.getRed()*(100-mix)+fg.getRed()*mix)/100,
                (bg.getGreen()*(100-mix)+fg.getGreen()*mix)/100,(bg.getBlue()*(100-mix)+fg.getBlue()*mix)/100);
    }

    /** Contrast-correct a semantic foreground against its actual rendered surface. */
    public static Color readable(Color foreground,Color background){
        if(contrast(foreground,background)>=4.5)return foreground;
        Color target=contrast(Color.BLACK,background)>=contrast(Color.WHITE,background)?Color.BLACK:Color.WHITE;
        for(int i=5;i<=100;i+=5){
            Color next=blend(foreground,target,i);
            if(contrast(next,background)>=4.5)return next;
        }
        return target;
    }
    public static double contrast(Color a,Color b){
        double x=luminance(a),y=luminance(b);
        return (Math.max(x,y)+.05)/(Math.min(x,y)+.05);
    }
    private static double luminance(Color color){
        return .2126*linear(color.getRed())+.7152*linear(color.getGreen())+.0722*linear(color.getBlue());
    }
    private static double linear(int channel){
        double value=channel/255.0;return value<=.04045?value/12.92:Math.pow((value+.055)/1.055,2.4);
    }
    /** Append a visibly grouped block while retaining real text that can be selected and copied. */
    public static void append(JTextPane pane,String literal,String info,AttributeSet surrounding)throws BadLocationException{
        append(pane,literal,info,surrounding,null,null,true);
    }

    /** Append a collapsible card with a host-supplied selectable header and attributes. */
    public static void append(JTextPane pane,String literal,String info,AttributeSet surrounding,
                              String displayHeader,AttributeSet headerAttributes,boolean expanded)throws BadLocationException{
        StyledDocument doc=pane.getStyledDocument();
        if(doc.getLength()>0){
            if(!doc.getText(doc.getLength()-1,1).equals("\n"))doc.insertString(doc.getLength(),"\n",surrounding);
            // Paragraph spacing provides the gap without an entire extra text row.
        }
        int start=doc.getLength();
        var code=new SimpleAttributeSet(surrounding);StyleConstants.setFontFamily(code,Font.MONOSPACED);
        code.removeAttribute(StyleConstants.Background);
        StyleConstants.setForeground(code,readable(StyleConstants.getForeground(surrounding),background(pane)));
        String language=language(info);
        String header=displayHeader==null?language:displayHeader;
        if(!header.isBlank()){
            var label=new SimpleAttributeSet(surrounding);StyleConstants.setBold(label,true);
            Color accent=UIManager.getColor("Component.accentColor");
            StyleConstants.setForeground(label,readable(accent==null?pane.getForeground():blend(pane.getForeground(),accent,62),blend(background(pane),pane.getForeground(),7)));
            label.removeAttribute(StyleConstants.Background);
            if(headerAttributes!=null)label.addAttributes(headerAttributes);
            doc.insertString(doc.getLength(),header+"\n",label);
        }
        boolean diff=language.equalsIgnoreCase("diff");
        if(expanded&&diff){
            boolean dark=pane.getBackground().getRed()+pane.getBackground().getGreen()+pane.getBackground().getBlue()<384;
            String normalized=literal.endsWith("\n")?literal.substring(0,literal.length()-1):literal;
            for(String line:normalized.split("\\n",-1)){
                var row=new SimpleAttributeSet(code);
                if(line.startsWith("+")&&!line.startsWith("+++"))StyleConstants.setForeground(row,readable(dark?new Color(146,220,158):new Color(23,112,51),background(pane)));
                else if(line.startsWith("-")&&!line.startsWith("---"))StyleConstants.setForeground(row,readable(dark?new Color(255,155,155):new Color(165,38,38),background(pane)));
                doc.insertString(doc.getLength(),line+"\n",row);
            }
        } else if(expanded) {
            doc.insertString(doc.getLength(),literal,code);
            if(literal.isEmpty()||!literal.endsWith("\n"))doc.insertString(doc.getLength(),"\n",code);
        }
        int end=doc.getLength();
        var root=doc.getDefaultRootElement();
        int first=root.getElementIndex(start),last=root.getElementIndex(end-1);
        for(int i=first;i<=last;i++){
            var paragraph=root.getElement(i);var attrs=new SimpleAttributeSet();
            attrs.addAttribute(BLOCK,true);attrs.addAttribute(FIRST,i==first);attrs.addAttribute(LAST,i==last);
            attrs.addAttribute(HEADER,i==first&&!header.isBlank());
            StyleConstants.setLeftIndent(attrs,px(12f));StyleConstants.setRightIndent(attrs,px(12f));
            if(i==first)StyleConstants.setSpaceAbove(attrs,px(7f));
            if(i==first&&!header.isBlank())StyleConstants.setSpaceBelow(attrs,px(5f));
            if(i==last)StyleConstants.setSpaceBelow(attrs,px(7f));
            doc.setParagraphAttributes(paragraph.getStartOffset(),Math.min(end,paragraph.getEndOffset())-paragraph.getStartOffset(),attrs,true);
        }
        // Restore the trailing ordinary paragraph after the block. Style must
        // not leak to following prose or subsequent streamed messages.
        doc.setParagraphAttributes(end,0,new SimpleAttributeSet(),true);
        doc.insertString(end,"\n",surrounding);
    }

    public static String language(String info){
        String language=info==null?"":info.strip().split("\\s+",2)[0];
        return language.length()>36||!language.matches("[a-zA-Z0-9_+.#-]*")?"":language;
    }

    /** A long shell path, identifier or source line may wrap at character boundaries. */
    private static final class WrappingLabel extends LabelView {
        WrappingLabel(Element element){super(element);}
        @Override public float getMinimumSpan(int axis){
            return axis==View.X_AXIS?0:super.getMinimumSpan(axis);
        }
    }

    private static final class BlockParagraph extends ParagraphView {
        BlockParagraph(Element element){super(element);}
        @Override public float getMinimumSpan(int axis){
            return axis==View.X_AXIS?0:super.getMinimumSpan(axis);
        }
        @Override public void paint(Graphics g,Shape allocation){
            if(Boolean.TRUE.equals(getElement().getAttributes().getAttribute(BLOCK))&&getContainer() instanceof JTextPane pane){
                Rectangle r=allocation.getBounds();
                Graphics2D copy=(Graphics2D)g.create();
                try{
                    boolean header=Boolean.TRUE.equals(getElement().getAttributes().getAttribute(HEADER));
                    copy.setColor(header?blend(background(pane),pane.getForeground(),7):background(pane));
                    copy.setRenderingHint(RenderingHints.KEY_ANTIALIASING,RenderingHints.VALUE_ANTIALIAS_ON);
                    int x=r.x+px(2),w=Math.max(1,r.width-px(4)),h=Math.max(1,r.height);
                    boolean first=Boolean.TRUE.equals(getElement().getAttributes().getAttribute(FIRST));
                    boolean last=Boolean.TRUE.equals(getElement().getAttributes().getAttribute(LAST));
                    copy.fillRoundRect(x,r.y,w,h,px(8),px(8));
                    if(!first)copy.fillRect(x,r.y,w,Math.min(px(5),h));
                    if(!last)copy.fillRect(x,r.y+Math.max(0,h-px(5)),w,Math.min(px(5),h));
                    if(header&&!last){
                        copy.setColor(blend(background(pane),pane.getForeground(),18));
                        copy.drawLine(x+px(7),r.y+h-1,x+w-px(7),r.y+h-1);
                    }
                }finally{copy.dispose();}
            }
            if(getContainer() instanceof JTextPane pane){
                AttributeSet attrs=getElement().getAttributes();
                Rectangle r=allocation.getBounds();
                if(Boolean.TRUE.equals(attrs.getAttribute(TABLE_ROW))){
                    boolean header=Boolean.TRUE.equals(attrs.getAttribute(TABLE_HEADER));
                    boolean last=Boolean.TRUE.equals(attrs.getAttribute(TABLE_LAST));
                    g.setColor(blend(pane.getBackground(),pane.getForeground(),header?9:3));
                    g.fillRect(r.x,r.y,r.width,r.height);
                    g.setColor(blend(pane.getBackground(),pane.getForeground(),last?17:12));
                    g.drawLine(r.x,r.y+r.height-1,r.x+r.width-1,r.y+r.height-1);
                }else if(Boolean.TRUE.equals(attrs.getAttribute(ACTIVITY_ROW))){
                    boolean preview=Boolean.TRUE.equals(attrs.getAttribute(ACTIVITY_PREVIEW));
                    g.setColor(blend(pane.getBackground(),pane.getForeground(),preview?4:7));
                    g.fillRect(r.x+2,r.y,Math.max(1,r.width-4),r.height);
                    g.setColor(blend(pane.getBackground(),pane.getForeground(),12));
                    g.fillRect(r.x+2,r.y,2,r.height);
                    if(preview)g.drawLine(r.x+2,r.y+r.height-1,r.x+r.width-3,r.y+r.height-1);
                }
            }
            super.paint(g,allocation);
        }
    }
}