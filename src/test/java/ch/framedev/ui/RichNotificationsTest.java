package ch.framedev.ui;

import ch.framedev.config.Yaml;
import ch.framedev.extensions.NotificationContent;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import javax.swing.*;
import javax.swing.text.*;
import java.awt.*;
import java.nio.file.*;
import java.util.concurrent.*;
import static org.junit.jupiter.api.Assertions.*;

class RichNotificationsTest {
    private static <T>T edt(Callable<T> task)throws Exception{var f=new FutureTask<>(task);SwingUtilities.invokeAndWait(f);return f.get(15,TimeUnit.SECONDS);}
    private static <T extends Component>T find(Container parent,Class<T> type,java.util.function.Predicate<T> predicate){
        for(Component c:parent.getComponents()){
            if(type.isInstance(c)&&predicate.test(type.cast(c)))return type.cast(c);
            if(c instanceof Container child){var found=find(child,type,predicate);if(found!=null)return found;}
        }return null;
    }
    private static String documentText(JTextPane pane)throws Exception{return pane.getDocument().getText(0,pane.getDocument().getLength());}
    @Test void safeMarkdownHtmlCssAndPlainLiteral()throws Exception{
        edt(()->{
            var markdown=RichContentView.render(NotificationContent.markdown("**Bold** \n\n- Item\n\n`code` [link](javascript:alert(1)) ![remote](https://example.invalid/x) <b>raw</b>"));
            String m=documentText(markdown);assertTrue(m.contains("Bold"));assertTrue(m.contains("Item"));assertTrue(m.contains("code"));
            assertTrue(m.contains("<b>raw</b>"),m);assertFalse(m.contains("javascript:"));assertFalse(m.contains("example.invalid"));
            assertTrue(StyleConstants.isBold(markdown.getStyledDocument().getCharacterElement(m.indexOf("Bold")).getAttributes()));
            assertEquals(Font.MONOSPACED,StyleConstants.getFontFamily(markdown.getStyledDocument().getCharacterElement(m.indexOf("code")).getAttributes()));
            var html=RichContentView.render(NotificationContent.html("""
                <style>.warn { color: #963333; font-weight: bold; background-image:url(https://example.invalid/x); }
                @import url(https://example.invalid/y);</style>
                <p class="warn" style="font-style:italic">Error text</p>
                <script>neverExecute()</script><iframe src="https://example.invalid/evil">evil frame</iframe>
                <img src="file:///secret" alt="fixture"><a href="javascript:evil()">Link label</a>
                <p style="background-color:#334455; font-size:99px">Bounded</p>
                """));
            String h=documentText(html);assertTrue(h.contains("Error text"),h);assertTrue(h.contains("[Image omitted: fixture]"));assertTrue(h.contains("Link label"));
            assertFalse(h.contains("neverExecute"));assertFalse(h.contains("evil frame"));assertFalse(h.contains("file:///"));assertFalse(h.contains("https://"));
            var attrs=html.getStyledDocument().getCharacterElement(h.indexOf("Error text")).getAttributes();
            assertEquals(new Color(0x963333),StyleConstants.getForeground(attrs));assertTrue(StyleConstants.isBold(attrs));assertTrue(StyleConstants.isItalic(attrs));
            var bounded=html.getStyledDocument().getCharacterElement(h.indexOf("Bounded")).getAttributes();
            assertEquals(new Color(0x334455),StyleConstants.getBackground(bounded));assertEquals(24,StyleConstants.getFontSize(bounded));
            assertFalse(html.isEditable());assertFalse(html.getEditorKit() instanceof javax.swing.text.html.HTMLEditorKit);assertEquals(0,html.getHyperlinkListeners().length);
            var plain=RichContentView.render(NotificationContent.plain("<b>literal</b> **plain**"));
            assertEquals("<b>literal</b> **plain**",documentText(plain));
            return null;
        });
    }
    @Test void genuineExtensionJarPostsRichToastHistoryAndLifetimeProtectedAction(@TempDir Path root)throws Exception{
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless());
        var compiler=javax.tools.ToolProvider.getSystemJavaCompiler();Assumptions.assumeTrue(compiler!=null);
        String original=System.getProperty("user.home");
        try{System.setProperty("user.home",root.resolve("home").toString());Yaml.install();
            var prefs=Yaml.read(Yaml.HOME.resolve("settings.yml"));prefs.data().put("autoUpdateLanguageServers",false);prefs.data().put("languageServers",false);prefs.save(Yaml.HOME.resolve("settings.yml"));
        }finally{System.setProperty("user.home",original);}
        Path directory=Files.createDirectories(Yaml.HOME.resolve("extensions"));Path classes=Files.createDirectory(root.resolve("classes"));
        Path source=Files.writeString(root.resolve("Demo.java"),"""
          package sample;
          import ch.framedev.extensions.*;
          public class Demo implements FrameExtension {
            public String id(){return "notify.sample";}
            public String name(){return "Notify sample";}
            public void activate(ExtensionContext c){
                c.registerCommand("markdown","Markdown notice",()->c.notifyRich("Build",NotificationContent.markdown("**Build failed**"),true,"Retry",()->c.status("retried")));
                c.registerCommand("html","HTML notice",()->c.notifyRich("Index",NotificationContent.html("<p style='color:#123456'>Index ready</p>"),false,"Continue",()->c.status("continued")));
                c.registerCommand("plain","Plain notice",()->c.notifyUser("Literal","<b>literal</b>",false,null,null));
            }
          }
          """);
        assertEquals(0,compiler.run(null,null,null,"--release","25","-cp",System.getProperty("java.class.path"),"-d",classes.toString(),source.toString()));
        Path jar=directory.resolve("notify.jar");
        try(var output=new java.util.jar.JarOutputStream(Files.newOutputStream(jar));var paths=Files.walk(classes)){
            for(Path f:paths.filter(Files::isRegularFile).toList()){output.putNextEntry(new java.util.jar.JarEntry(classes.relativize(f).toString().replace((char)92,'/')));Files.copy(f,output);output.closeEntry();}
            output.putNextEntry(new java.util.jar.JarEntry("META-INF/services/ch.framedev.extensions.FrameExtension"));output.write("sample.Demo".getBytes());output.closeEntry();
        }
        Editor editor=edt(()->new Editor(new String[0]));
        try{
            var field=Editor.class.getDeclaredField("extensions");field.setAccessible(true);var host=(ExtensionHost)field.get(editor);
            edt(()->{host.activate(jar);editor.setVisible(true);editor.actions.get("extension.notify.sample.markdown").actionPerformed(null);return null;});
            edt(()->{
                var n=editor.notifications.history().getFirst();assertEquals(NotificationContent.Format.MARKDOWN,n.format());assertTrue(n.error());
                var card=find(editor.getLayeredPane(),JPanel.class,p->"frameNotification".equals(p.getName()));
                var body=find(card,JTextPane.class,p->"richContent".equals(p.getName()));assertNotNull(body);assertFalse(body.isFocusable());
                assertEquals("Build failed\n",documentText(body));
                assertTrue(StyleConstants.isBold(body.getStyledDocument().getCharacterElement(0).getAttributes()));
                find(card,JButton.class,b->"Retry".equals(b.getText())).doClick();return null;
            });
            assertEquals("retried",edt(editor.status::getText));
            edt(()->{editor.actions.get("extension.notify.sample.html").actionPerformed(null);return null;});
            edt(()->{
                assertEquals(NotificationContent.Format.HTML,editor.notifications.history().getFirst().format());
                editor.actions.get("notifications").actionPerformed(null);
                var rich=find(editor.terminals.docks.group(DockManager.Position.RIGHT),JTextPane.class,p->"richContent".equals(p.getName()));
                assertNotNull(rich);String text=documentText(rich);assertTrue(text.contains("Index ready"),text);
                assertEquals(new Color(0x123456),StyleConstants.getForeground(rich.getStyledDocument().getCharacterElement(text.indexOf("Index ready")).getAttributes()));
                editor.terminals.docks.collapse(DockManager.Position.RIGHT);
                editor.actions.get("extension.notify.sample.plain").actionPerformed(null);return null;
            });
            edt(()->{
                assertEquals(NotificationContent.Format.PLAIN,editor.notifications.history().getFirst().format());
                var card=find(editor.getLayeredPane(),JPanel.class,p->"frameNotification".equals(p.getName()));
                var plain=find(card,JTextArea.class,t->t.getText().equals("<b>literal</b>"));assertNotNull(plain);
                var oldAction=editor.notifications.history().stream().filter(n->n.format()==NotificationContent.Format.HTML).findFirst().orElseThrow().action();
                host.disableExtension("notify.jar");editor.status.setText("disabled");oldAction.run();return null;
            });
            assertEquals("disabled",edt(editor.status::getText));
        }finally{edt(()->{editor.dispose();return null;});}
    }
}