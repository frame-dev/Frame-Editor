package ch.framedev.ui;

import javax.swing.*;
import java.awt.*;

/** A split that keeps the same children and selections when moved between docks. */
// Runtime-only Swing component; Frame persists data, not the live component graph.
@SuppressWarnings("serial")
final class ResponsiveDockSplit extends JSplitPane {
    private boolean initialized;
    private double wideRatio, narrowRatio;
    private int previousSpan;

    ResponsiveDockSplit(double wideRatio, double narrowRatio) {
        super(HORIZONTAL_SPLIT);
        this.wideRatio = wideRatio;
        this.narrowRatio = narrowRatio;
        setContinuousLayout(true);
        setDividerSize(4);
        setBorder(BorderFactory.createEmptyBorder());
    }

    static boolean sidebar(Component component) {
        for (Container parent = component.getParent(); parent != null; parent = parent.getParent())
            if ("leftToolDock".equals(parent.getName()) || "rightToolDock".equals(parent.getName()))
                return true;
        return false;
    }

    @Override public void doLayout() {
        if (getWidth() <= 0 || getHeight() <= 0) {
            super.doLayout();
            return;
        }
        int desired = sidebar(this) || getWidth() < 560 ? VERTICAL_SPLIT : HORIZONTAL_SPLIT;
        boolean changed = desired != getOrientation();
        if (changed && initialized && previousSpan > 0) {
            double ratio = Math.clamp((double) getDividerLocation() / previousSpan, .2, .8);
            if (getOrientation() == HORIZONTAL_SPLIT) wideRatio = ratio;
            else narrowRatio = ratio;
        }
        if (changed) setOrientation(desired);
        if (changed || !initialized) {
            initialized = true;
            double ratio = desired == HORIZONTAL_SPLIT ? wideRatio : narrowRatio;
            setResizeWeight(ratio);
            super.doLayout();
            setDividerLocation(ratio);
        }
        super.doLayout();
        previousSpan = (desired == HORIZONTAL_SPLIT ? getWidth() : getHeight()) - getDividerSize();
    }
}