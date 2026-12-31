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
                var top=((BorderLayout)panel.getLayout()).getLayoutComponent(BorderLayout.NORTH);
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
    private static <T extends Component>T find(Container p,Class<T> type,java.util.function.Predicate<T> predicate){
        for(Component c:p.getComponents()){
            if(type.isInstance(c)&&predicate.test(type.cast(c)))return type.cast(c);
            if(c instanceof Container child){var result=find(child,type,predicate);if(result!=null)return result;}
        }
        return null;
    }
}