package ch.framedev.extensions.codex;

import ch.framedev.extensions.ExtensionContext;
import ch.framedev.assistant.AssistantTranscript;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.io.TempDir;
import javax.swing.*;
import java.awt.*;
import java.lang.reflect.Proxy;
import java.nio.file.Path;
import java.util.Optional;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicReference;
import static org.junit.jupiter.api.Assertions.*;

class CodexHistoryUiTest {
    @TempDir Path directory;
    @Test void realPanelReloadsAndSelectsChatsWithoutRestoringAccessGrant()throws Exception{
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless());
        var project=directory.resolve("project");
        var scope=new CodexHistory.Scope("Default",project);
        var store=new CodexHistory(directory,scope);
        var first=store.save(CodexHistory.Chat.create("First").begin("First",true));
        store.save(first.finish("First answer","completed"));
        var second=store.save(CodexHistory.Chat.create("Second").begin("Second",false));
        store.save(second.finish("Second answer","completed"));
        var profile=new AtomicReference<>("Default");
        var extension=new CodexExtension();
        var ctx=(ExtensionContext)Proxy.newProxyInstance(ExtensionContext.class.getClassLoader(),new Class[]{ExtensionContext.class},
                (proxy,method,args)->switch(method.getName()){
                    case "activeProfileName" -> Optional.of(profile.get());
                    case "projectFolder" -> project;
                    case "dataDirectory" -> directory;
                    case "runOnUiThread" -> { SwingUtilities.invokeLater((Runnable)args[0]);yield null; }
                    default -> throw new UnsupportedOperationException(method.getName());
                });
        var frame=edt(()->{
            var f=CodexExtension.class.getDeclaredField("context");f.setAccessible(true);f.set(extension,ctx);
            var build=CodexExtension.class.getDeclaredMethod("build");build.setAccessible(true);build.invoke(extension);
            var field=CodexExtension.class.getDeclaredField("panel");field.setAccessible(true);
            var window=new JFrame("History fixture");window.setContentPane((JPanel)field.get(extension));window.setSize(380,800);window.setVisible(true);return window;
        });
        try{
            var transcript=edt(()->find(frame,AssistantTranscript.class,"assistantTranscript"));
            var history=edt(()->find(frame,JButton.class,"codexHistoryButton"));
            var newChat=edt(()->find(frame,JButton.class,"codexNewChat"));
            await(()->edt(()->history.isEnabled()&&transcript.getText().contains("answer")));
            edt(()->{ newChat.doClick(0);assertEquals("",transcript.getText());return null; });
            var error=new AtomicReference<Throwable>();
            edt(()->{
                var timer=new javax.swing.Timer(30,null);
                timer.addActionListener(event->{
                    for(Window window:Window.getWindows())if(window instanceof JDialog dialog&&dialog.isShowing()&&"Chat history".equals(dialog.getTitle())){
                        timer.stop();
                        try{
                            var list=find(dialog,JList.class,"codexHistoryList");
                            assertEquals(2,list.getModel().getSize());
                            for(int n=0;n<list.getModel().getSize();n++)if(list.getModel().getElementAt(n).toString().equals("First"))list.setSelectedIndex(n);
                            find(dialog,JButton.class,"codexDialogAllow").doClick(0);
                        }catch(Throwable ex){error.set(ex);dialog.dispose();}
                    }
                });
                timer.setInitialDelay(25);timer.start();history.doClick(0);return null;
            });
            await(()->edt(()->history.isEnabled()&&transcript.getText().contains("First answer")));
            assertNull(error.get());
            edt(()->{
                assertEquals(0,find(frame,JComboBox.class,"codexAccessPicker").getSelectedIndex());
                assertTrue(find(frame,JLabel.class,"codexHistoryAccess").isVisible());
                profile.set("Other");return null;
            });
            await(()->edt(()->history.isEnabled()&&transcript.getText().isEmpty()));
            assertEquals(2,store.list().chats().size(),"New chat and switching profile do not delete stored chats");
        }finally{edt(()->{extension.close();frame.dispose();return null;});}
    }
    @Test void historyDeleteDialogDeniesByDefaultAndDeletesOnlyAfterConfirmation()throws Exception{
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless());
        var project=directory.resolve("delete-project");
        var scope=new CodexHistory.Scope("Default",project);
        var store=new CodexHistory(directory,scope);
        var first=store.save(CodexHistory.Chat.create("Keep").begin("Keep",false).finish("Keep answer","completed"));
        var second=store.save(CodexHistory.Chat.create("Delete").begin("Delete",false).finish("Delete answer","completed"));
        var extension=new CodexExtension();
        var ctx=(ExtensionContext)Proxy.newProxyInstance(ExtensionContext.class.getClassLoader(),new Class[]{ExtensionContext.class},
                (proxy,method,args)->switch(method.getName()){
                    case "activeProfileName" -> Optional.of("Default");
                    case "projectFolder" -> project;
                    case "dataDirectory" -> directory;
                    case "runOnUiThread" -> { SwingUtilities.invokeLater((Runnable)args[0]);yield null; }
                    default -> throw new UnsupportedOperationException(method.getName());
                });
        var frame=edt(()->{
            var f=CodexExtension.class.getDeclaredField("context");f.setAccessible(true);f.set(extension,ctx);
            var build=CodexExtension.class.getDeclaredMethod("build");build.setAccessible(true);build.invoke(extension);
            var field=CodexExtension.class.getDeclaredField("panel");field.setAccessible(true);
            var window=new JFrame("Delete fixture");window.setContentPane((JPanel)field.get(extension));window.setSize(420,850);window.setVisible(true);return window;
        });
        try{
            var history=edt(()->find(frame,JButton.class,"codexHistoryButton"));
            await(()->edt(history::isEnabled));
            SwingUtilities.invokeLater(()->history.doClick(0));
            await(()->edt(()->dialog("Chat history")!=null));
            SwingUtilities.invokeLater(()->{
                var list=find(dialog("Chat history"),JList.class,"codexHistoryList");
                for(int n=0;n<list.getModel().getSize();n++)if(list.getModel().getElementAt(n).toString().equals("Delete"))list.setSelectedIndex(n);
                find(dialog("Chat history"),JButton.class,"codexDeleteChat").doClick(0);
            });
            await(()->edt(()->dialog("Delete this chat?")!=null));
            edt(()->{
                var confirmation=dialog("Delete this chat?");
                assertEquals("codexDialogDeny",confirmation.getRootPane().getDefaultButton().getName());
                find(confirmation,JButton.class,"codexDialogDeny").doClick(0);return null;
            });
            assertEquals(2,store.list().chats().size());
            SwingUtilities.invokeLater(()->find(dialog("Chat history"),JButton.class,"codexDeleteChat").doClick(0));
            await(()->edt(()->dialog("Delete this chat?")!=null));
            edt(()->{find(dialog("Delete this chat?"),JButton.class,"codexDialogAllow").doClick(0);return null;});
            await(()->edt(history::isEnabled)&&store.list().chats().size()==1);
            assertEquals(java.util.List.of(first),store.list().chats());
            assertThrows(java.io.IOException.class,()->store.read(second.id()));
        }finally{edt(()->{for(Window w:Window.getWindows())if(w instanceof JDialog d&&d.isShowing())d.dispose();extension.close();frame.dispose();return null;});}
    }
    static JDialog dialog(String title){for(Window w:Window.getWindows())if(w instanceof JDialog d&&d.isShowing()&&d.getTitle().equals(title))return d;return null;}

    static <T>T edt(Callable<T> action)throws Exception{
        var task=new FutureTask<>(action);SwingUtilities.invokeLater(task);return task.get(7,TimeUnit.SECONDS);
    }
    static void await(Callable<Boolean> condition)throws Exception{
        long end=System.nanoTime()+TimeUnit.SECONDS.toNanos(10);
        while(!condition.call()){if(System.nanoTime()>end)fail("Timed out waiting for local conversation UI");Thread.sleep(40);}
    }
    static <T extends Component>T find(Container parent,Class<T> type,String name){
        for(Component child:parent.getComponents()){
            if(type.isInstance(child)&&name.equals(child.getName()))return type.cast(child);
            if(child instanceof Container container){var result=find(container,type,name);if(result!=null)return result;}
        }
        return null;
    }
}
