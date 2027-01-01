package ch.framedev.editor;

import static ch.framedev.config.InterfaceScale.px;

import org.fife.ui.autocomplete.BasicCompletion;
import javax.swing.*;
import java.awt.*;

/** A reusable, single-row renderer; all language-specific metadata comes from the proposal. */
// Runtime-only Swing component; Frame persists data, not the live component graph.
@SuppressWarnings("serial")
final class CompletionCell extends JPanel implements ListCellRenderer<Object> {
    private CodeCompletion.Presentation presentation=new CodeCompletion.Presentation("","","Suggestion","?");
    private boolean selected;
    CompletionCell(){setOpaque(true);setName("completionCell");}
    @Override public Component getListCellRendererComponent(JList<?> list,Object value,int index,boolean selected,boolean focus){
        this.selected=selected;
        presentation=value instanceof BasicCompletion c?CodeCompletion.presentation(c):new CodeCompletion.Presentation(String.valueOf(value),"","Suggestion","?");
        setFont(list.getFont());setForeground(selected?list.getSelectionForeground():list.getForeground());
        setBackground(selected?list.getSelectionBackground():list.getBackground());
        String summary=presentation.label()+" | "+presentation.kind()+(presentation.detail().isBlank()?"":" | "+presentation.detail());
        getAccessibleContext().setAccessibleName(summary);setToolTipText(summary);
        return this;
    }
    @Override public Dimension getPreferredSize(){
        FontMetrics fm=getFontMetrics(getFont());FontMetrics small=getFontMetrics(getFont().deriveFont(Math.max(px(10f),getFont().getSize2D()-px(1f))));
        int width=px(54)+fm.stringWidth(presentation.label())+small.stringWidth(presentation.kind())+(presentation.detail().isBlank()?0:px(14)+small.stringWidth(presentation.detail()));
        return new Dimension(Math.min(px(800),Math.max(px(200),width)),Math.max(px(28),fm.getHeight()+px(10)));
    }
    private static Color blend(Color foreground,Color background,double portion){
        return new Color((int)(foreground.getRed()*portion+background.getRed()*(1-portion)),
                (int)(foreground.getGreen()*portion+background.getGreen()*(1-portion)),
                (int)(foreground.getBlue()*portion+background.getBlue()*(1-portion)));
    }
    private Color kindColor(){
        // Theme foreground remains readable even on highly customized selection palettes.
        if(selected)return getForeground();
        Color accent=switch(presentation.kind()){
            case "Method","Function","Constructor","Event" -> new Color(0x9674DD);
            case "Class","Interface","Struct","Enum","Type Parameter" -> new Color(0xDAA44E);
            case "Field","Property","Variable","Constant","Enum Member" -> new Color(0x48A7C4);
            case "Keyword","Operator","Snippet" -> new Color(0x60B28A);
            default -> getForeground();
        };
        return blend(accent,getForeground(),0.58);
    }
    @Override protected void paintComponent(Graphics original){
        super.paintComponent(original);
        Graphics2D g=(Graphics2D)original.create();
        try{
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING,RenderingHints.VALUE_ANTIALIAS_ON);
            g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING,RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            Font primary=getFont(),small=primary.deriveFont(Math.max(px(10f),primary.getSize2D()-px(1f))),strong=small.deriveFont(Font.BOLD);
            FontMetrics pm=g.getFontMetrics(primary),sm=g.getFontMetrics(small),bm=g.getFontMetrics(strong);
            int h=getHeight(),w=getWidth(),icon=Math.min(px(23),h-px(6)),x=px(7),y=(h-icon)/2;
            Color fg=getForeground(),bg=getBackground(),muted=selected?fg:blend(fg,bg,.8),tone=kindColor();
            g.setColor(blend(tone,bg,selected?.20:.16));g.fillRoundRect(x,y,icon,icon,px(7),px(7));
            g.setColor(tone);g.setFont(strong);
            String badge=fit(presentation.badge(),bm,icon-px(3));g.drawString(badge,x+(icon-bm.stringWidth(badge))/2,y+(icon-bm.getHeight())/2+bm.getAscent());
            int labelX=x+icon+px(8),kindWidth=sm.stringWidth(presentation.kind()),kindX=Math.max(labelX,w-px(9)-kindWidth);
            g.setFont(small);g.setColor(muted);int sb=(h-sm.getHeight())/2+sm.getAscent();
            if(kindX>=labelX+px(36))g.drawString(presentation.kind(),kindX,sb);
            else kindX=w-px(6);
            int avail=Math.max(0,kindX-labelX-px(12));
            String detail=presentation.detail();int detailWidth=detail.isBlank()?0:sm.stringWidth(detail);
            // Keep the main name/signature first; show supporting type/context only if useful space remains.
            int labelWidth=pm.stringWidth(presentation.label());
            int primarySpace=Math.min(avail,labelWidth);
            if(detailWidth>0&&avail>=px(100)&&labelWidth>avail/2)primarySpace=Math.min(avail,Math.max(avail*2/3,Math.min(labelWidth,avail-px(44))));
            g.setFont(primary);g.setColor(fg);
            String label=fit(presentation.label(),pm,primarySpace);
            g.drawString(label,labelX,(h-pm.getHeight())/2+pm.getAscent());
            int detailX=labelX+pm.stringWidth(label)+px(10);
            if(!detail.isBlank()&&kindX-detailX>px(25)){g.setFont(small);g.setColor(muted);g.drawString(fit(detail,sm,kindX-detailX-px(10)),detailX,sb);}
        }finally{g.dispose();}
    }
    static String fit(String text,FontMetrics metrics,int width){
        if(width<=0)return "";
        if(metrics.stringWidth(text)<=width)return text;
        String ellipsis="…";int allowance=width-metrics.stringWidth(ellipsis);
        if(allowance<=0)return "";
        int lo=0,hi=text.length();
        while(lo<hi){int mid=(lo+hi+1)/2;if(metrics.stringWidth(text.substring(0,mid))<=allowance)lo=mid;else hi=mid-1;}
        if(lo>0&&Character.isHighSurrogate(text.charAt(lo-1)))lo--;
        return text.substring(0,lo)+ellipsis;
    }
}
