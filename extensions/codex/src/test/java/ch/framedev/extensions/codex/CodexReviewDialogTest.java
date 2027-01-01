package ch.framedev.extensions.codex;

import ch.framedev.assistant.ProjectEditSession;
import ch.framedev.assistant.ProjectReviewDialog;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import java.awt.*;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.List;
import java.util.concurrent.*;
import javax.swing.*;
import static org.junit.jupiter.api.Assertions.*;
import static ch.framedev.extensions.codex.CodexCancellationTest.*;

class CodexReviewDialogTest {
    @Test void exactSeparatedHunksWithCrLfAndFinalLineChanges(){
        String before="head\r\nold A\r\nconstant\r\nold B\r\nlast";
        String after="head\r\nnew A\r\nconstant\r\nnew B\r\nlast\n";
        var result=CodexReviewDiff.compare(before,after);
        assertFalse(result.coarse());assertEquals(2,result.hunks().size());
        var first=result.hunks().getFirst();
        assertEquals("old A\r\n",before.substring(first.before().startOffset(),first.before().endOffset()));
        assertEquals("new A\r\n",after.substring(first.after().startOffset(),first.after().endOffset()));
        assertEquals(1,first.before().startLine());
        var addition=CodexReviewDiff.compare("head\n","head\nnew\n").hunks().getFirst();
        assertEquals(addition.before().startOffset(),addition.before().endOffset());
        assertEquals(5,addition.before().startOffset());assertEquals(1,addition.after().startLine());
        assertTrue(CodexReviewDiff.compare("same\r\n","same\r\n").hunks().isEmpty());
    }
    @Test void largeUniqueAnchorsSeparateHunksAndRepeatedContentFallsBackHonestly(){
        var old=new ArrayList<String>();
        for(int i=0;i<5000;i++)old.add("line "+i+"\n");
        var newer=new ArrayList<>(old);newer.set(20,"change first\n");newer.set(4900,"change last\n");
        var exact=CodexReviewDiff.compare(String.join("",old),String.join("",newer));
        assertFalse(exact.coarse());assertEquals(2,exact.hunks().size());
        assertEquals(20,exact.hunks().getFirst().before().startLine());assertEquals(4900,exact.hunks().getLast().before().startLine());
        var coarse=CodexReviewDiff.compare("old\n".repeat(1800),"new\n".repeat(1800));
        assertTrue(coarse.coarse());assertEquals(1,coarse.hunks().size());assertTrue(coarse.hunks().getFirst().coarse());
        assertEquals(7200,coarse.hunks().getFirst().before().endOffset());
    }
    @Test void actualDialogNavigatesHunksExcludesDirtyAndAppliesOnlyReviewedWholeFile(@TempDir Path root)throws Exception{
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless());
        Path project=Files.createDirectory(root.resolve("project")).toRealPath();
        String original="head\nold A\nkeep\nold B\nlast\n";
        String proposed="head\nnew A\nkeep\nnew B\nlast\n";
        Path clean=Files.writeString(project.resolve("clean.txt"),original),dirty=Files.writeString(project.resolve("dirty.txt"),"unsaved fixture disk");
        try(var session=ProjectEditSession.create(project,List.of(clean,dirty))){
            Files.writeString(session.stagingRoot().resolve("clean.txt"),proposed);
            Files.writeString(session.stagingRoot().resolve("dirty.txt"),"dirty proposal");
            var review=session.review();
            var decision=new FutureTask<>(()->CodexReviewDialog.show(null,"Review fixture",review,project,Set.of(dirty)));
            SwingUtilities.invokeLater(decision);
            try{
                await(()->dialog()!=null);
                edt(()->{
                    var dialog=dialog();var files=(JTable)find(dialog,"assistantReviewFiles");
                    int cleanIndex=-1,dirtyIndex=-1;
                    for(int i=0;i<files.getRowCount();i++){
                        if(files.getValueAt(i,2).equals("clean.txt"))cleanIndex=i;
                        if(files.getValueAt(i,2).equals("dirty.txt"))dirtyIndex=i;
                    }
                    assertTrue(cleanIndex>=0&&dirtyIndex>=0);assertFalse(files.getModel().isCellEditable(dirtyIndex,0));assertEquals(false,files.getValueAt(dirtyIndex,0));
                    files.setValueAt(true,dirtyIndex,0);assertEquals(false,files.getValueAt(dirtyIndex,0));
                    files.setRowSelectionInterval(cleanIndex,cleanIndex);
                    assertEquals("assistantReviewClose",dialog.getRootPane().getDefaultButton().getName());
                    return null;
                });
                await(()->((JComboBox<?>)find(dialog(),"codexReviewHunks")).getItemCount()==2);
                edt(()->{
                    var dialog=dialog();var status=(JLabel)find(dialog,"codexReviewHunkStatus");assertTrue(status.getText().startsWith("1 / 2"));
                    ((JButton)find(dialog,"codexReviewNextHunk")).doClick(0);assertTrue(status.getText().startsWith("2 / 2"));
                    var before=(JTextArea)find(dialog,"assistantReviewBefore");var after=(JTextArea)find(dialog,"assistantReviewAfter");
                    var oldRange=before.getHighlighter().getHighlights()[0];assertEquals("old B\n",before.getText().substring(oldRange.getStartOffset(),oldRange.getEndOffset()));
                    var newRange=after.getHighlighter().getHighlights()[0];assertEquals("new B\n",after.getText().substring(newRange.getStartOffset(),newRange.getEndOffset()));
                    ((JButton)find(dialog,"assistantReviewApply")).doClick(0);return null;
                });
                var chosen=decision.get(5,TimeUnit.SECONDS);assertEquals(ProjectReviewDialog.Action.APPLY,chosen.action());assertEquals(List.of(Path.of("clean.txt")),chosen.selected());
                assertEquals(original,Files.readString(clean),"Review cannot write project files");
                session.applySelected(review,chosen.selected(),Set.of(dirty));
                assertEquals(proposed,Files.readString(clean));assertEquals("unsaved fixture disk",Files.readString(dirty));
            }finally{edt(()->{if(dialog()!=null)dialog().dispose();return null;});}
        }
    }
    @Test void applyRejectsChangesSinceReview(@TempDir Path project)throws Exception{
        Path file=Files.writeString(project.resolve("fixture.txt"),"old");
        try(var session=ProjectEditSession.create(project,List.of(file))){
            Files.writeString(session.stagingRoot().resolve("fixture.txt"),"proposal");var review=session.review();
            Files.writeString(file,"newer disk edit");
            assertThrows(IOException.class,()->session.applySelected(review,List.of(Path.of("fixture.txt")),Set.of()));
            assertEquals("newer disk edit",Files.readString(file));
        }
    }
    static JDialog dialog(){for(Window w:Window.getWindows())if(w instanceof JDialog d&&d.isShowing()&&d.getTitle().equals("Review fixture"))return d;return null;}
    static Component find(Container parent,String name){for(Component child:parent.getComponents()){if(name.equals(child.getName()))return child;if(child instanceof Container c){var result=find(c,name);if(result!=null)return result;}}return null;}
}
