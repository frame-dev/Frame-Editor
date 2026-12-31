package ch.framedev.assistant;

import org.junit.jupiter.api.Test;
import javax.swing.*;
import javax.swing.text.*;
import static org.junit.jupiter.api.Assertions.*;

class AssistantTranscriptTest {
    @Test void streamingMarkdownRoleAndDiffAreStyledWithoutHtmlOrExternalResources() throws Exception {
        SwingUtilities.invokeAndWait(()->{
            var chat=new AssistantTranscript("Codex");
            chat.begin("literal **user**");
            chat.appendAnswer("## Answer\n\n**Bold** and `code`.\n\n- first\n- second\n\n```diff\n-old\n");
            chat.flush();
            chat.appendAnswer("+new\n```\n\n![tracking](https://example.invalid/image) [click](javascript:alert(1)) <img src=x>\n");
            chat.flush();
            String text=chat.getText().replace("\r\n","\n");
            assertTrue(text.contains("You\nliteral **user**"),text);
            assertTrue(text.contains("Codex\nAnswer"),text);
            assertTrue(text.contains("Bold and code."),text);
            assertTrue(text.contains("•  first"),text);
            assertTrue(text.contains("diff\n-old\n+new"),text);
            assertTrue(text.contains("[Image omitted: tracking]"),text);
            assertTrue(text.contains("<img src=x>"),text);
            assertFalse(text.contains("```"));assertFalse(text.contains("https://example.invalid/image"));
            assertFalse(text.contains("javascript:"));
            assertFalse(chat.isEditable());assertFalse(chat.getEditorKit() instanceof javax.swing.text.html.HTMLEditorKit);
            StyledDocument doc=chat.getStyledDocument();
            assertTrue(StyleConstants.isBold(doc.getCharacterElement(text.indexOf("Bold")).getAttributes()));
            assertEquals(java.awt.Font.MONOSPACED,StyleConstants.getFontFamily(doc.getCharacterElement(text.indexOf("-old")).getAttributes()));
            assertNotEquals(StyleConstants.getForeground(doc.getCharacterElement(text.indexOf("-old")).getAttributes()),
                    StyleConstants.getForeground(doc.getCharacterElement(text.indexOf("+new")).getAttributes()));
            chat.note("Review pending");chat.flush();assertTrue(chat.getText().replace("\r\n","\n").contains("Status\nReview pending"));
            chat.begin("second prompt");chat.appendAnswer("second answer");chat.flush();assertTrue(chat.getText().replace("\r\n","\n").contains("Review pending"));assertTrue(chat.getText().replace("\r\n","\n").endsWith("second answer\n\n"));
            chat.clearConversation();assertTrue(chat.getText().replace("\r\n","\n").isEmpty());
        });
    }
}