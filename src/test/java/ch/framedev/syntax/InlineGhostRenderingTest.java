package ch.framedev.syntax;

import ch.framedev.config.Yaml;
import ch.framedev.editor.DocumentTab;
import ch.framedev.theme.Theme;
import javax.swing.*;
import java.awt.*;
import java.awt.image.BufferedImage;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.concurrent.*;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class InlineGhostRenderingTest {
    @Test void syntaxGhostPaintsOnlyEmptyCaretRowsInDarkAndLight(@TempDir Path root)throws Exception{
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless());
        String original="class Splash {\n    void release() {\n        \n        keep();\n    }\n}\n";
        Path file=Files.writeString(root.resolve("Splash.java"),original);
        for(String name:java.util.List.of("ShadesOfPurple","Light")){
            edt(()->{
                Theme theme;
                try(var stream=Yaml.openResource("themes/"+name+".yml")){
                    theme=new Theme(Yaml.parse(new String(stream.readAllBytes(),StandardCharsets.UTF_8)));
                }
                theme.install();
                var tab=new DocumentTab(file);theme.paint(tab,theme.fontSize());
                var area=(CodeArea)tab.area;var frame=new JFrame("Inline ghost rendering fixture");
                frame.add(tab.pane);frame.setSize(1000,500);frame.setVisible(true);frame.validate();
                try{
                    int offset=area.getLineStartOffset(2)+8;area.setCaretPosition(offset);area.getCaret().setVisible(false);
                    var caret=area.modelToView2D(offset);int y=(int)caret.getY(),x=(int)Math.ceil(caret.getX());
                    var before=paint(area);
                    area.inlineSuggestionInteraction(e->false,()->{},()->true);
                    assertTrue(area.showInlinePreview(offset,"splash = null; // Release reference"));
                    assertTrue(area.inlinePreviewVisible());assertEquals(original,area.getText());assertFalse(tab.dirty);
                    var after=paint(area);
                    assertInlineChanges(before,after,x,y,area.getLineHeight());
                    snapshot(after,name+"-inline");
                    area.clearInlineSuggestion();
                    assertEquals(original,area.getText());

                    // A multi-line ghost may occupy existing empty rows or EOF
                    // canvas, but must never obscure the following source line.
                    area.setText("class Splash {\n    void release() {\n        \n\n\n        keep();\n    }\n}\n");
                    area.setCaretPosition(area.getLineStartOffset(2)+8);area.getCaret().setVisible(false);
                    var multiBefore=paint(area);var multiCaret=area.modelToView2D(area.getCaretPosition());
                    area.inlineSuggestionInteraction(e->false,()->{},()->true);
                    assertTrue(area.showInlinePreview(area.getCaretPosition(),"splash = null;\n        // Release reference"));
                    var multiAfter=paint(area);
                    assertInlineChanges(multiBefore,multiAfter,0,(int)multiCaret.getY(),2*area.getLineHeight());
                    snapshot(multiAfter,name+"-multiline");
                    area.clearInlineSuggestion();

                    // Dense real source cannot be covered by a suggestion card.
                    area.setText(("    keep(); // preserved real source\n").repeat(120));
                    int middle=area.getLineStartOffset(8)+6;area.setCaretPosition(middle);
                    area.inlineSuggestionInteraction(e->false,()->{},()->true);
                    area.getCaret().setVisible(false);
                    var denseBefore=paint(area);
                    var denseEnd=area.modelToView2D(area.getLineEndOffset(8)-1);
                    assertTrue(area.showInlinePreview(middle,"proposed fragment\nsecond proposed row"),
                            "mid-line insertion in dense code uses labelled trailing space");
                    assertTrue(area.inlinePreviewVisible());
                    var denseAfter=paint(area);
                    assertInlineChanges(denseBefore,denseAfter,(int)denseEnd.getX(),(int)denseEnd.getY(),area.getLineHeight());
                    snapshot(denseAfter,name+"-midline");
                    area.clearInlineSuggestion();
                    frame.setSize(360,500);frame.validate();
                    area.setText("class X {\n    void run() {\n        \n        keep();\n    }\n}\n");
                    int narrow=area.getLineStartOffset(2)+8;area.setCaretPosition(narrow);area.getCaret().setVisible(false);
                    var narrowBefore=paint(area);var narrowCaret=area.modelToView2D(narrow);
                    area.inlineSuggestionInteraction(e->false,()->{},()->true);
                    String proposal="longFunctionCallWithManyArguments("+ "argument,".repeat(10)+"other);\n        keepMore();";
                    assertTrue(area.showInlinePreview(narrow,proposal));
                    assertTrue(area.inlinePreviewVisible());
                    var narrowAfter=paint(area);
                    assertInlineChanges(narrowBefore,narrowAfter,(int)narrowCaret.getX(),(int)narrowCaret.getY(),area.getLineHeight());
                    snapshot(narrowAfter,name+"-narrow");
                    area.clearInlineSuggestion();

                    // No trailing pixels on any nearby row: dedicated editor
                    // chrome displays a recoverable full preview, not over source.
                    area.setText(("keepLongExistingSource();".repeat(20)+"\n").repeat(16));
                    int full=area.getLineStartOffset(5)+5;area.setCaretPosition(full);area.getCaret().setVisible(false);
                    area.inlineSuggestionInteraction(e->false,()->{},()->true);
                    assertTrue(area.showInlinePreview(full,proposal));
                    frame.validate();
                    assertTrue(area.inlinePreviewVisible());
                    assertNotNull(tab.pane.getColumnHeader());
                    assertTrue(tab.pane.getColumnHeader().getView() instanceof JLabel);
                    JLabel header=(JLabel)tab.pane.getColumnHeader().getView();
                    assertTrue(header.getText().contains("Tab: 2 lines"));
                    assertTrue(header.getToolTipText().contains("keepMore();"));
                    assertFalse(header.isFocusable());
                    var headerImage=new BufferedImage(tab.pane.getWidth(),tab.pane.getHeight(),BufferedImage.TYPE_INT_RGB);
                    var headerGraphics=headerImage.createGraphics();try{tab.pane.paint(headerGraphics);}finally{headerGraphics.dispose();}
                    snapshot(headerImage,name+"-header");
                    area.clearInlineSuggestion();assertNull(tab.pane.getColumnHeader());
                }finally{area.clearInlineSuggestion();frame.dispose();}
                return null;
            });
        }
        assertEquals(original,Files.readString(file));
    }
    private static BufferedImage paint(CodeArea area){
        var image=new BufferedImage(area.getWidth(),area.getHeight(),BufferedImage.TYPE_INT_RGB);
        var g=image.createGraphics();try{area.paint(g);}finally{g.dispose();}return image;
    }
    private static void assertInlineChanges(BufferedImage before,BufferedImage after,int x,int y,int rows){
        int changed=0,outside=0;
        for(int py=0;py<before.getHeight();py++)for(int px=0;px<before.getWidth();px++){
            if(before.getRGB(px,py)==after.getRGB(px,py))continue;
            if(py>=y-1&&py<y+rows+1&&px>=x-2)changed++;else outside++;
        }
        assertTrue(changed>35,"expected real painted ghost glyphs, not an invisible proposal");
        assertEquals(0,outside,"ghost must not add a card or repaint other source rows");
    }
    private static void snapshot(BufferedImage image,String name)throws Exception{
        String output=System.getProperty("frame.inline.ui.snapshots","");
        if(output.isBlank())return;
        Path dir=Path.of(output).toAbsolutePath().normalize();Files.createDirectories(dir);
        ImageIO.write(image,"png",dir.resolve(name+".png").toFile());
    }
    private static <T>T edt(Callable<T> task)throws Exception{
        var future=new FutureTask<>(task);SwingUtilities.invokeAndWait(future);return future.get();
    }
}
