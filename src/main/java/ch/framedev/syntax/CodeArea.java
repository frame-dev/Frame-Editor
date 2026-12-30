package ch.framedev.syntax;

import static org.fife.ui.rsyntaxtextarea.TokenTypes.*;

import org.fife.ui.rsyntaxtextarea.RSyntaxTextArea;
import org.fife.ui.rsyntaxtextarea.Token;

import java.awt.*;
import java.awt.event.*;
import java.util.ArrayList;
import java.util.Set;
import java.util.TreeSet;

import javax.swing.*;
import javax.swing.text.BadLocationException;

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
        if (pos < 0 || pos > getDocument().getLength() || pos == getCaretPosition()) return;
        if (!extras.remove(Integer.valueOf(pos))) extras.add(pos);
        repaint();
    }

    @Override
    protected void processMouseEvent(MouseEvent event) {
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
        super.processKeyEvent(event);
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
        g.setColor(getCaretColor());
        for (int position : extras)
            try {
                var r = modelToView2D(position);
                if (r != null) g.fillRect((int) r.getX(), (int) r.getY(), 2, (int) r.getHeight());
            } catch (BadLocationException ignored) {
            }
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
