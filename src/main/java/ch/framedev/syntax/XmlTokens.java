package ch.framedev.syntax;

import static org.fife.ui.rsyntaxtextarea.TokenTypes.*;

import java.util.regex.Pattern;
import javax.swing.text.Segment;
import org.fife.ui.rsyntaxtextarea.Token;
import org.fife.ui.rsyntaxtextarea.modes.XMLTokenMaker;

/** Retain the stateful XML lexer; distinguish Maven/property references within XML values. */
public final class XmlTokens extends XMLTokenMaker {
    private static final Pattern PROPERTY = Pattern.compile("\\$\\{[a-zA-Z_][a-zA-Z0-9_.-]*}");

    @Override
    public void addToken(char[] text, int start, int end, int type, int offset) {
        if (type != IDENTIFIER && type != MARKUP_TAG_ATTRIBUTE_VALUE) {
            super.addToken(text, start, end, type, offset);
            return;
        }
        var matches = PROPERTY.matcher(new Segment(text, start, end - start + 1));
        int cursor = start;
        while (matches.find()) {
            int first = start + matches.start();
            int last = start + matches.end();
            if (first > cursor) super.addToken(text, cursor, first - 1, type, offset + cursor - start);
            super.addToken(text, first, last - 1, VARIABLE, offset + first - start);
            cursor = last;
        }
        if (cursor <= end) super.addToken(text, cursor, end, type, offset + cursor - start);
    }
}
