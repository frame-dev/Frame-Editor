package ch.framedev.syntax;

import org.fife.ui.rsyntaxtextarea.Token;
import org.fife.ui.rsyntaxtextarea.TokenTypes;
import org.junit.jupiter.api.Test;
import javax.swing.text.Segment;
import java.util.*;
import java.util.regex.Pattern;
import static org.junit.jupiter.api.Assertions.*;

class CustomLanguageTokenTest {
    private record Lexeme(int type, String value, int offset) {}
    private static List<Lexeme> tokens(org.fife.ui.rsyntaxtextarea.TokenMaker maker, String text, int offset) {
        var buffer = ("unused"+text+"unused").toCharArray();
        var segment = new Segment(buffer, 6, text.length());
        var result = new ArrayList<Lexeme>();
        for(Token token=maker.getTokenList(segment, 0, offset);token!=null&&token.isPaintable();token=token.getNextToken())
            result.add(new Lexeme(token.getType(),token.getLexeme(),token.getOffset()));
        return result;
    }

    @Test void retainsRuleOrderTransparentAnchorsAndRealDocumentOffsets() {
        var rules = new LinkedHashMap<Pattern,Integer>();
        rules.put(Pattern.compile("^#[a-z]+"), TokenTypes.ANNOTATION);
        rules.put(Pattern.compile("(?<=@)[a-z]+"), TokenTypes.MARKUP_TAG_ATTRIBUTE);
        rules.put(Pattern.compile("\"[^\"]*\""), TokenTypes.LITERAL_STRING_DOUBLE_QUOTE);
        rules.put(Pattern.compile("[0-9]+"), TokenTypes.LITERAL_NUMBER_DECIMAL_INT);
        rules.put(Pattern.compile("[\\p{L}_$][\\p{L}\\d_$]*"), TokenTypes.IDENTIFIER);
        rules.put(Pattern.compile("\\s+"), TokenTypes.WHITESPACE);
        var maker = new Language("Probe",List.of("probe"),Set.of("return"),rules).maker();
        var first=tokens(maker,"#tag return @name true foo(42)",100);
        assertEquals(new Lexeme(TokenTypes.ANNOTATION,"#tag",100),first.getFirst());
        assertTrue(first.contains(new Lexeme(TokenTypes.RESERVED_WORD,"return",105)));
        assertTrue(first.contains(new Lexeme(TokenTypes.MARKUP_TAG_ATTRIBUTE,"name",113)));
        assertTrue(first.contains(new Lexeme(TokenTypes.LITERAL_BOOLEAN,"true",118)));
        assertTrue(first.contains(new Lexeme(TokenTypes.FUNCTION,"foo",123)));
        assertTrue(first.contains(new Lexeme(TokenTypes.LITERAL_NUMBER_DECIMAL_INT,"42",127)));
        assertEquals(List.of(new Lexeme(TokenTypes.LITERAL_STRING_DOUBLE_QUOTE,"\"new\"",300)),
                tokens(maker,"\"new\"",300));
        assertTrue(tokens(maker,"",900).isEmpty());
    }
}
