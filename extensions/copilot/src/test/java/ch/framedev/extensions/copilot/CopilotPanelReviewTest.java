package ch.framedev.extensions.copilot;

import ch.framedev.extensions.ExtensionContext;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import java.awt.*;
import java.lang.reflect.Proxy;
import java.nio.file.*;
import java.util.Set;
import java.util.concurrent.*;
import javax.swing.*;
import static org.junit.jupiter.api.Assertions.*;

class CopilotPanelReviewTest {
    @Test void reviewedSubsetFromActualPanelAndCloseRetainsProposal(@TempDir Path root)throws Exception{
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless());
        Path a=Files.writeString(root.resolve("A.java"),"a"),b=Files.writeString(root.resolve("B.java"),"b");
        ExtensionContext context=(ExtensionContext)Proxy.newProxyInstance(ExtensionContext.class.getClassLoader(),new Class<?>[]{ExtensionContext.class},(p,m,args)->switch(m.getName()){
            case "projectFolder" -> root;
            case "dirtyDocumentPaths" -> Set.of();
            case "runOnUiThread" -> {SwingUtilities.invokeLater((Runnable)args[0]);yield null;}
            default -> throw new UnsupportedOperationException(m.getName());
        });
        CopilotProvider fixture=new CopilotProvider(){
            public void prepare(){}
            public Auth status(){return new Auth(true,"fixture","");}
            public Auth login(java.util.function.Consumer<String> output){return status();}
            public Auth logout(){return new Auth(false,"","");}
            public String request(String prompt,java.util.function.Consumer<String> output){
                return "{\"summary\":\"fixture\",\"changes\":[{\"path\":\"A.java\",\"content\":\"changed-a\"},{\"path\":\"B.java\",\"content\":\"changed-b\"},{\"path\":\"C.java\",\"content\":\"new-c\"}]}";
            }
            public void cancel(){}
            public void close(){}
        };
        CopilotPanel panel=edt(()->new CopilotPanel(context,fixture));
        try{
            edt(()->{panel.checkStatus();return null;});
            await(()->button(panel,"Send").isEnabled());
            // Establish the user-authorized selection without filesystem chooser
            // automation; all subsequent Send/Review/Close/Apply controls are real.
            edt(()->{
                var selected=CopilotPanel.class.getDeclaredField("selected");selected.setAccessible(true);
                selected.set(panel,java.util.List.of(Path.of("A.java"),Path.of("B.java")));
                var selectedRoot=CopilotPanel.class.getDeclaredField("selectedRoot");selectedRoot.setAccessible(true);selectedRoot.set(panel,root);
                find(panel,JComboBox.class,c->true).setSelectedIndex(1);
                find(panel,JTextArea.class,JTextArea::isEditable).setText("Change both and create C");
                button(panel,"Send").doClick();return null;
            });
            await(()->button(panel,"Review changes (3)")!=null&&button(panel,"Review changes (3)").isEnabled());
            assertEquals("a",Files.readString(a));assertFalse(Files.exists(root.resolve("C.java")));
            driveReview(panel,"Close");
            assertTrue(edt(()->button(panel,"Review changes (3)").isEnabled()));
            assertEquals("b",Files.readString(b));
            driveReview(panel,"Apply selected (2)");
            assertEquals("changed-a",Files.readString(a));assertEquals("b",Files.readString(b));assertEquals("new-c",Files.readString(root.resolve("C.java")));
            assertFalse(edt(()->button(panel,"Review changes").isEnabled()));
        }finally{edt(()->{panel.close();return null;});}
    }
    private static <T>T edt(Callable<T> task)throws Exception{var future=new FutureTask<>(task);SwingUtilities.invokeAndWait(future);return future.get(10,TimeUnit.SECONDS);}
    private static void await(Callable<Boolean> condition)throws Exception{long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(10);while(!edt(condition)){if(System.nanoTime()>deadline)fail("Panel did not become ready");Thread.sleep(25);}}
    private static <T extends Component>T find(Container p,Class<T> type,java.util.function.Predicate<T> filter){
        for(Component c:p.getComponents()){
            if(type.isInstance(c)&&filter.test(type.cast(c)))return type.cast(c);
            if(c instanceof Container child){var result=find(child,type,filter);if(result!=null)return result;}
        }return null;
    }
    private static JButton button(Container p,String label){return find(p,JButton.class,b->label.equals(b.getText()));}
    private static JDialog shown(){for(Window w:Window.getWindows())if(w instanceof JDialog d&&d.isShowing()&&d.getTitle().equals("Review GitHub Copilot changes"))return d;return null;}
    private static void driveReview(CopilotPanel panel,String label)throws Exception{
        edt(()->{
            var failure=new java.util.concurrent.atomic.AtomicReference<Throwable>();var timer=new Timer(25,null);
            timer.addActionListener(event->{
                JDialog d=shown();if(d==null)return;timer.stop();
                try{
                    var table=find(d,JTable.class,t->"assistantReviewFiles".equals(t.getName()));
                    assertNotNull(table);table.editCellAt(1,0);((JCheckBox)table.getEditorComponent()).doClick();
                    if(table.isEditing())table.getCellEditor().stopCellEditing();
                    button(d,label).doClick();
                }catch(Throwable ex){failure.set(ex);d.dispose();}
            });
            var watchdog=new Timer(5000,event->{failure.set(new AssertionError("Copilot review did not complete"));JDialog d=shown();if(d!=null)d.dispose();});watchdog.setRepeats(false);
            timer.start();watchdog.start();button(panel,"Review changes (3)").doClick();timer.stop();watchdog.stop();
            if(failure.get()!=null)throw new AssertionError(failure.get());return null;
        });
    }
}