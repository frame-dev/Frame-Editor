package ch.framedev.syntax;

import static org.fife.ui.rsyntaxtextarea.TokenTypes.*;

import ch.framedev.config.Yaml;

import org.fife.ui.rsyntaxtextarea.*;

import java.util.*;
import java.util.regex.*;

import javax.swing.text.Segment;

public record Language(
        String name, List<String> extensions, Set<String> keywords, Map<Pattern, Integer> rules) {
    private static final Set<String> CONSTANTS = Set.of("true", "false", "null");

    public static Language from(Yaml y) {
        Map<Pattern, Integer> rules = new LinkedHashMap<>();
        if (y.data().containsKey("comments"))
            rules.put(
                    Pattern.compile(Pattern.quote(y.group("comments").str("line")) + ".*"),
                    COMMENT_EOL);
        if (y.data().containsKey("strings"))
            for (String s : y.list("strings")) {
                String q = Pattern.quote(s);
                rules.put(
                        Pattern.compile(q + "(?:\\\\.|(?!" + q + ").)*+(?:" + q + "|$)"),
                        LITERAL_STRING_DOUBLE_QUOTE);
            }
        if (y.data().containsKey("rules")) {
            var r = y.group("rules");
            for (String k : r.data().keySet())
                rules.put(
                        Pattern.compile(r.str(k)),
                        switch (k) {
                            case "number" -> LITERAL_NUMBER_DECIMAL_INT;
                            case "comment" -> COMMENT_EOL;
                            case "string" -> LITERAL_STRING_DOUBLE_QUOTE;
                            case "keyword", "section" -> RESERVED_WORD;
                            case "annotation" -> ANNOTATION;
                            case "type" -> DATA_TYPE;
                            case "constant", "boolean" -> LITERAL_BOOLEAN;
                            case "key", "property", "attribute" -> MARKUP_TAG_ATTRIBUTE;
                            case "operator" -> OPERATOR;
                            case "punctuation" -> SEPARATOR;
                            case "variable" -> VARIABLE;
                            case "tag" -> MARKUP_TAG_NAME;
                            case "error" -> ERROR_IDENTIFIER;
                            default -> FUNCTION;
                        });
        }
        rules.put(Pattern.compile("[\\p{L}_$][\\p{L}\\d_$]*"), IDENTIFIER);
        rules.put(Pattern.compile("\\s+"), WHITESPACE);
        return new Language(
                y.str("name"),
                y.list("extensions"),
                y.data().containsKey("keywords") ? Set.copyOf(y.list("keywords")) : Set.of(),
                rules);
    }

    public TokenMaker maker() {
        return new TokenMakerBase() {
            // The token maker is already document-local and stateful; reuse its
            // regex matchers instead of allocating a matcher collection per line.
            private final Matcher[] matchers = rules.keySet().stream()
                    .map(p -> p.matcher("").useAnchoringBounds(false).useTransparentBounds(true))
                    .toArray(Matcher[]::new);
            private final int[] types = rules.values().stream().mapToInt(Integer::intValue).toArray();

            @Override
            public Token getTokenList(Segment segment, int initial, int offset) {
                resetTokenList();
                // Segment implements CharSequence and honors its offset/count.
                // Avoid copying each line to a String merely to apply regexes.
                CharSequence line = segment;
                for (Matcher matcher : matchers) matcher.reset(line);
                try {
                    for (int i = 0; i < line.length(); ) {
                        int end = i + 1, type = OPERATOR;
                        for (int rule = 0; rule < matchers.length; rule++) {
                            Matcher m = matchers[rule];
                            if (m.region(i, line.length()).lookingAt() && m.end() > i) {
                                end = m.end();
                                type = types[rule];
                                if (type == MARKUP_TAG_ATTRIBUTE
                                        && end < line.length()
                                        && line.charAt(end) == '(') type = FUNCTION;
                                if (type == IDENTIFIER) {
                                    String word = m.group();
                                    if (CONSTANTS.contains(word)) type = LITERAL_BOOLEAN;
                                    else if (keywords.contains(word)) type = RESERVED_WORD;
                                    else if (end < line.length() && line.charAt(end) == '(')
                                        type = FUNCTION;
                                }
                                break;
                            }
                        }
                        if (type == OPERATOR && "(){}[],.;".indexOf(line.charAt(i)) >= 0)
                            type = SEPARATOR;
                        addToken(
                                segment.array,
                                segment.offset + i,
                                segment.offset + end - 1,
                                type,
                                offset + i);
                        i = end;
                    }
                    addNullToken();
                    return firstToken;
                } finally {
                    // Do not retain the backing array of a previous document revision.
                    for (Matcher matcher : matchers) matcher.reset("");
                }
            }
        };
    }
}
