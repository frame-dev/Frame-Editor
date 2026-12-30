package ch.framedev.syntax;

import static org.fife.ui.rsyntaxtextarea.TokenTypes.*;

import org.fife.ui.rsyntaxtextarea.Token;
import org.fife.ui.rsyntaxtextarea.modes.YamlTokenMaker;

import java.util.regex.Pattern;

import javax.swing.text.Segment;

/** Refine plain scalars after the lexer has handled quoted strings and comments. */
public final class YamlTokens extends YamlTokenMaker {
    private static final Pattern NUMBER =
            Pattern.compile(
                    "[+-]?(?:0x[0-9a-fA-F_]+|0o[0-7_]+|(?:[0-9][0-9_]*(?:\\.[0-9_]*)?|\\.[0-9]+)(?:[eE][+-]?[0-9]+)?)");
    private static final Pattern CONSTANT =
            Pattern.compile("(?i:true|false|null|~|[+-]?\\.(?:inf|nan))");

    @Override
    public Token getTokenList(Segment line, int state, int offset) {
        Token head = super.getTokenList(line, state, offset);
        Token start = null;
        Token last = null;
        for (Token t = head; t != null; t = t.getNextToken()) {
            if (!t.isPaintable() || t.isComment()) {
                if (start != null) classify(line, offset, start, last, false);
                break;
            }
            Token next = t.getNextToken();
            boolean boundary = next == null || !next.isPaintable() || next.isWhitespace();
            boolean key =
                    t.isSingleChar(':')
                            && (boundary
                                    || next.isSingleChar('{')
                                    || next.isSingleChar('[')
                                    || (last != null
                                            && last.getType() == LITERAL_STRING_DOUBLE_QUOTE));
            boolean dash = start == null && t.isSingleChar('-') && boundary;
            if (key || dash || t.getType() == SEPARATOR || t.isSingleChar(',')) {
                if (start != null) classify(line, offset, start, last, key);
                start = null;
                last = null;
                if (t.isSingleChar(',')) t.setType(SEPARATOR);
            } else if (!t.isWhitespace()) {
                if (start == null) start = t;
                last = t;
            }
        }
        return head;
    }

    private static void classify(Segment line, int offset, Token first, Token last, boolean key) {
        int kind = MARKUP_TAG_ATTRIBUTE;
        if (!key) {
            if (first.getType() == LITERAL_STRING_DOUBLE_QUOTE || first.getType() == LITERAL_CHAR)
                return;
            var value = line.subSequence(first.getOffset() - offset, last.getEndOffset() - offset);
            if (CONSTANT.matcher(value).matches()) kind = LITERAL_BOOLEAN;
            else if (NUMBER.matcher(value).matches()) kind = LITERAL_NUMBER_DECIMAL_INT;
            else if (first.isSingleChar('&') || first.isSingleChar('*') || first.isSingleChar('!'))
                kind = ANNOTATION;
            else kind = LITERAL_STRING_DOUBLE_QUOTE;
        }
        for (Token t = first; t != last.getNextToken(); t = t.getNextToken()) {
            if (!t.isWhitespace()) t.setType(kind);
        }
    }
}
