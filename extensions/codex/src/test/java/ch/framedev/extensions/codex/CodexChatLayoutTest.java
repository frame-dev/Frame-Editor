package ch.framedev.extensions.codex;

import ch.framedev.assistant.AssistantTranscript;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.*;
import java.awt.*;
import javax.swing.*;
import static org.junit.jupiter.api.Assertions.*;

class CodexChatLayoutTest {
    @Test void actualCompactPanelAtNarrowDockWidthAndReportedModel()throws Exception {
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless());
        var task=new java.util.concurrent.FutureTask<Void>(()->{
            var extension=new CodexExtension();
            var build=CodexExtension.class.getDeclaredMethod("build");build.setAccessible(true);build.invoke(extension);
            var field=CodexExtension.class.getDeclaredField("panel");field.setAccessible(true);var panel=(JPanel)field.get(extension);
            var frame=new JFrame("Layout fixture");frame.setContentPane(panel);frame.setSize(445,1000);frame.setVisible(true);
            try{
                frame.validate();
                var top=find(panel,JPanel.class,p->"codexHeader".equals(p.getName()));assertNotNull(top);
                assertTrue(top.getHeight()<140,"Header must not consume the dock: "+top.getHeight());
                assertNotNull(find(panel,JButton.class,b->b.getText().equals("Connect")&&b.isShowing()));
                assertNull(find(panel,JButton.class,b->b.getText().equals("Sign in with ChatGPT")&&b.isShowing()));
                var setup=find(panel,JButton.class,b->"codexSetup".equals(b.getName()));assertNotNull(setup);
                setup.doClick();var path=MenuSelectionManager.defaultManager().getSelectedPath();assertTrue(path.length>0);
                var menu=(JPopupMenu)path[0].getComponent();
                assertNotNull(find(menu,JMenuItem.class,b->b.getText().equals("Configure CLI")));
                assertNotNull(find(menu,JMenuItem.class,b->b.getText().equals("Install Codex")));
                menu.setVisible(false);
                var model=find(panel,JLabel.class,b->"codexModelStatus".equals(b.getName()));assertEquals("Model: unknown",model.getText());
                String actual=CodexExtension.reportedModel(JsonParser.parseString("{\"model\":\"fixture-reported-model\"}").getAsJsonObject());
                assertEquals("fixture-reported-model",actual);
                var modelField=CodexExtension.class.getDeclaredField("reportedModel");modelField.setAccessible(true);modelField.set(extension,actual);
                var update=CodexExtension.class.getDeclaredMethod("updateButtons");update.setAccessible(true);update.invoke(extension);
                assertEquals("Model: fixture-reported-model",model.getText());
                assertEquals("",CodexExtension.reportedModel(JsonParser.parseString("{}").getAsJsonObject()));
                var transcript=find(panel,AssistantTranscript.class,c->true);assertNotNull(transcript);transcript.begin("Hello");transcript.appendAnswer("**Answer**");transcript.flush();
                assertTrue(transcript.getText().replace("\r\n","\n").contains("Codex\nAnswer"));assertFalse(transcript.getText().contains("**"));
                var review=find(panel,JButton.class,b->b.getText().equals("Review changes (0)"));assertNotNull(review);assertTrue(review.isShowing());assertFalse(review.isEnabled());
                var discard=find(panel,JButton.class,b->b.getText().equals("Discard proposal"));assertNotNull(discard);assertTrue(discard.isShowing());assertFalse(discard.isEnabled());
                System.out.println("CODEX NARROW DOCK HEADER: "+top.getHeight()+"px, review controls visible, server model rendered");
            }finally{frame.dispose();extension.close();}
            return null;
        });
        SwingUtilities.invokeLater(task);task.get(15,java.util.concurrent.TimeUnit.SECONDS);
    }
    @Test void combinedShortNarrowDockCanRevealEveryControlAcrossAllPalettes()throws Exception{
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless());
        var task=new java.util.concurrent.FutureTask<Void>(()->{
            var extension=new CodexExtension();
            var build=CodexExtension.class.getDeclaredMethod("build");build.setAccessible(true);build.invoke(extension);
            var field=CodexExtension.class.getDeclaredField("panel");field.setAccessible(true);var panel=(JPanel)field.get(extension);
            var frame=new JFrame("Synthetic short Codex dock");frame.setUndecorated(true);frame.setAutoRequestFocus(false);frame.setFocusableWindowState(false);
            frame.setContentPane(panel);frame.setSize(275,386);frame.addNotify();frame.validate();
            try{
                var scroll=find(panel,JScrollPane.class,c->"codexDockScroll".equals(c.getName()));assertNotNull(scroll);
                for(String name:java.util.List.of("Abyss","Aurora","Cobalt","Dark","Ember","Glacier","Light","Midnight","Nord","Orchid","Parchment","Rosewater","ShadesOfPurple")){
                    ch.framedev.theme.Theme theme;
                    try(var in=ch.framedev.config.Yaml.openResource("themes/"+name+".yml")){
                        theme=new ch.framedev.theme.Theme(ch.framedev.config.Yaml.parse(new String(in.readAllBytes(),java.nio.charset.StandardCharsets.UTF_8)));
                    }
                    theme.install();SwingUtilities.updateComponentTreeUI(panel);theme.paintToolPanel(panel);
                    for(Dimension size:java.util.List.of(new Dimension(275,386),new Dimension(320,440),new Dimension(445,800))){
                        frame.setSize(size);frame.validate();scroll.getViewport().doLayout();frame.validate();scroll.getViewport().setViewPosition(new Point());
                        var view=(JComponent)scroll.getViewport().getView();
                        if(size.height<450)assertTrue(view.getHeight()>scroll.getViewport().getExtentSize().height,"Short dock must scroll "+name);
                        var header=find(panel,JComponent.class,c->"codexHeader".equals(c.getName()));
                        var heading=find(panel,JLabel.class,c->"codexHeading".equals(c.getName()));
                        var badge=find(panel,JLabel.class,c->"codexConnectionBadge".equals(c.getName()));
                        var settings=find(panel,JButton.class,c->"codexSettings".equals(c.getName()));
                        var setup=find(panel,JButton.class,c->"codexSetup".equals(c.getName()));
                        for(Component a:java.util.List.of(heading,badge,settings,setup))for(Component b:java.util.List.of(heading,badge,settings,setup))
                            if(a!=b)assertFalse(SwingUtilities.convertRectangle(a.getParent(),a.getBounds(),header).intersects(
                                SwingUtilities.convertRectangle(b.getParent(),b.getBounds(),header)),name+" overlapping header controls "+size);
                        for(String text:java.util.List.of("Connect","Settings","Setup","History","Attach…","New chat","Send","Cancel","Review changes (0)","Discard proposal"))
                            reveal(scroll,find(panel,JButton.class,b->text.equals(b.getText())),name+" "+size+" "+text);
                        for(String component:java.util.List.of("codexMessageInput","codexModelPicker","codexAccessPicker"))
                            reveal(scroll,find(panel,JComponent.class,c->component.equals(c.getName())),name+" "+size+" "+component);
                        reveal(scroll,find(panel,JComboBox.class,c->"Codex mode".equals(c.getAccessibleContext().getAccessibleName())),name+" mode");
                    }
                }
            }finally{frame.dispose();extension.close();}
            return null;
        });
        SwingUtilities.invokeLater(task);task.get(40,java.util.concurrent.TimeUnit.SECONDS);
    }
    private static void reveal(JScrollPane scroll,JComponent control,String scope){
        assertNotNull(control,scope);assertTrue(control.isVisible(),scope);
        var viewport=scroll.getViewport();var view=(JComponent)viewport.getView();
        var bounds=SwingUtilities.convertRectangle(control.getParent(),control.getBounds(),view);
        assertTrue(bounds.width>0&&bounds.height>0&&bounds.x>=0&&bounds.y>=0&&bounds.x+bounds.width<=view.getWidth()&&bounds.y+bounds.height<=view.getHeight(),scope+" bounds="+bounds+" body="+view.getSize());
        view.scrollRectToVisible(bounds);
        assertTrue(viewport.getViewRect().contains(bounds),scope+" not reachable by vertical scroll "+bounds+" viewport="+viewport.getViewRect());
    }
    private static <T extends Component>T find(Container p,Class<T> type,java.util.function.Predicate<T> predicate){
        for(Component c:p.getComponents()){
            if(type.isInstance(c)&&predicate.test(type.cast(c)))return type.cast(c);
            if(c instanceof Container child){var result=find(child,type,predicate);if(result!=null)return result;}
        }
        return null;
    }
}