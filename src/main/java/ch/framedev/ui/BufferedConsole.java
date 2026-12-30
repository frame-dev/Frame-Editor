package ch.framedev.ui;

import javax.swing.*;
import javax.swing.text.BadLocationException;
import javax.swing.text.DefaultCaret;

/** Coalesced, bounded console output. Background producers never touch Swing documents. */
final class BufferedConsole {
    static final int LIMIT = 400_000;
    private static final int KEEP = 300_000;
    private static final String TRUNCATED = "[Earlier output truncated]\n";
    private final JTextArea area;
    private final StringBuilder pending = new StringBuilder();
    private long generation;
    private boolean scheduled, dropped;

    BufferedConsole(JTextArea area) {
        this.area = area;
        if (area.getCaret() instanceof DefaultCaret caret) caret.setUpdatePolicy(DefaultCaret.NEVER_UPDATE);
    }

    /** Called on the EDT before a new run; delayed output from the old run is discarded. */
    void reset(long id, String text) {
        synchronized (this) {
            generation = id;
            pending.setLength(0);
            dropped = false;
        }
        area.setText(text);
    }

    void append(long id, String text) {
        if (text.isEmpty()) return;
        synchronized (this) {
            if (id != generation) return;
            if (text.length() >= LIMIT) {
                pending.setLength(0);
                pending.append(text, text.length() - KEEP, text.length());
                dropped = true;
            } else {
                pending.append(text);
                if (pending.length() > LIMIT) {
                    pending.delete(0, pending.length() - KEEP);
                    dropped = true;
                }
            }
            if (scheduled) return;
            scheduled = true;
        }
        SwingUtilities.invokeLater(this::drain);
    }

    private void drain() {
        String chunk;
        boolean truncated;
        synchronized (this) {
            chunk = pending.toString();
            pending.setLength(0);
            truncated = dropped;
            dropped = false;
            scheduled = false;
        }
        if (chunk.isEmpty()) return;
        var scroll = (JScrollPane) SwingUtilities.getAncestorOfClass(JScrollPane.class, area);
        boolean follow = true;
        if (scroll != null) {
            var bar = scroll.getVerticalScrollBar();
            follow = bar.getValue() + bar.getVisibleAmount() >= bar.getMaximum() - 4;
        }
        if (truncated) chunk = TRUNCATED + chunk;
        area.append(chunk);
        var document = area.getDocument();
        if (document.getLength() > LIMIT) {
            try {
                document.remove(0, document.getLength() - KEEP);
                document.insertString(0, TRUNCATED, null);
            } catch (BadLocationException ex) {
                throw new IllegalStateException("Console document bounds changed on EDT", ex);
            }
        }
        if (follow) area.setCaretPosition(document.getLength());
    }
}