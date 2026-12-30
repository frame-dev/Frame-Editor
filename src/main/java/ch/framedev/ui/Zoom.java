package ch.framedev.ui;

import java.awt.event.MouseWheelEvent;

/** Accumulate fractional trackpad motion and leave the theme's font size unchanged. */
final class Zoom {
    private double remainder;
    private int offset;

    int size(int base) {
        return Math.clamp(base + offset, 8, 72);
    }

    boolean adjust(MouseWheelEvent event, int base) {
        event.consume();
        remainder -= event.getPreciseWheelRotation();
        int steps = (int) remainder;
        remainder -= steps;
        int before = size(base);
        int after = Math.clamp(before + steps, 8, 72);
        offset = after - base;
        return before != after;
    }

    int offset() { return offset; }

    void restore(int value) {
        remainder = 0;
        offset = Math.clamp(value, -64, 64);
    }

    void reset() {
        remainder = 0;
        offset = 0;
    }
}
