package ch.framedev.ui;

import ch.framedev.assistant.AssistantTranscript;
import ch.framedev.extensions.NotificationContent;
import org.junit.jupiter.api.Test;
import javax.swing.*;
import javax.swing.text.StyleConstants;
import java.awt.*;
import java.awt.image.BufferedImage;
import static org.junit.jupiter.api.Assertions.*;

class RichCodeBlockTest {
    @Test void actualRenderedFullWidthBackgroundPaddingLanguageAndCopyableCode()throws Exception{
        SwingUtilities.invokeAndWait(()->{
            try{
                var chat=new AssistantTranscript("Codex");chat.setBackground(new Color(30,32,36));chat.setForeground(new Color(220,225,235));
                chat.begin("Show code");chat.appendAnswer("Intro\n\n```diff\n-old\n+new\n```\n\nAfter block");
                chat.flush();
                verify(chat,"diff","-old","+new","After block");
                var notification=RichContentView.render(NotificationContent.markdown("Intro\n\n```java\nint value = 1;\n```\n\nAfter block"));
                notification.setBackground(Color.WHITE);notification.setForeground(Color.BLACK);
                verify(notification,"java","int value = 1;",null,"After block");
            }catch(Exception ex){throw new AssertionError(ex);}
        });
    }
    private static void verify(JTextPane pane,String label,String code,String other,String after)throws Exception{
        String text=pane.getDocument().getText(0,pane.getDocument().getLength());
        int title=text.indexOf(label+"\n"),line=text.indexOf(code),end=text.indexOf(after);
        assertTrue(title>=0&&line>title&&end>line,text);
        var doc=pane.getStyledDocument();
        var paragraph=doc.getParagraphElement(line).getAttributes();
        assertEquals(Boolean.TRUE,paragraph.getAttribute(RichCodeBlock.BLOCK));
        assertTrue(StyleConstants.getLeftIndent(paragraph)>=12);
        assertTrue(StyleConstants.getRightIndent(paragraph)>=12);
        assertTrue(StyleConstants.getSpaceAbove(doc.getParagraphElement(title).getAttributes())>=6);
        assertEquals(Font.MONOSPACED,StyleConstants.getFontFamily(doc.getCharacterElement(line).getAttributes()));
        assertTrue(StyleConstants.isBold(doc.getCharacterElement(title).getAttributes()));
        assertNotEquals(Boolean.TRUE,doc.getParagraphElement(end).getAttributes().getAttribute(RichCodeBlock.BLOCK));
        if(other!=null)assertNotEquals(StyleConstants.getForeground(doc.getCharacterElement(line).getAttributes()),
            StyleConstants.getForeground(doc.getCharacterElement(text.indexOf(other)).getAttributes()));
        pane.setSize(320,400);
        pane.getUI().getRootView(pane).setSize(320-pane.getInsets().left-pane.getInsets().right,400);
        BufferedImage image=new BufferedImage(320,400,BufferedImage.TYPE_INT_RGB);
        var graphics=image.createGraphics();graphics.setColor(pane.getBackground());graphics.fillRect(0,0,320,400);pane.paint(graphics);graphics.dispose();
        var allocation=pane.modelToView2D(line);var normal=pane.modelToView2D(end);
        assertNotNull(allocation);assertNotNull(normal);
        // A pixel far beyond the short code text is colored too: this is a
        // real full-width paragraph panel, not merely a character highlight.
        int x=280,y=(int)(allocation.getY()+allocation.getHeight()/2);
        assertEquals(RichCodeBlock.background(pane).getRGB(),image.getRGB(x,y),"Code background must fill the empty right side");
        assertNotEquals(RichCodeBlock.background(pane).getRGB(),image.getRGB(x,(int)(normal.getY()+normal.getHeight()/2)));
        pane.select(line,line+code.length());assertEquals(code,pane.getSelectedText());
    }
}