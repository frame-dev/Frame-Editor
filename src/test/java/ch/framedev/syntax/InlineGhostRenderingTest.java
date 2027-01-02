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
        for(String name:java.util.List.of("ShadesOfPurple","Light","Abyss","Aurora","Cobalt","Dark","Ember","Glacier","Midnight","Nord","Orchid","Parchment","Rosewater")){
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

                    // Dense mid-line source must stay untouched while the entire
                    // proposed insertion is displayed in separate editor chrome.
                    String dense=("    keep(); // preserved real source\n").repeat(120);
                    area.setText(dense);
                    int middle=area.getLineStartOffset(8)+6;area.setCaretPosition(middle);
                    area.inlineSuggestionInteraction(e->false,()->{},()->true);
                    area.getCaret().setVisible(false);
                    String middleProposal="var names = List.of(\"Coding\", \"Gaming\");\n        names.forEach(System.out::println);";
                    assertTrue(area.showInlinePreview(middle,middleProposal,"Codex"));
                    frame.validate();
                    assertTrue(area.inlinePreviewVisible());
                    assertExpanded(tab,middleProposal);
                    assertTrue(hasLabel((Container)tab.pane.getColumnHeader().getView(),"Codex"));
                    assertTrue(hasLabel((Container)tab.pane.getColumnHeader().getView(),"Tab Accept"));
                    assertEquals(dense,area.getText());snapshotPane(tab,name+"-midline");
                    area.clearInlineSuggestion();assertNull(tab.pane.getColumnHeader());

                    frame.setSize(360,500);frame.validate();
                    String narrowSource=("        keep();\n").repeat(30);
                    area.setText(narrowSource);
                    int narrow=area.getLineEndOffset(2)-1;area.setCaretPosition(narrow);area.getCaret().setVisible(false);
                    area.inlineSuggestionInteraction(e->false,()->{},()->true);
                    String proposal="longFunctionCallWithManyArguments("+ "argument,".repeat(10)+"other);\n        keepMore();";
                    assertTrue(area.showInlinePreview(narrow,proposal));frame.validate();
                    assertTrue(area.inlinePreviewVisible());var narrowDetail=assertExpanded(tab,proposal);
                    var narrowPreview=(org.fife.ui.rsyntaxtextarea.RSyntaxTextArea)narrowDetail.getViewport().getView();
                    assertTrue(narrowPreview.modelToView2D(proposal.length()).getMaxY()<=narrowDetail.getViewport().getExtentSize().height,
                            "reasonable two-line wrapped proposal should be fully visible by default");
                    assertEquals(narrowSource,area.getText());snapshotPane(tab,name+"-narrow");
                    area.clearInlineSuggestion();

                    // Oversized proposals retain all text in a bounded scrollable
                    // preview; real source remains in its own existing viewport.
                    String fullSource=("keepLongExistingSource();".repeat(20)+"\n").repeat(16);
                    area.setText(fullSource);
                    int full=area.getLineStartOffset(5)+5;area.setCaretPosition(full);area.getCaret().setVisible(false);
                    area.inlineSuggestionInteraction(e->false,()->{},()->true);
                    String oversized=proposal+"\n"+("anotherVeryLongLine("+ "x,".repeat(30)+"last);\n").repeat(8);
                    assertTrue(area.showInlinePreview(full,oversized));frame.validate();
                    assertTrue(area.inlinePreviewVisible());
                    JScrollPane detail=assertExpanded(tab,oversized);
                    assertTrue(detail.getVerticalScrollBar().isVisible());
                    assertTrue(detail.getVerticalScrollBar().getMaximum()>detail.getVerticalScrollBar().getVisibleAmount());
                    assertTrue(detail.getHeight()<=tab.pane.getHeight()/3+10);
                    assertEquals(fullSource,area.getText());snapshotPane(tab,name+"-header");
                    area.clearInlineSuggestion();assertNull(tab.pane.getColumnHeader());
                }finally{area.clearInlineSuggestion();frame.dispose();}
                return null;
            });
        }
        assertEquals(original,Files.readString(file));
    }
    private static boolean hasLabel(Container parent,String text){
        for(Component child:parent.getComponents()){if(child instanceof JLabel label&&label.getText().contains(text))return true;
            if(child instanceof Container nested&&hasLabel(nested,text))return true;}return false;
    }
    private static JScrollPane assertExpanded(DocumentTab tab,String text){
        assertNotNull(tab.pane.getColumnHeader());
        assertTrue(tab.pane.getColumnHeader().getView() instanceof JPanel);
        JPanel header=(JPanel)tab.pane.getColumnHeader().getView();
        JScrollPane detail=(JScrollPane)((BorderLayout)header.getLayout()).getLayoutComponent(BorderLayout.CENTER);
        assertTrue(detail.getViewport().getView() instanceof org.fife.ui.rsyntaxtextarea.RSyntaxTextArea);
        var preview=(org.fife.ui.rsyntaxtextarea.RSyntaxTextArea)detail.getViewport().getView();
        assertEquals(text,preview.getText(),"all proposed text must be available before Tab");
        assertFalse(preview.isEditable());assertFalse(preview.isFocusable());assertTrue(preview.getLineWrap());
        assertEquals(tab.area.getSyntaxEditingStyle(),preview.getSyntaxEditingStyle());
        return detail;
    }
    private static void snapshotPane(DocumentTab tab,String name)throws Exception{
        var img=new BufferedImage(tab.pane.getWidth(),tab.pane.getHeight(),BufferedImage.TYPE_INT_RGB);
        var g=img.createGraphics();try{tab.pane.paint(g);}finally{g.dispose();}snapshot(img,name);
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
