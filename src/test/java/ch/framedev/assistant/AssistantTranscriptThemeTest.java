package ch.framedev.assistant;

import ch.framedev.config.Yaml;
import ch.framedev.theme.Theme;
import ch.framedev.ui.RichCodeBlock;
import org.junit.jupiter.api.Test;
import javax.swing.*;
import javax.swing.text.StyleConstants;
import java.awt.*;
import java.awt.image.BufferedImage;
import java.util.concurrent.atomic.AtomicReference;
import static org.junit.jupiter.api.Assertions.*;

class AssistantTranscriptThemeTest {
    static Theme theme(String name)throws Exception{
        try(var in=Yaml.openResource("themes/"+name+".yml")){
            return new Theme(Yaml.parse(new String(in.readAllBytes(),java.nio.charset.StandardCharsets.UTF_8)));
        }
    }
    @Test void existingConversationRethemesEveryKindOfTextWithoutLosingSelectionOrDetails()throws Exception{
        var chatRef=new AtomicReference<AssistantTranscript>();
        var scrollRef=new AtomicReference<JScrollPane>();
        var dark=theme("ShadesOfPurple");
        SwingUtilities.invokeAndWait(()->{
            dark.install();
            var chat=new AssistantTranscript("Codex");var scroll=new JScrollPane(chat);
            chatRef.set(chat);scrollRef.set(scroll);scroll.setSize(420,750);
            dark.paintToolPanel(scroll);
            chat.begin("Run the fixture");
            chat.appendActivity("command","Running command","mvn test");
            chat.appendActivity("command","Command output","sample output");
            chat.appendActivity("command","Command finished","completed exit 0");
            chat.appendAnswer("Plain prose and `inline_code` with a [link](https://example.invalid).\n\n> Quoted text\n\n| Check | Status |\n| --- | --- |\n| Core | Pass |\n\n```diff\n-oldValue\n+newValue\n```\n\nLast line.");
            chat.flush();
            assertTrue(chat.toggleActivityAt(chat.getText().replace("\r\n","\n").indexOf("mvn test")));
            int start=chat.getText().replace("\r\n","\n").indexOf("sample output");
            chat.select(start,start+"sample output".length());
        });
        for(String name:new String[]{"ShadesOfPurple","Light","Glacier","Parchment","Rosewater","Midnight"}){
            var theme=theme(name);
            SwingUtilities.invokeAndWait(()->{
                theme.install();var scroll=scrollRef.get();
                // Same path used by the workbench for detached/reattached extension tools.
                SwingUtilities.updateComponentTreeUI(scroll);theme.paintToolPanel(scroll);
            });
            // The queued theme callback must re-render existing messages, not
            // just newly streamed text. No manual transcript.flush() here.
            SwingUtilities.invokeAndWait(()->{
                try{
                    var chat=chatRef.get();var scroll=scrollRef.get();
                    assertEquals("sample output",chat.getSelectedText(),name);
                    assertEquals(theme.color("sidebar"),chat.getBackground(),name);
                    scroll.doLayout();scroll.getViewport().doLayout();
                    chat.setSize(scroll.getViewport().getExtentSize().width,750);
                    chat.getUI().getRootView(chat).setSize(chat.getWidth()-chat.getInsets().left-chat.getInsets().right,750);
                    var image=new BufferedImage(chat.getWidth(),750,BufferedImage.TYPE_INT_RGB);
                    Graphics2D g=image.createGraphics();try{chat.paint(g);}finally{g.dispose();}
                    var doc=chat.getStyledDocument();String text=doc.getText(0,doc.getLength());
                    for(String token:new String[]{"You","Run the fixture","Build / test","exit 0","mvn test","details","sample output",
                            "Codex","Plain prose","inline_code","link","Quoted text","Check","Core","diff","-oldValue","+newValue","Last line."}){
                        int offset=text.indexOf(token);assertTrue(offset>=0,name+": "+token);
                        var row=chat.modelToView2D(offset);assertNotNull(row);
                        int x=chat.getWidth()-chat.getInsets().right-8,y=(int)row.getCenterY();
                        assertTrue(y>=0&&y<image.getHeight(),name+" "+token+" "+y);
                        Color painted=new Color(image.getRGB(x,y));
                        Color foreground=StyleConstants.getForeground(doc.getCharacterElement(offset).getAttributes());
                        assertTrue(RichCodeBlock.contrast(foreground,painted)>=4.5,
                                ()->name+" "+token+" "+foreground+" against "+painted+" contrast="+RichCodeBlock.contrast(foreground,painted));
                    }
                    assertTrue(RichCodeBlock.contrast(chat.getSelectedTextColor(),chat.getSelectionColor())>=4.5);
                    assertFalse(scroll.getHorizontalScrollBar().isVisible());
                }catch(Exception ex){throw new AssertionError(ex);}
            });
        }
    }
}