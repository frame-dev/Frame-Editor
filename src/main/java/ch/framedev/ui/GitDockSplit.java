package ch.framedev.ui;

import javax.swing.*;
import java.awt.*;
import static ch.framedev.config.InterfaceScale.px;

/** Git-specific split: preserve manual ratios while reserving room for diff controls and real content. */
// Runtime-only Swing component; Frame persists data, not the live component graph.
@SuppressWarnings("serial")
final class GitDockSplit extends JSplitPane {
    private final JComponent changes,diff;
    private final GitToolbar diffToolbar;
    private double wideRatio=.32,narrowRatio=.38;
    private int previousSpan=-1;
    private boolean adjusting,initialized;

    GitDockSplit(JComponent changes,JComponent diff,GitToolbar diffToolbar){
        super(HORIZONTAL_SPLIT,changes,diff);this.changes=changes;this.diff=diff;this.diffToolbar=diffToolbar;
        setName("git-dock-split");setContinuousLayout(true);setDividerSize(px(4));setBorder(null);
        addPropertyChangeListener(DIVIDER_LOCATION_PROPERTY,event->{
            if(!adjusting&&initialized&&previousSpan>0){
                double ratio=Math.clamp((double)getDividerLocation()/previousSpan,0.0,1.0);
                if(getOrientation()==VERTICAL_SPLIT)narrowRatio=ratio;else wideRatio=ratio;
            }
        });
    }
    private static void minimum(JComponent child,int width,int height){
        var size=new Dimension(Math.max(0,width),Math.max(0,height));
        if(!size.equals(child.getMinimumSize()))child.setMinimumSize(size);
    }
    @Override public void doLayout(){
        if(getWidth()<=0||getHeight()<=0){super.doLayout();return;}
        int desired=ResponsiveDockSplit.sidebar(this)||getWidth()<px(560)?VERTICAL_SPLIT:HORIZONTAL_SPLIT;
        boolean switched=getOrientation()!=desired;
        adjusting=true;
        try{
            if(switched)setOrientation(desired);
            boolean vertical=desired==VERTICAL_SPLIT;
            int span=Math.max(0,(vertical?getHeight():getWidth())-getDividerSize());
            int lower,upper;
            if(vertical){
                // History/list tabs retain at least one usable row. Reserve the compact diff toolbar
                // plus actual source viewport before allowing that list to expand further.
                int toolbar=diffToolbar.preferredHeightForWidth(getWidth());
                int listMin=px(88),diffMin=toolbar+px(80);
                if(span<listMin+diffMin){
                    listMin=Math.min(listMin,Math.max(0,Math.min(span/3,span-toolbar-px(24))));
                    diffMin=Math.max(0,span-listMin);
                }
                lower=listMin;upper=Math.max(lower,span-diffMin);
                minimum(changes,px(90),listMin);minimum(diff,px(90),diffMin);
            }else{
                lower=Math.min(px(90),span/2);upper=Math.max(lower,span-Math.min(px(115),span/2));
                minimum(changes,lower,px(60));minimum(diff,span-upper,px(60));
            }
            double ratio=vertical?narrowRatio:wideRatio;
            int intended=switched||!initialized||span!=previousSpan?(int)Math.round(ratio*span):getDividerLocation();
            int target=Math.clamp(intended,lower,upper);
            setResizeWeight(ratio);
            super.doLayout();
            if(getDividerLocation()!=target){setDividerLocation(target);super.doLayout();}
            previousSpan=span;initialized=true;
        }finally{adjusting=false;}
    }
}
