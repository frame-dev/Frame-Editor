package ch.framedev.ui;

import javax.swing.*;
import java.awt.*;
import java.util.*;
import java.util.List;
import static ch.framedev.config.InterfaceScale.px;

/** Keeps the same controls/actions in the wide dock, and one bounded compact toolbar in side docks. */
// Runtime-only Swing component; Frame persists data, not the live component graph.
@SuppressWarnings("serial")
final class GitToolbar extends JPanel {
    private final List<JComponent> wide;
    private final List<List<JComponent>> compact;
    private final List<AbstractButton> overflowActions;
    private final JButton more;
    private final int breakpoint;
    private final Map<AbstractButton,String> wideLabels=new LinkedHashMap<>(),compactLabels;
    private final Map<AbstractButton,Insets> margins=new HashMap<>();
    private boolean showingCompact=true;

    GitToolbar(String name,String overflowName,int breakpoint,List<JComponent> wide,
               List<List<JComponent>> compactRows,List<AbstractButton> overflowActions,Map<AbstractButton,String> compactLabels){
        super(null);setName(name);this.breakpoint=breakpoint;this.wide=List.copyOf(wide);this.overflowActions=List.copyOf(overflowActions);
        this.compactLabels=Map.copyOf(compactLabels);
        more=new JButton(overflowName,new Glyph("chevronDown",12));more.setName(name+"-overflow");
        more.getAccessibleContext().setAccessibleName(overflowName+" menu");more.setToolTipText("Show remaining "+overflowName.toLowerCase(Locale.ROOT));
        more.setMargin(new Insets(px(2),px(5),px(2),px(5)));more.addActionListener(event->popup().show(more,0,more.getHeight()));
        var rows=new ArrayList<List<JComponent>>();for(int i=0;i<compactRows.size();i++){
            var row=new ArrayList<JComponent>(compactRows.get(i));if(i==0)row.add(more);rows.add(List.copyOf(row));
        }compact=List.copyOf(rows);
        for(var component:wide)add(component);add(more);
        for(var button:compactLabels.keySet()){wideLabels.put(button,button.getText());margins.put(button,button.getMargin());}
        mode(true);
    }
    /** Menu items delegate to the actual enabled/selected controls, not a parallel command implementation. */
    JPopupMenu popup(){
        var menu=new JPopupMenu();
        for(var source:overflowActions){
            JMenuItem item=source instanceof JCheckBox||source instanceof JToggleButton?new JCheckBoxMenuItem(source.getText(),source.isSelected()):new JMenuItem(source.getText(),source.getIcon());
            item.setEnabled(source.isEnabled());item.setToolTipText(source.getToolTipText());
            item.addActionListener(event->{if(source.isEnabled())source.doClick();});menu.add(item);
        }return menu;
    }
    private int available(){int width=getWidth();if(getParent()!=null&&getParent().getWidth()>0)width=getParent().getWidth();return width>0?width:px(breakpoint);}
    private boolean compactAt(int width){return width<px(breakpoint);}
    private void mode(boolean narrow){
        showingCompact=narrow;
        var shown=new HashSet<JComponent>();if(narrow)compact.forEach(shown::addAll);else shown.addAll(wide);
        for(Component child:getComponents()){boolean visible=shown.contains(child);if(child.isVisible()!=visible)child.setVisible(visible);}
        for(var entry:wideLabels.entrySet()){
            var button=entry.getKey();String text=narrow?compactLabels.get(button):entry.getValue();
            if(!Objects.equals(button.getText(),text))button.setText(text);
            Insets margin=narrow?new Insets(px(2),px(5),px(2),px(5)):margins.get(button);
            if(!Objects.equals(button.getMargin(),margin))button.setMargin(margin);
        }
    }
    @Override public Dimension getPreferredSize(){
        int width=available();
        // No hidden wide action is allowed to contribute to the side-dock minimum or preferred height.
        return new Dimension(width,preferredHeightForWidth(width));
    }
    int preferredHeightForWidth(int width){
        int height=px(2);for(var row:rows(width,compactAt(width)))height+=row.stream().mapToInt(c->c.getPreferredSize().height).max().orElse(px(24))+px(3);return height;
    }
    @Override public Dimension getMinimumSize(){return new Dimension(px(115),px(28));}
    private List<List<JComponent>> rows(int width,boolean narrow){
        if(narrow)return compact;
        var result=new ArrayList<List<JComponent>>();var row=new ArrayList<JComponent>();int used=0;
        for(var component:wide){int w=component.getPreferredSize().width;if(!row.isEmpty()&&used+w+px(4)>width-px(6)){result.add(List.copyOf(row));row.clear();used=0;}
            row.add(component);used+=w+px(4);}
        if(!row.isEmpty())result.add(List.copyOf(row));return result;
    }
    @Override public void doLayout(){
        int width=getWidth();if(width<=0)return;boolean narrow=compactAt(width);
        if(narrow!=showingCompact){mode(narrow);revalidate();}
        int y=px(2),gap=px(3);
        for(var row:rows(width,narrow)){
            int height=row.stream().mapToInt(c->c.getPreferredSize().height).max().orElse(px(24));
            int remaining=Math.max(0,width-px(6)-gap*Math.max(0,row.size()-1));
            int natural=row.stream().mapToInt(c->c.getPreferredSize().width).sum();int x=px(3),left=remaining;
            for(int i=0;i<row.size();i++){
                var c=row.get(i);int desired=c.getPreferredSize().width;
                int w=narrow&&row.size()==1?remaining:natural>remaining?Math.min(left,i==row.size()-1?left:Math.max(0,(int)((long)remaining*desired/Math.max(1,natural)))):Math.min(left,desired);
                c.setBounds(x,y,w,height);x+=w+gap;left-=w;
            }y+=height+gap;
        }
    }
}
