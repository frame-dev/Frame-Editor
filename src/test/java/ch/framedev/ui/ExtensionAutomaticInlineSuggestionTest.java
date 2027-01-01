package ch.framedev.ui;

import ch.framedev.config.Yaml;
import ch.framedev.extensions.ExtensionContext;
import ch.framedev.syntax.CodeArea;
import java.awt.*;
import java.awt.event.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.concurrent.*;
import java.util.jar.*;
import javax.swing.*;
import javax.tools.ToolProvider;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class ExtensionAutomaticInlineSuggestionTest {
    @TempDir static Path home;
    private static final String COUNT="frame.test.inline.auto.count", ENABLED="frame.test.inline.auto.enabled", RESULT="frame.test.inline.auto.result";
    private static final String RETRY="frame.test.inline.auto.retry", RETRIES="frame.test.inline.auto.retries", REASON="frame.test.inline.auto.reason";
    @BeforeAll static void config()throws Exception{
        String old=System.getProperty("user.home");
        try{
            System.setProperty("user.home",home.toString());Yaml.install();
            Path settings=Yaml.HOME.resolve("settings.yml");
            Files.writeString(settings,Files.readString(settings).replace("autoUpdateLanguageServers: true","autoUpdateLanguageServers: false")
                    .replace("languageServers: true","languageServers: false"));
        }finally{System.setProperty("user.home",old);}
    }
    @Test void realTypingDebouncesAndTabAcceptsOnlyAVisibleCurrentSuggestion(@TempDir Path root)throws Exception{
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless());
        Assumptions.assumeTrue(ToolProvider.getSystemJavaCompiler()!=null);
        assertTrue(ExtensionContext.class.getMethod("onInlineSuggestionTrigger",Runnable.class).isDefault());
        assertTrue(ExtensionContext.class.getMethod("onInlineSuggestionTriggerRetry",java.util.function.BooleanSupplier.class).isDefault());
        assertTrue(ExtensionContext.class.getMethod("beginInlineSuggestion",java.util.function.Consumer.class).isDefault());
        Path directory=Files.createDirectories(Yaml.HOME.resolve("extensions"));
        Path source=Files.writeString(root.resolve("AutoInlinePlugin.java"),"""
                package sample;
                import ch.framedev.extensions.*;
                public final class AutoInlinePlugin implements FrameExtension {
                    public String id(){return "inlineauto";}
                    public String name(){return "Inline automatic fixture";}
                    public void activate(ExtensionContext context){
                        Runnable offer=()->{
                            var req=context.beginInlineSuggestion(()->{}).orElse(null);
                            boolean shown=req!=null&&context.showInlineSuggestion(req," suggestion");
                            System.setProperty("frame.test.inline.auto.result",Boolean.toString(shown));
                        };
                        context.onInlineSuggestionTriggerRetry(()->{
                            if(Boolean.getBoolean("frame.test.inline.auto.retry")){
                                System.setProperty("frame.test.inline.auto.retries",Integer.toString(Integer.getInteger("frame.test.inline.auto.retries",0)+1));
                                return false;
                            }
                            System.setProperty("frame.test.inline.auto.count",Integer.toString(Integer.getInteger("frame.test.inline.auto.count",0)+1));
                            if(Boolean.getBoolean("frame.test.inline.auto.enabled")){
                                var req=context.beginInlineSuggestion(reason->System.setProperty("frame.test.inline.auto.reason",reason.name())).orElse(null);
                                if(req!=null){
                                    var timer=new javax.swing.Timer(350,event->{
                                        boolean shown=context.showInlineSuggestion(req,System.getProperty("frame.test.inline.auto.insertion"," suggestion"));
                                        System.setProperty("frame.test.inline.auto.result",Boolean.toString(shown));
                                    });
                                    timer.setRepeats(false);timer.start();
                                }
                            }
                            return true;
                        });
                        context.registerCommand("offer","Offer manually",offer);
                        context.registerCommand("consent","Manual consent fixture",()->{
                            var req=context.beginInlineSuggestion(()->System.setProperty("frame.test.inline.auto.result","cancelled")).orElse(null);
                            var owner=java.awt.KeyboardFocusManager.getCurrentKeyboardFocusManager().getActiveWindow();
                            var dialog=new javax.swing.JDialog(owner,"Manual inline consent fixture",java.awt.Dialog.ModalityType.APPLICATION_MODAL);
                            var share=new javax.swing.JButton("Share fixture");
                            share.addActionListener(event->dialog.dispose());dialog.add(share);
                            dialog.pack();dialog.setLocationRelativeTo(owner);dialog.setVisible(true);
                            System.setProperty("frame.test.inline.auto.result",Boolean.toString(req!=null&&context.showInlineSuggestion(req," suggestion")));
                        });
                    }
                }
                """);
        Path classes=Files.createDirectory(root.resolve("auto-classes"));
        assertEquals(0,ToolProvider.getSystemJavaCompiler().run(null,null,null,"--release","25","-cp",
                System.getProperty("java.class.path"),"-d",classes.toString(),source.toString()));
        Path jar=directory.resolve("auto-inline-fixture.jar");
        try(var archive=new JarOutputStream(Files.newOutputStream(jar))){
            archive.putNextEntry(new JarEntry("sample/AutoInlinePlugin.class"));Files.copy(classes.resolve("sample/AutoInlinePlugin.class"),archive);archive.closeEntry();
            archive.putNextEntry(new JarEntry("META-INF/services/ch.framedev.extensions.FrameExtension"));
            archive.write("sample.AutoInlinePlugin".getBytes(StandardCharsets.UTF_8));archive.closeEntry();
        }
        Path file=Files.writeString(root.resolve("sample.txt"),"hello");
        Path javaFile=Files.writeString(root.resolve("Main.java"),"pub");
        for(String key:java.util.List.of(COUNT,ENABLED,RESULT,RETRY,RETRIES,REASON,"frame.test.inline.auto.insertion"))System.clearProperty(key);
        Editor editor=edt(()->{
            var value=new Editor(new String[0]);value.setSize(1000,700);
            value.config.settings.data().put("autoComplete",false);
            value.setVisible(true);value.toFront();
            host(value).enableExtension("auto-inline-fixture.jar");
            value.open(file);value.validate();value.current().area.requestFocusInWindow();return value;
        });
        try{
            var area=edt(()->(CodeArea)editor.current().area);
            await(()->edt(area::isFocusOwner),"editor keyboard focus");
            // An undisplayed manual request must survive a real owned sharing modal,
            // while the source/revision remains anchored to this editor.
            SwingUtilities.invokeLater(()->editor.actions.get("extension.inlineauto.consent").actionPerformed(null));
            await(()->edt(()->consentDialog()!=null&&!area.isFocusOwner()),"owned manual consent steals editor focus");
            edt(()->{var dialog=consentDialog();((JButton)dialog.getContentPane().getComponent(0)).doClick(0);return null;});
            await(()->edt(area::inlinePreviewVisible),"manual suggestion after consent modal");
            assertEquals("true",System.getProperty(RESULT));assertEquals("hello",edt(area::getText));
            await(()->edt(area::isFocusOwner),"editor focus restored after consent");
            edt(()->{assertTrue(press(area,KeyEvent.VK_ESCAPE,KeyEvent.CHAR_UNDEFINED));return null;});
            // A programmatic edit must not trigger automatic source sharing.
            edt(()->{area.append("!");area.setCaretPosition(area.getDocument().getLength());return null;});
            Thread.sleep(1050);assertEquals(0,count());
            // The host notifies the provider, but disabled providers never call begin.
            edt(()->{type(area,'a');return null;});
            await(()->count()==1,"one debounced disabled-provider notification");
            assertFalse(edt(area::inlinePreviewVisible));
            System.setProperty(ENABLED,"true");
            edt(()->{type(area,'b');type(area,'c');type(area,'d');return null;});
            await(()->count()==2&&edt(area::inlinePreviewVisible),"one debounced automatic suggestion");
            String typed=edt(area::getText);assertEquals("hello!abcd",typed);
            edt(()->{assertTrue(press(area,KeyEvent.VK_TAB,'\t'));return null;});
            assertEquals(typed+" suggestion",edt(area::getText),"Tab must insert only the visible ghost, including no extra typed Tab");
            assertFalse(edt(area::inlinePreviewVisible));
            Thread.sleep(1050);assertEquals(2,count(),"accepting a proposal is not ordinary typing");
            // Escape rejects a visible proposal without editing.
            edt(()->{type(area,'e');return null;});
            await(()->count()==3&&edt(area::inlinePreviewVisible),"next automatic suggestion");
            String beforeEscape=edt(area::getText);
            edt(()->{assertTrue(press(area,KeyEvent.VK_ESCAPE,KeyEvent.CHAR_UNDEFINED));return null;});
            assertEquals(beforeEscape,edt(area::getText));assertFalse(edt(area::inlinePreviewVisible));
            // Moving the caret before the debounce deadline invalidates the request.
            edt(()->{type(area,'f');area.setCaretPosition(0);return null;});
            Thread.sleep(1050);assertEquals(3,count());
            // Ordinary indentation is still handled by the existing Tab binding.
            int length=edt(()->area.getDocument().getLength());
            edt(()->{area.setTabsEmulated(true);area.setTabSize(2);press(area,KeyEvent.VK_TAB,'\t');return null;});
            assertTrue(edt(()->area.getDocument().getLength())>length,"ordinary Tab must indent when no ghost exists");
            Thread.sleep(1050);assertEquals(3,count(),"Tab indentation is not an automatic source event");

            // The real completion popup owns Tab even when a prior ghost existed.
            System.clearProperty(ENABLED);
            edt(()->{editor.open(javaFile);editor.validate();editor.current().area.requestFocusInWindow();return null;});
            var javaTab=edt(editor::current);var javaArea=(CodeArea)javaTab.area;
            await(()->edt(javaArea::isFocusOwner),"Java editor keyboard focus");
            edt(()->{
                javaArea.setCaretPosition(javaArea.getDocument().getLength());
                editor.actions.get("extension.inlineauto.offer").actionPerformed(null);
                assertTrue(javaArea.inlinePreviewVisible());
                javaTab.completion.showSuggestions();
                return null;
            });
            await(()->edt(javaTab.completion::isPopupVisible),"real completion popup");
            assertFalse(edt(javaArea::inlinePreviewVisible));
            edt(()->{press(javaArea,KeyEvent.VK_TAB,'\t');return null;});
            String completed=edt(javaArea::getText);
            assertFalse(completed.contains(" suggestion"),"LSP/local completion Tab must never accept the ghost");
            assertNotEquals("pub",completed,"the actual completion selection should be accepted");

            // A slow automatic request may run behind explicit completion; a
            // modifier or redundant caret event cannot cancel it. Explicit popup
            // selection keeps priority and the result is revealed only when it closes.
            System.setProperty(ENABLED,"true");System.clearProperty(RESULT);System.clearProperty(REASON);
            edt(()->{
                javaTab.completion.hideChildWindows();javaArea.setText("pu");javaArea.setCaretPosition(2);
                javaTab.completion.showSuggestions();assertTrue(javaTab.completion.isPopupVisible());
                type(javaArea,'b');return null;
            });
            await(()->count()==4&&edt(javaTab.completion::isPopupVisible),"automatic request starts behind explicit popup");
            edt(()->{press(javaArea,KeyEvent.VK_SHIFT,KeyEvent.CHAR_UNDEFINED);javaArea.setCaretPosition(javaArea.getCaretPosition());return null;});
            await(()->Boolean.parseBoolean(System.getProperty(RESULT)),"delayed result retained behind explicit popup");
            assertNull(System.getProperty(REASON));assertTrue(edt(javaTab.completion::isPopupVisible));assertFalse(edt(javaArea::inlinePreviewVisible));
            edt(()->{javaTab.completion.hideChildWindows();return null;});
            await(()->edt(javaArea::inlinePreviewVisible),"same-caret ready ghost after explicit popup closes");
            edt(()->{press(javaArea,KeyEvent.VK_ESCAPE,KeyEvent.CHAR_UNDEFINED);return null;});
            assertEquals("ESCAPE",System.getProperty(REASON));

            // An untouched passive popup yields as soon as the slow automatic
            // ghost is ready instead of starving it, without losing focus.
            System.clearProperty(RESULT);System.clearProperty(REASON);
            edt(()->{
                javaArea.setText("pu");javaArea.setCaretPosition(2);javaTab.completion.setAutoActivationEnabled(true);
                javaTab.completion.doCompletion();assertTrue(javaTab.completion.isPopupVisible());
                type(javaArea,'b');return null;
            });
            await(()->count()==5&&edt(javaArea::inlinePreviewVisible),"passive completion yields to ready ghost");
            assertFalse(edt(javaTab.completion::isPopupVisible));assertTrue(edt(javaArea::isFocusOwner));assertNull(System.getProperty(REASON));
            edt(()->{
                javaTab.completion.setAutoActivationEnabled(false);
                press(javaArea,KeyEvent.VK_ESCAPE,KeyEvent.CHAR_UNDEFINED);return null;
            });

            // Provider cleanup/rate limit may return false; retry the original
            // unchanged caret, not a new document snapshot or another keystroke.
            System.setProperty(RETRY,"true");System.clearProperty(REASON);
            edt(()->{javaArea.setText("pu");javaArea.setCaretPosition(2);type(javaArea,'b');return null;});
            await(()->Integer.getInteger(RETRIES,0)>=2,"bounded source-free retry");
            assertEquals(5,count());assertEquals("pub",edt(javaArea::getText));
            System.clearProperty(RETRY);
            await(()->count()==6&&edt(javaArea::inlinePreviewVisible),"retry obtains suggestion without retyping");
            edt(()->{press(javaArea,KeyEvent.VK_ESCAPE,KeyEvent.CHAR_UNDEFINED);return null;});

            // An actual edit invalidates an in-flight worker with a safe category.
            System.clearProperty(REASON);System.clearProperty(RESULT);
            edt(()->{type(javaArea,'x');return null;});
            await(()->count()==7,"new delayed suggestion started");
            edt(()->{javaArea.append("!");return null;});
            await(()->"DOCUMENT_EDITED".equals(System.getProperty(REASON)),"document edit cancellation reason");
            Thread.sleep(500);assertFalse(edt(javaArea::inlinePreviewVisible));assertEquals("false",System.getProperty(RESULT));

            edt(()->{
                javaArea.setText("pu");javaArea.setCaretPosition(2);javaTab.completion.showSuggestions();
                type(javaArea,'b');press(javaArea,KeyEvent.VK_ESCAPE,KeyEvent.CHAR_UNDEFINED);return null;
            });
            Thread.sleep(1050);assertEquals(7,count(),"Escape cancels queued typing even when popup owned Escape");

            // Ordinary bursts supersede the pending worker without issuing a request
            // for every keystroke. The delayed old result must not alter or be accepted
            // at the newer caret; only the fresh final result is visible.
            System.clearProperty(REASON);System.clearProperty(RESULT);
            edt(()->{javaArea.setText("pub");javaArea.setCaretPosition(3);type(javaArea,'x');return null;});
            await(()->count()==8,"first automatic worker starts after short idle");
            edt(()->{type(javaArea,'y');type(javaArea,'z');assertFalse(javaArea.inlinePreviewVisible());return null;});
            await(()->"DOCUMENT_EDITED".equals(System.getProperty(REASON)),"superseded typing request cancelled");
            await(()->count()==9&&edt(javaArea::inlinePreviewVisible),"fresh burst result");
            assertEquals("pubxyz",edt(javaArea::getText));
            edt(()->{assertTrue(press(javaArea,KeyEvent.VK_TAB,'\t'));return null;});
            assertEquals("pubxyz suggestion",edt(javaArea::getText));
            Thread.sleep(500);assertEquals(9,count(),"burst and accept must not flood provider");

            // Dense following code plus a long multi-line model-shaped insertion.
            String dense="class Demo {\n    void run() {\n        \n        keep();\n    }\n}\n";
            String proposal="compute("+ "argument,".repeat(10)+"last);\n        another();";
            System.setProperty("frame.test.inline.auto.insertion",proposal);
            edt(()->{
                javaArea.setText(dense);javaArea.setCaretPosition(javaArea.getLineStartOffset(2)+8);
                type(javaArea,'x');return null;
            });
            await(()->count()==10&&edt(javaArea::inlinePreviewVisible),"dense multiline ghost");
            int insertionAt=edt(javaArea::getCaretPosition);String prior=edt(javaArea::getText);
            edt(()->{assertTrue(press(javaArea,KeyEvent.VK_TAB,'\t'));return null;});
            assertEquals(prior.substring(0,insertionAt)+proposal+prior.substring(insertionAt),edt(javaArea::getText));
            // Full source rows require dedicated chrome; it must keep focus
            // and accepting it must insert precisely the original whole proposal.
            edt(()->{
                javaArea.setText(("keepLongExistingSource();".repeat(20)+"\n").repeat(16));
                javaArea.setCaretPosition(javaArea.getLineStartOffset(5)+5);type(javaArea,'x');return null;
            });
            await(()->count()==11&&edt(javaArea::inlinePreviewVisible),"dense full-width header fallback");
            assertTrue(edt(javaArea::isFocusOwner));assertNotNull(edt(javaTab.pane::getColumnHeader));
            edt(()->{
                JPanel header=(JPanel)javaTab.pane.getColumnHeader().getView();
                JScrollPane detail=(JScrollPane)((BorderLayout)header.getLayout()).getLayoutComponent(BorderLayout.CENTER);
                var preview=(org.fife.ui.rsyntaxtextarea.RSyntaxTextArea)detail.getViewport().getView();
                assertEquals(proposal,preview.getText(),"all lines shown in expanded preview before accepting");
                assertFalse(preview.isFocusable());assertFalse(preview.isEditable());
                return null;
            });
            int fullOffset=edt(javaArea::getCaretPosition);String fullBefore=edt(javaArea::getText);
            edt(()->{assertTrue(press(javaArea,KeyEvent.VK_TAB,'\t'));return null;});
            assertEquals(fullBefore.substring(0,fullOffset)+proposal+fullBefore.substring(fullOffset),edt(javaArea::getText));
            assertNull(edt(javaTab.pane::getColumnHeader));
            System.clearProperty("frame.test.inline.auto.insertion");

            // Extension-disable removes pending typing callbacks.
            edt(()->{javaTab.completion.hideChildWindows();javaArea.setCaretPosition(javaArea.getDocument().getLength());type(javaArea,'x');
                host(editor).disableExtension("auto-inline-fixture.jar");return null;});
            Thread.sleep(1050);assertEquals(11,count());
        }finally{
            edt(()->{editor.dispose();return null;});
            for(String key:java.util.List.of(COUNT,ENABLED,RESULT,RETRY,RETRIES,REASON,"frame.test.inline.auto.insertion"))System.clearProperty(key);
        }
    }
    private static JDialog consentDialog(){
        for(Window window:Window.getWindows())if(window instanceof JDialog dialog&&dialog.isShowing()
                &&dialog.getTitle().equals("Manual inline consent fixture"))return dialog;
        return null;
    }
    private static int count(){return Integer.getInteger(COUNT,0);}
    private static ExtensionHost host(Editor editor)throws Exception{
        var field=Editor.class.getDeclaredField("extensions");field.setAccessible(true);return (ExtensionHost)field.get(editor);
    }
    private static void type(CodeArea area,char ch){
        KeyboardFocusManager.getCurrentKeyboardFocusManager().redispatchEvent(area,
                new KeyEvent(area,KeyEvent.KEY_TYPED,System.currentTimeMillis(),0,KeyEvent.VK_UNDEFINED,ch));
    }
    private static boolean press(CodeArea area,int id,char typed){
        var manager=KeyboardFocusManager.getCurrentKeyboardFocusManager();
        var event=new KeyEvent(area,KeyEvent.KEY_PRESSED,System.currentTimeMillis(),0,id,KeyEvent.CHAR_UNDEFINED);
        manager.redispatchEvent(area,event);
        if(typed!=KeyEvent.CHAR_UNDEFINED)type(area,typed);
        manager.redispatchEvent(area,new KeyEvent(area,KeyEvent.KEY_RELEASED,System.currentTimeMillis(),0,id,KeyEvent.CHAR_UNDEFINED));
        return event.isConsumed();
    }
    private static <T>T edt(Callable<T> task)throws Exception{
        var future=new FutureTask<>(task);SwingUtilities.invokeAndWait(future);return future.get();
    }
    private static void await(Callable<Boolean> condition,String detail)throws Exception{
        long limit=System.nanoTime()+TimeUnit.SECONDS.toNanos(12);
        while(!condition.call()){
            if(System.nanoTime()>limit)fail("Timed out: "+detail);
            Thread.sleep(25);
        }
    }
}
