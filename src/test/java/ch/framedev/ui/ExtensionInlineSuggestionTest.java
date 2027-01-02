package ch.framedev.ui;

import ch.framedev.config.Yaml;
import ch.framedev.extensions.ExtensionContext;
import ch.framedev.syntax.CodeArea;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import javax.swing.*;
import javax.tools.ToolProvider;
import java.awt.*;
import java.awt.event.*;
import java.awt.image.BufferedImage;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.concurrent.FutureTask;
import java.util.jar.*;
import static org.junit.jupiter.api.Assertions.*;

class ExtensionInlineSuggestionTest {
    @TempDir static Path home;
    private static final String RESULT="frame.test.inline.result",CANCEL="frame.test.inline.cancel";
    @BeforeAll static void config()throws Exception{
        String old=System.getProperty("user.home");
        try{
            System.setProperty("user.home",home.toString());Yaml.install();
            Path settings=Yaml.HOME.resolve("settings.yml");
            Files.writeString(settings,Files.readString(settings)
                    .replace("autoUpdateLanguageServers: true","autoUpdateLanguageServers: false")
                    .replace("languageServers: true","languageServers: false"));
        }finally{System.setProperty("user.home",old);}
    }
    @Test void methodsAreAdditive()throws Exception{
        assertTrue(ExtensionContext.class.getMethod("beginInlineSuggestion",Runnable.class).isDefault());
        assertTrue(ExtensionContext.class.getMethod("showInlineSuggestion",ExtensionContext.InlineSuggestionRequest.class,String.class).isDefault());
        assertTrue(ExtensionContext.class.getMethod("cancelInlineSuggestion",ExtensionContext.InlineSuggestionRequest.class).isDefault());
    }
    @Test void actualExtensionPreviewOnlyAcceptsExplicitCurrentInsertionAndCancelsStaleRequests(@TempDir Path root)throws Exception{
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless());
        Assumptions.assumeTrue(ToolProvider.getSystemJavaCompiler()!=null);
        Path directory=Files.createDirectories(Yaml.HOME.resolve("extensions"));
        Path source=Files.writeString(root.resolve("InlinePlugin.java"),"""
                package sample;
                import ch.framedev.extensions.*;
                public final class InlinePlugin implements FrameExtension {
                    private ExtensionContext.InlineSuggestionRequest request;
                    public String id(){return "inlinefixture";}
                    public String name(){return "Inline fixture";}
                    public void activate(ExtensionContext context){
                        context.registerCommand("begin","Request inline",()->{
                            request=context.beginInlineSuggestion(()->System.setProperty("frame.test.inline.cancel",
                                Integer.toString(Integer.getInteger("frame.test.inline.cancel",0)+1))).orElse(null);
                            System.setProperty("frame.test.inline.result",Boolean.toString(request!=null));
                        });
                        context.registerCommand("offer","Deliver inline",()->System.setProperty("frame.test.inline.result",
                            Boolean.toString(request!=null&&context.showInlineSuggestion(request," world"))));
                        context.registerCommand("multi","Deliver multiline",()->System.setProperty("frame.test.inline.result",
                            Boolean.toString(request!=null&&context.showInlineSuggestion(request," first\\nsecond\\nthird"))));
                        context.registerCommand("cancel","Cancel inline",()->context.cancelInlineSuggestion(request));
                    }
                }
                """);
        Path classes=Files.createDirectory(root.resolve("classes"));
        assertEquals(0,ToolProvider.getSystemJavaCompiler().run(null,null,null,"--release","25","-cp",
                System.getProperty("java.class.path"),"-d",classes.toString(),source.toString()));
        Path jar=directory.resolve("fixture.jar");
        try(var archive=new JarOutputStream(Files.newOutputStream(jar))){
            archive.putNextEntry(new JarEntry("sample/InlinePlugin.class"));Files.copy(classes.resolve("sample/InlinePlugin.class"),archive);archive.closeEntry();
            archive.putNextEntry(new JarEntry("META-INF/services/ch.framedev.extensions.FrameExtension"));
            archive.write("sample.InlinePlugin".getBytes(StandardCharsets.UTF_8));archive.closeEntry();
        }
        Path file=Files.writeString(root.resolve("first.txt"),"hello");
        Path second=Files.writeString(root.resolve("second.txt"),"second");
        System.clearProperty(CANCEL);System.clearProperty(RESULT);
        try{
            FutureTask<Void> test=new FutureTask<>(()->{
                var editor=new Editor(new String[0]);
                editor.setSize(1000,700);editor.setVisible(true);
                try{
                    var field=Editor.class.getDeclaredField("extensions");field.setAccessible(true);
                    var host=(ExtensionHost)field.get(editor);
                    host.enableExtension("fixture.jar");
                    editor.open(file);editor.validate();var tab=editor.current();var area=(CodeArea)tab.area;
                    area.setCaretPosition(5);
                    var originalTab=area.getInputMap().get(KeyStroke.getKeyStroke("TAB"));
                    var originalCompletion=area.getInputMap().get(KeyStroke.getKeyStroke("ctrl SPACE"));
                    assertTrue(invoke(editor,"begin"));
                    BufferedImage before=paint(area);
                    assertTrue(invoke(editor,"offer"));assertTrue(area.inlinePreviewVisible());
                    assertEquals("hello",area.getText(),"A preview must never edit the document");
                    assertFalse(tab.dirty);
                    BufferedImage after=paint(area);
                    assertTrue(different(before,after),"The actual editor must paint a visible preview");
                    assertTrue(key(area,KeyEvent.VK_ENTER,InputEvent.CTRL_DOWN_MASK|InputEvent.ALT_DOWN_MASK));
                    assertEquals("hello world",area.getText());assertTrue(tab.dirty);assertFalse(area.inlinePreviewVisible());
                    assertEquals(0,Integer.getInteger(CANCEL,0),"Accepted request must not fire cancellation");
                    area.undoLastAction();assertEquals("hello",area.getText());area.setCaretPosition(5);

                    assertTrue(invoke(editor,"begin"));assertTrue(invoke(editor,"offer"));
                    assertTrue(key(area,KeyEvent.VK_ESCAPE,0));assertFalse(area.inlinePreviewVisible());
                    assertEquals("hello",area.getText());assertFalse(invoke(editor,"offer"));
                    assertEquals(1,Integer.getInteger(CANCEL,0));

                    assertTrue(invoke(editor,"begin"));area.setCaretPosition(2);area.setCaretPosition(5);
                    assertFalse(invoke(editor,"offer"));assertEquals(2,Integer.getInteger(CANCEL,0));
                    assertTrue(invoke(editor,"begin"));area.append("!");area.undoLastAction();area.setCaretPosition(5);
                    assertFalse(invoke(editor,"offer"));assertEquals(3,Integer.getInteger(CANCEL,0));

                    area.select(0,2);assertFalse(invoke(editor,"begin"));area.setCaretPosition(5);
                    assertTrue(invoke(editor,"begin"));assertTrue(invoke(editor,"offer"));editor.open(second); // tab switch
                    assertFalse(area.inlinePreviewVisible());assertEquals(4,Integer.getInteger(CANCEL,0),"Tab switch must cancel immediately");
                    assertFalse(invoke(editor,"offer"));

                    editor.select(tab);area.setCaretPosition(5);
                    assertTrue(invoke(editor,"begin"));assertTrue(invoke(editor,"offer"));
                    editor.actions.get("extension.inlinefixture.cancel").actionPerformed(null);
                    assertFalse(area.inlinePreviewVisible());assertEquals(5,Integer.getInteger(CANCEL,0));

                    // True extension API delivery, multi-line insertion at a caret in
                    // the middle of real source. Preview retains original text; Tab
                    // accepts every byte without adding an indentation or line.
                    area.setCaretPosition(2);
                    assertTrue(invoke(editor,"begin"));assertTrue(invoke(editor,"multi"));
                    assertTrue(area.inlinePreviewVisible());assertEquals("hello",area.getText());
                    assertTrue(key(area,KeyEvent.VK_TAB,0));
                    assertEquals("he first\nsecond\nthirdllo",area.getText());
                    assertFalse(area.inlinePreviewVisible());assertEquals(5,Integer.getInteger(CANCEL,0));
                    area.undoLastAction();assertEquals("hello",area.getText());area.setCaretPosition(5);

                    assertTrue(invoke(editor,"begin"));assertTrue(invoke(editor,"offer"));
                    host.disableExtension("fixture.jar");
                    assertFalse(area.inlinePreviewVisible());assertEquals(6,Integer.getInteger(CANCEL,0));
                    assertEquals("hello",area.getText());
                    assertEquals(originalTab,area.getInputMap().get(KeyStroke.getKeyStroke("TAB")));
                    assertEquals(originalCompletion,area.getInputMap().get(KeyStroke.getKeyStroke("ctrl SPACE")));
                }finally{editor.dispose();}
                return null;
            });
            SwingUtilities.invokeAndWait(test);test.get();
        }finally{System.clearProperty(CANCEL);System.clearProperty(RESULT);}
    }
    private static boolean invoke(Editor editor,String command){
        editor.actions.get("extension.inlinefixture."+command).actionPerformed(null);
        return Boolean.parseBoolean(System.getProperty(RESULT));
    }
    private static boolean key(CodeArea area,int key,int modifiers){
        var manager=KeyboardFocusManager.getCurrentKeyboardFocusManager();
        var press=new KeyEvent(area,KeyEvent.KEY_PRESSED,System.currentTimeMillis(),modifiers,key,KeyEvent.CHAR_UNDEFINED);
        manager.redispatchEvent(area,press);
        var release=new KeyEvent(area,KeyEvent.KEY_RELEASED,System.currentTimeMillis(),modifiers,key,KeyEvent.CHAR_UNDEFINED);
        manager.redispatchEvent(area,release);
        return press.isConsumed();
    }
    private static BufferedImage paint(CodeArea area){
        var image=new BufferedImage(area.getWidth(),area.getHeight(),BufferedImage.TYPE_INT_RGB);
        var graphics=image.createGraphics();
        try{area.paint(graphics);}finally{graphics.dispose();}
        return image;
    }
    private static boolean different(BufferedImage a,BufferedImage b){
        for(int y=0;y<a.getHeight();y++)for(int x=0;x<a.getWidth();x++)if(a.getRGB(x,y)!=b.getRGB(x,y))return true;
        return false;
    }
}
