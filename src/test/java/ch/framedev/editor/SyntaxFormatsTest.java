package ch.framedev.editor;
import ch.framedev.syntax.Formats;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
class SyntaxFormatsTest {
    @Test void commonAndDotfileFormats() {
        assertEquals("yaml", Formats.extension("config.yaml"));
        assertEquals("text/yaml", Formats.style(Formats.extension("config.YML")));
        assertEquals("text/json", Formats.style(Formats.extension("settings.jsonc")));
        assertEquals("text/python", Formats.style(Formats.extension("main.py")));
        assertEquals("toml", Formats.extension("pyproject.toml"));
        assertEquals("json", Formats.extension(".prettierrc"));
        assertEquals("ini", Formats.extension(".env.local"));
        assertEquals("makefile", Formats.extension("Makefile"));
    }

    @Test void phpAndEmbeddedHtmlUseThemeBackground(@org.junit.jupiter.api.io.TempDir java.nio.file.Path root) throws Exception {
        var file=java.nio.file.Files.writeString(root.resolve("index.php"),
            "<?php\ninclude __DIR__ . '/partials/head.php';\n?>\n<div>text</div>\n");
        javax.swing.SwingUtilities.invokeAndWait(()->{
            try {
                var tab=new DocumentTab(file);
                tab.syntax(java.util.Map.of());
                assertEquals("text/php",tab.area.getSyntaxEditingStyle());
                try(var in=ch.framedev.config.Yaml.openResource("themes/ShadesOfPurple.yml")){
                    var theme=new ch.framedev.theme.Theme(ch.framedev.config.Yaml.parse(new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8)));
                    theme.paint(tab,15);
                    assertFalse(tab.area.getHighlightSecondaryLanguages());
                    boolean found=false;
                    for(var token=tab.area.getTokenListForLine(1);token!=null&&token.isPaintable();token=token.getNextToken()){
                        if(token.getLanguageIndex()>0) {
                            found=true;
                            var background=tab.area.getBackgroundForToken(token);
                            assertTrue(background==null||background.equals(theme.color("background")),"Unexpected embedded-language background: "+background);
                        }
                    }
                    assertTrue(found,"PHP lexer must report embedded PHP tokens");
                }
            } catch(java.io.IOException ex){throw new java.io.UncheckedIOException(ex);}
        });
    }
}
