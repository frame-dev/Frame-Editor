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
    private final PlainOutput plain=new PlainOutput();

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
            plain.reset();
        }
        area.setText(text);
    }

    void append(long id, String text) {
        if (text.isEmpty()) return;
        synchronized (this) {
            if (id != generation) return;
            text=plain.accept(text);
            if(text.isEmpty())return;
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

    /** Strip terminal control sequences from plain-text (not PTY) consoles, carrying split sequences across chunks. */
    static final class PlainOutput {
        private enum Mode { TEXT, ESC, CSI, STRING, STRING_ESC }
        private Mode mode=Mode.TEXT;
        private boolean cr;
        void reset(){mode=Mode.TEXT;cr=false;}
        String accept(String input){
            var output=new StringBuilder(input.length());
            for(int i=0;i<input.length();i++){
                char c=input.charAt(i);
                switch(mode){
                    case TEXT -> {
                        if(cr){cr=false;if(c=='\n')continue;}
                        if(c=='\r'){output.append('\n');cr=true;}
                        else if(c==27)mode=Mode.ESC;
                        else if(c==0x9b)mode=Mode.CSI;
                        else if(c==0x9d||c==0x90||c==0x9f||c==0x9e)mode=Mode.STRING;
                        else if(c=='\n'||c=='\t'||!Character.isISOControl(c))output.append(c);
                    }
                    case ESC -> {
                        if(c=='[')mode=Mode.CSI;
                        else if(c==']'||c=='P'||c=='_'||c=='^'||c=='X')mode=Mode.STRING;
                        else if(c>=0x30&&c<=0x7e)mode=Mode.TEXT;
                        else if(c==27)mode=Mode.ESC;
                        else if(c=='\n'||c=='\r'){mode=Mode.TEXT;output.append('\n');}
                    }
                    case CSI -> {
                        if(c>=0x40&&c<=0x7e)mode=Mode.TEXT;
                        else if(c==27)mode=Mode.ESC;
                        else if(c=='\n'||c=='\r'){mode=Mode.TEXT;output.append('\n');}
                    }
                    case STRING -> {
                        if(c==7||c==0x9c)mode=Mode.TEXT;
                        else if(c==27)mode=Mode.STRING_ESC;
                        else if(c=='\n'||c=='\r'){mode=Mode.TEXT;output.append('\n');}
                    }
                    case STRING_ESC -> {
                        if(c=='\\'||c==0x9c)mode=Mode.TEXT;
                        else if(c!='\u001b')mode=Mode.STRING;
                    }
                }
            }
            return output.toString();
        }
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
        // A reader selecting output should not lose the selection when a new line arrives.
        if (follow && area.getSelectionStart()==area.getSelectionEnd()) area.setCaretPosition(document.getLength());
    }
}