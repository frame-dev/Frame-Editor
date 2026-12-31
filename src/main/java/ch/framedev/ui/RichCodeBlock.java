package ch.framedev.ui;

import javax.swing.*;
import static ch.framedev.config.InterfaceScale.px;
import javax.swing.text.*;
import java.awt.*;

/** Shared, selectable fenced-code presentation: native paragraphs, not HTML or embedded browser views. */
public final class RichCodeBlock {
    public static final String BLOCK="frame.codeBlock";
    private static final String FIRST="frame.codeBlock.first",LAST="frame.codeBlock.last";
    private RichCodeBlock() {}

    /** Install native paragraph painting before text is inserted. */
    public static void install(JTextPane pane) {
        pane.setEditorKit(new StyledEditorKit(){
            private final ViewFactory delegate=super.getViewFactory();
            private final ViewFactory factory=element->AbstractDocument.ParagraphElementName.equals(element.getName())
                    ? new BlockParagraph(element):delegate.create(element);
            @Override public ViewFactory getViewFactory(){return factory;}
        });
    }

    /** Theme-derived panel color used for the complete fenced block width, including padding. */
    public static Color background(JTextPane pane){
        Color bg=pane.getBackground(),fg=pane.getForeground();int mix=13;
        return new Color((bg.getRed()*(100-mix)+fg.getRed()*mix)/100,
                (bg.getGreen()*(100-mix)+fg.getGreen()*mix)/100,(bg.getBlue()*(100-mix)+fg.getBlue()*mix)/100);
    }

    /** Append a visibly grouped block while retaining real text that can be selected and copied. */
    public static void append(JTextPane pane,String literal,String info,AttributeSet surrounding)throws BadLocationException{
        StyledDocument doc=pane.getStyledDocument();
        if(doc.getLength()>0){
            if(!doc.getText(doc.getLength()-1,1).equals("\n"))doc.insertString(doc.getLength(),"\n",surrounding);
            doc.insertString(doc.getLength(),"\n",surrounding);
        }
        int start=doc.getLength();
        var code=new SimpleAttributeSet(surrounding);StyleConstants.setFontFamily(code,Font.MONOSPACED);
        code.removeAttribute(StyleConstants.Background);
        String language=info==null?"":info.strip().split("\\s+",2)[0];
        if(language.length()>36||!language.matches("[a-zA-Z0-9_+.#-]*"))language="";
        if(!language.isBlank()){
            var label=new SimpleAttributeSet(code);StyleConstants.setBold(label,true);
            doc.insertString(doc.getLength(),language+"\n",label);
        }
        boolean diff=language.equalsIgnoreCase("diff");
        if(diff){
            boolean dark=pane.getBackground().getRed()+pane.getBackground().getGreen()+pane.getBackground().getBlue()<384;
            String normalized=literal.endsWith("\n")?literal.substring(0,literal.length()-1):literal;
            for(String line:normalized.split("\\n",-1)){
                var row=new SimpleAttributeSet(code);
                if(line.startsWith("+")&&!line.startsWith("+++"))StyleConstants.setForeground(row,dark?new Color(146,220,158):new Color(23,112,51));
                else if(line.startsWith("-")&&!line.startsWith("---"))StyleConstants.setForeground(row,dark?new Color(255,155,155):new Color(165,38,38));
                doc.insertString(doc.getLength(),line+"\n",row);
            }
        } else {
            doc.insertString(doc.getLength(),literal,code);
            if(literal.isEmpty()||!literal.endsWith("\n"))doc.insertString(doc.getLength(),"\n",code);
        }
        int end=doc.getLength();
        var root=doc.getDefaultRootElement();
        int first=root.getElementIndex(start),last=root.getElementIndex(end-1);
        for(int i=first;i<=last;i++){
            var paragraph=root.getElement(i);var attrs=new SimpleAttributeSet();
            attrs.addAttribute(BLOCK,true);attrs.addAttribute(FIRST,i==first);attrs.addAttribute(LAST,i==last);
            StyleConstants.setLeftIndent(attrs,px(12f));StyleConstants.setRightIndent(attrs,px(12f));
            if(i==first)StyleConstants.setSpaceAbove(attrs,px(6f));
            if(i==last)StyleConstants.setSpaceBelow(attrs,px(6f));
            doc.setParagraphAttributes(paragraph.getStartOffset(),Math.min(end,paragraph.getEndOffset())-paragraph.getStartOffset(),attrs,true);
        }
        // Restore the trailing ordinary paragraph after the block. Style must
        // not leak to following prose or subsequent streamed messages.
        doc.setParagraphAttributes(end,0,new SimpleAttributeSet(),true);
        doc.insertString(end,"\n",surrounding);
    }

    private static final class BlockParagraph extends ParagraphView {
        BlockParagraph(Element element){super(element);}
        @Override public void paint(Graphics g,Shape allocation){
            if(Boolean.TRUE.equals(getElement().getAttributes().getAttribute(BLOCK))&&getContainer() instanceof JTextPane pane){
                Rectangle r=allocation.getBounds();
                Graphics2D copy=(Graphics2D)g.create();
                try{
                    copy.setColor(background(pane));
                    copy.setRenderingHint(RenderingHints.KEY_ANTIALIASING,RenderingHints.VALUE_ANTIALIAS_ON);
                    int x=r.x+px(2),w=Math.max(1,r.width-px(4)),h=Math.max(1,r.height);
                    boolean first=Boolean.TRUE.equals(getElement().getAttributes().getAttribute(FIRST));
                    boolean last=Boolean.TRUE.equals(getElement().getAttributes().getAttribute(LAST));
                    copy.fillRoundRect(x,r.y,w,h,px(8),px(8));
                    if(!first)copy.fillRect(x,r.y,w,Math.min(px(5),h));
                    if(!last)copy.fillRect(x,r.y+Math.max(0,h-px(5)),w,Math.min(px(5),h));
                }finally{copy.dispose();}
            }
            super.paint(g,allocation);
        }
    }
}