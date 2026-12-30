package ch.framedev.editor;

import static org.fife.ui.rsyntaxtextarea.TokenTypes.*;
import static org.junit.jupiter.api.Assertions.*;

import ch.framedev.config.Yaml;
import ch.framedev.syntax.Formats;
import ch.framedev.theme.Theme;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import javax.swing.SwingUtilities;
import org.fife.ui.rsyntaxtextarea.RSyntaxTextArea;
import org.fife.ui.rsyntaxtextarea.Token;
import org.fife.ui.rsyntaxtextarea.folding.FoldParserManager;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class BuildSyntaxTest {
    @TempDir Path root;

    @Test void detectsBuildAndMarkupFilesWithoutChangingOrdinaryLanguages() {
        for (String name : new String[]{"build.gradle", "settings.gradle", "custom.GRADLE"})
            assertEquals("text/gradle", Formats.style(Formats.extension(name)));
        for (String name : new String[]{"build.gradle.kts", "settings.gradle.kts", "custom.GRADLE.KTS"})
            assertEquals("text/gradle-kts", Formats.style(Formats.extension(name)));
        for (String name : new String[]{"pom.xml", "schema.xsd", "project.iml", "image.svg", "view.fxml"})
            assertEquals("text/xml", Formats.style(Formats.extension(name)));
        assertEquals("text/groovy", Formats.style(Formats.extension("script.groovy")));
        assertEquals("text/kotlin", Formats.style(Formats.extension("script.kts")));
        assertEquals("text/properties", Formats.style(Formats.extension("gradle.properties")));
        assertEquals("text/properties", Formats.style(Formats.extension("gradle-wrapper.properties")));
        for (String style : new String[]{"text/xml", "text/gradle", "text/gradle-kts"})
            assertNotNull(FoldParserManager.get().getFoldParser(style));
    }

    @Test void xmlPreservesMarkupAndMultilineStateAndColorsMavenProperties() throws Exception {
        String code = """
                <?xml version="1.0"?>
                <project xmlns="urn:test">
                  <version>${project.version}</version>
                  <node url="prefix/${host}/suffix"
                        other="value">&amp;</node>
                  <!-- ${ignored}
                    <hidden>not a tag</hidden> -->
                  <![CDATA[<literal>${ignored}</literal>]]>
                </project>
                """;
        withTab("pom.xml", code, tab -> {
            assertEquals("text/xml", tab.area.getSyntaxEditingStyle());
            expect(tab.area, 1, "project", MARKUP_TAG_NAME);
            expect(tab.area, 1, "xmlns", MARKUP_TAG_ATTRIBUTE);
            expect(tab.area, 1, "\"urn:test\"", MARKUP_TAG_ATTRIBUTE_VALUE);
            expect(tab.area, 2, "${project.version}", VARIABLE);
            expect(tab.area, 3, "${host}", VARIABLE);
            expect(tab.area, 4, "&amp;", MARKUP_ENTITY_REFERENCE);
            assertTrue(tab.area.getTokenListForLine(6).isComment());
            expect(tab.area, 7, "<literal>${ignored}</literal>", MARKUP_CDATA);
            assertTokenCoverage(tab.area);
            checkTheme(tab);
        });
    }

    @Test void groovyGradleDslHighlightsBlocksCallsAndPropertiesButNotComments() throws Exception {
        withTab("build.gradle", """
                plugins { id 'java' }
                repositories { mavenCentral() }
                dependencies { implementation 'g:a:1' }
                version = '1.0'
                /* plugins
                   dependencies */
                tasks.register('hello') { println 'dependencies' }
                """, tab -> {
            assertEquals("GROOVY", tab.language);
            expect(tab.area, 0, "plugins", RESERVED_WORD_2);
            expect(tab.area, 0, "id", FUNCTION);
            expect(tab.area, 1, "mavenCentral", FUNCTION);
            expect(tab.area, 2, "implementation", FUNCTION);
            expect(tab.area, 2, "'g:a:1'", LITERAL_CHAR);
            expect(tab.area, 3, "version", MARKUP_TAG_ATTRIBUTE);
            assertTrue(tab.area.getTokenListForLine(5).isComment());
            expect(tab.area, 6, "register", FUNCTION);
            expect(tab.area, 6, "'dependencies'", LITERAL_CHAR);
            assertTokenCoverage(tab.area);
            checkTheme(tab);
        });
    }

    @Test void kotlinGradleDslKeepsKotlinSyntaxAndThemedGradleSymbols() throws Exception {
        withTab("build.gradle.kts", """
                plugins { id("java") }
                dependencies { implementation("g:a:1") }
                version = "1.0"
                val count = 42
                // plugins
                """, tab -> {
            assertEquals("KOTLIN", tab.language);
            expect(tab.area, 0, "plugins", RESERVED_WORD_2);
            expect(tab.area, 1, "implementation", FUNCTION);
            expect(tab.area, 1, "\"g:a:1\"", LITERAL_STRING_DOUBLE_QUOTE);
            expect(tab.area, 2, "version", MARKUP_TAG_ATTRIBUTE);
            expect(tab.area, 3, "val", RESERVED_WORD);
            expect(tab.area, 3, "42", LITERAL_NUMBER_DECIMAL_INT);
            assertTrue(tab.area.getTokenListForLine(4).isComment());
            assertTokenCoverage(tab.area);
            checkTheme(tab);
        });
    }

    private void withTab(String name, String source, java.util.function.Consumer<DocumentTab> check)
            throws Exception {
        Path file = Files.writeString(root.resolve(name), source);
        SwingUtilities.invokeAndWait(() -> {
            try {
                DocumentTab tab = new DocumentTab(file);
                tab.syntax(Map.of());
                check.accept(tab);
            } catch (java.io.IOException ex) { throw new java.io.UncheckedIOException(ex); }
        });
    }

    private static void expect(RSyntaxTextArea area, int line, String lexeme, int type) {
        for (Token token = area.getTokenListForLine(line); token != null && token.isPaintable();
                token = token.getNextToken()) {
            if (lexeme.equals(token.getLexeme())) {
                assertEquals(type, token.getType(), lexeme);
                return;
            }
        }
        fail("Missing token in line " + line + ": " + lexeme);
    }

    private static void assertTokenCoverage(RSyntaxTextArea area) {
        for (int line = 0; line < area.getLineCount(); line++) {
            int offset;
            try { offset = area.getLineStartOffset(line); }
            catch (javax.swing.text.BadLocationException ex) { throw new AssertionError(ex); }
            StringBuilder reconstructed = new StringBuilder();
            for (Token token = area.getTokenListForLine(line); token != null && token.isPaintable();
                    token = token.getNextToken()) {
                assertEquals(offset + reconstructed.length(), token.getOffset());
                reconstructed.append(token.getLexeme());
            }
            assertEquals(area.getText().split("\n", -1)[line], reconstructed.toString());
        }
    }

    private static void checkTheme(DocumentTab tab) {
        for (String name : new String[]{"ShadesOfPurple", "Light"}) {
            try (var in = Yaml.openResource("themes/" + name + ".yml")) {
                Theme theme = new Theme(Yaml.parse(new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8)));
                theme.paint(tab, 15);
                assertEquals(theme.color("background"), tab.area.getBackground());
                assertEquals(theme.color("tag"), tab.area.getSyntaxScheme().getStyle(MARKUP_TAG_NAME).foreground);
                assertEquals(theme.color("property"), tab.area.getSyntaxScheme().getStyle(VARIABLE).foreground);
                assertEquals(theme.color("keyword"), tab.area.getSyntaxScheme().getStyle(RESERVED_WORD_2).foreground);
                assertEquals(theme.color("string"), tab.area.getSyntaxScheme().getStyle(MARKUP_CDATA).foreground);
            } catch (java.io.IOException ex) { throw new java.io.UncheckedIOException(ex); }
        }
    }
}
