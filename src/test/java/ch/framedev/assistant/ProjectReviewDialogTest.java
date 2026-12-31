package ch.framedev.assistant;

import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import java.awt.*;
import java.nio.file.*;
import java.util.List;
import java.util.concurrent.*;
import javax.swing.*;
import static org.junit.jupiter.api.Assertions.*;

class ProjectReviewDialogTest {
    private static <T extends Component>T named(Container parent,Class<T> type,String name){
        for(Component c:parent.getComponents()){
            if(type.isInstance(c)&&name.equals(c.getName()))return type.cast(c);
            if(c instanceof Container child){var result=named(child,type,name);if(result!=null)return result;}
        }return null;
    }
    private static JButton button(Container parent,String text){
        for(Component c:parent.getComponents()){
            if(c instanceof JButton b&&text.equals(b.getText()))return b;
            if(c instanceof Container child){var result=button(child,text);if(result!=null)return result;}
        }return null;
    }
    private static JDialog shown(){
        for(Window w:Window.getWindows())if(w instanceof JDialog d&&d.isShowing()&&d.getTitle().equals("Review fixture"))return d;
        return null;
    }
    @Test void realReviewButtonsSelectionCloseDiscardAndApply(@TempDir Path root)throws Exception {
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless());
        Path a=Files.writeString(root.resolve("A.java"),"a"),b=Files.writeString(root.resolve("B.java"),"b");
        try(var session=ProjectEditSession.create(root,List.of(a,b))){
            session.stageText(Path.of("A.java"),"changed-a");session.stageText(Path.of("B.java"),"changed-b");session.stageText(Path.of("C.java"),"new-c");
            var review=session.review();
            var styledClosed=drive(review,"Close",true);assertEquals(ProjectReviewDialog.Action.CLOSE,styledClosed.action());
            var styledDiscard=drive(review,"Discard proposal",true);assertEquals(ProjectReviewDialog.Action.DISCARD,styledDiscard.action());
            var styledApply=drive(review,"Apply selected (2)",true);assertEquals(ProjectReviewDialog.Action.APPLY,styledApply.action());assertEquals(List.of(Path.of("A.java"),Path.of("C.java")),styledApply.selected());
            var closed=drive(review,"Close");assertEquals(ProjectReviewDialog.Action.CLOSE,closed.action());assertEquals("a",Files.readString(a));
            var discarded=drive(review,"Discard proposal");assertEquals(ProjectReviewDialog.Action.DISCARD,discarded.action());assertEquals("b",Files.readString(b));
            // Decision itself never closes or mutates the transaction; explicit caller applies.
            var result=drive(review,"Apply selected (2)");
            assertEquals(ProjectReviewDialog.Action.APPLY,result.action());assertEquals(List.of(Path.of("A.java"),Path.of("C.java")),result.selected());
            assertEquals("a",Files.readString(a));assertFalse(Files.exists(root.resolve("C.java")));
            session.applySelected(review,result.selected(),List.of());
            assertEquals("changed-a",Files.readString(a));assertEquals("b",Files.readString(b));assertEquals("new-c",Files.readString(root.resolve("C.java")));
        }
    }
    private static ProjectReviewDialog.Decision drive(ProjectEditSession.Review review,String target)throws Exception{return drive(review,target,false);}
    private static ProjectReviewDialog.Decision drive(ProjectEditSession.Review review,String target,boolean codexPresentation)throws Exception{
        var result=new FutureTask<ProjectReviewDialog.Decision>(()->{
            var failure=new java.util.concurrent.atomic.AtomicReference<Throwable>();var timer=new Timer(25,null);
            timer.addActionListener(event->{
                var dialog=shown();if(dialog==null)return;timer.stop();
                try{
                    if(codexPresentation){assertEquals("codexReviewDialog",dialog.getName());assertNotNull(named(dialog,JLabel.class,"codexReviewHeading"));assertNotNull(named(dialog,JLabel.class,"codexReviewSelection"));assertNull(dialog.getRootPane().getDefaultButton());}
                    else assertNull(named(dialog,JLabel.class,"codexReviewHeading"));
                    var table=named(dialog,JTable.class,"assistantReviewFiles");assertNotNull(table);assertEquals(3,table.getRowCount());
                    var before=named(dialog,JTextArea.class,"assistantReviewBefore");var after=named(dialog,JTextArea.class,"assistantReviewAfter");
                    assertEquals("a",before.getText());assertEquals("changed-a",after.getText());assertFalse(before.isEditable());assertFalse(after.isEditable());
                    var apply=named(dialog,JButton.class,"assistantReviewApply");assertEquals("Apply selected (3)",apply.getText());
                    button(dialog,"Clear selection").doClick();assertFalse(apply.isEnabled());
                    button(dialog,"Select all").doClick();assertTrue(apply.isEnabled());
                    // Use the real checkbox cell editor, not a mocked decision.
                    table.editCellAt(1,0);var checkbox=(JCheckBox)table.getEditorComponent();checkbox.doClick();
                    if(table.isEditing())table.getCellEditor().stopCellEditing();
                    assertEquals("Apply selected (2)",apply.getText());
                    table.getSelectionModel().setSelectionInterval(2,2);assertEquals("new-c",after.getText());assertEquals("",before.getText());
                    button(dialog,target).doClick();
                }catch(Throwable ex){failure.set(ex);dialog.dispose();}
            });
            var watchdog=new Timer(5000,event->{failure.set(new AssertionError("Review dialog did not complete"));var dialog=shown();if(dialog!=null)dialog.dispose();});watchdog.setRepeats(false);
            timer.start();watchdog.start();var decision=ProjectReviewDialog.show(null,"Review fixture",review,codexPresentation);timer.stop();watchdog.stop();
            if(failure.get()!=null)throw new AssertionError(failure.get());return decision;
        });
        SwingUtilities.invokeLater(result);return result.get(10,TimeUnit.SECONDS);
    }
}