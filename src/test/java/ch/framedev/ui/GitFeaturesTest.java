package ch.framedev.ui;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.*;
import static org.junit.jupiter.api.Assertions.*;

class GitFeaturesTest {
    @Test void realRepositoryDiffHistoryAndConflict(@TempDir Path folder) throws Exception {
        Path root = folder.toRealPath();
        Git.git(root, "init");
        Git.git(root, "config", "user.email", "test@example.invalid");
        Git.git(root, "config", "user.name", "Frame Test");
        Git.git(root, "config", "commit.gpgsign", "false");
        Path file = root.resolve("file with spaces.txt");
        Files.writeString(file, "original\n");
        Git.git(root, "add", "--", file.getFileName().toString());
        Git.git(root, "commit", "-m", "initial");
        String branch = Git.git(root, "branch", "--show-current").strip();
        Git.git(root, "branch", "other");
        Files.writeString(file, "ours\n");
        Git.git(root, "add", "--", file.getFileName().toString());
        Git.git(root, "commit", "-m", "ours");
        var snapshot = GitData.snapshot(root);
        assertEquals(2, snapshot.history().size());
        assertEquals("ours", snapshot.history().getFirst().subject());
        assertTrue(GitData.commitDiff(root, snapshot.history().getFirst()).contains("+ours"));
        Files.writeString(file, "unstaged\n");
        var change = GitData.snapshot(root).changes().getFirst();
        assertTrue(GitData.diff(root, change).contains("+unstaged"));
        Files.writeString(root.resolve("new file.txt"), "untracked\n");
        var untracked = GitData.snapshot(root).changes().stream().filter(GitData.Change::untracked).findFirst().orElseThrow();
        assertTrue(GitData.diff(root, untracked).contains("untracked"));
        Files.writeString(file, "ours\n");
        Git.git(root, "checkout", "other");
        Files.writeString(file, "theirs\n");
        Git.git(root, "add", "--", file.getFileName().toString());
        Git.git(root, "commit", "-m", "theirs");
        Git.git(root, "checkout", branch);
        assertThrows(java.io.IOException.class, () -> Git.git(root, "merge", "--no-commit", "other"));
        var conflict = GitData.snapshot(root).changes().stream().filter(GitData.Change::conflicted).findFirst().orElseThrow();
        var versions = GitData.merge(root, conflict);
        assertEquals("original\n", GitData.normalize(versions.base()));
        assertEquals("ours\n", GitData.normalize(versions.ours()));
        assertEquals("theirs\n", GitData.normalize(versions.theirs()));
        assertTrue(GitData.conflictMarkers(versions.current()));
        assertFalse(GitData.conflictMarkers("merged\n"));
        assertThrows(java.io.IOException.class, () -> GitData.path(root, "../outside.txt"));
        assertEquals(versions.current(), Files.readString(file));
        assertTrue(GitData.snapshot(root).changes().stream().anyMatch(GitData.Change::conflicted));
    }

    @Test void dockDisplaysSelectedFileAndCommitDiff(@TempDir Path folder) throws Exception {
        org.junit.jupiter.api.Assumptions.assumeFalse(java.awt.GraphicsEnvironment.isHeadless());
        Path root = folder.toRealPath();
        Git.git(root, "init");
        Git.git(root, "config", "user.email", "test@example.invalid");
        Git.git(root, "config", "user.name", "Frame Test");
        Git.git(root, "config", "commit.gpgsign", "false");
        Path file = root.resolve("example.txt");
        Files.writeString(file, "before\n");
        Git.git(root, "add", "--", "example.txt");
        Git.git(root, "commit", "-m", "initial");
        Files.writeString(file, "after\n");
        var editor = edt(() -> {
            var value = new Editor(new String[0]);
            value.folder(root);
            value.addNotify();
            value.actions.get("git").actionPerformed(null);
            return value;
        });
        try {
            await(() -> edt(() -> {
                var pane = (javax.swing.JTextPane)find(editor, "git-diff");
                return pane != null && pane.getText().contains("+after");
            }));
            edt(() -> {
                var list = (javax.swing.JList<?>)find(editor, "git-changes");
                assertEquals(1, list.getModel().getSize());
                var history = (javax.swing.JList<?>)find(editor, "git-history");
                assertEquals(1, history.getModel().getSize());
                java.awt.Container parent = history.getParent();
                while (!(parent instanceof javax.swing.JTabbedPane)) parent=parent.getParent();
                ((javax.swing.JTabbedPane)parent).setSelectedIndex(1);
                return null;
            });
            await(() -> edt(() -> ((javax.swing.JTextPane)find(editor,"git-diff")).getText().contains("+before")));
        } finally { closeFixture(editor); }
    }

    @Test void actualDockFiltersAndStagesReviewedHunk(@TempDir Path folder)throws Exception{
        org.junit.jupiter.api.Assumptions.assumeFalse(java.awt.GraphicsEnvironment.isHeadless());
        Path root=folder.toRealPath();GitHunkTest.init(root);
        Path file=root.resolve("source.txt"),other=root.resolve("other.txt");
        Files.writeString(file,GitHunkTest.source());Files.writeString(other,"before\n");Git.git(root,"add","--","source.txt","other.txt");Git.git(root,"commit","-m","initial");
        String working=GitHunkTest.source().replace("line 2\n","first\n").replace("line 30\n","second\n");
        Files.writeString(file,working);Files.writeString(other,"staged elsewhere\n");Git.git(root,"add","--","other.txt");
        var editor=edt(()->{var value=new Editor(new String[0]);value.folder(root);value.addNotify();value.actions.get("git").actionPerformed(null);return value;});
        try{
            await(()->edt(()->((javax.swing.JList<?>)find(editor,"git-changes")).getModel().getSize()==2));
            edt(()->{((javax.swing.JComboBox<?>)find(editor,"git-status-filter")).setSelectedIndex(2);return null;});
            await(()->edt(()->((javax.swing.JComboBox<?>)find(editor,"git-hunks")).getItemCount()==2));
            edt(()->{
                var list=(javax.swing.JList<?>)find(editor,"git-changes");assertEquals(1,list.getModel().getSize());
                var table=(javax.swing.JTable)find(editor,"git-side-by-side");
                assertTrue(java.util.stream.IntStream.range(0,table.getRowCount()).anyMatch(row->"+first".equals(table.getValueAt(row,3))));
                var hunks=(javax.swing.JComboBox<?>)find(editor,"git-hunks");hunks.setSelectedIndex(0);
                var button=(javax.swing.JButton)find(editor,"git-apply-hunk");assertTrue(button.isEnabled());
                var watcher=new javax.swing.Timer(25,null);
                watcher.addActionListener(a->{for(var window:java.awt.Window.getWindows())if(window instanceof javax.swing.JDialog dialog&&dialog.isShowing()&&dialog.getTitle().equals("Stage hunk")){
                    watcher.stop();var pane=findOptionPane(dialog);if(pane!=null)pane.setValue(javax.swing.JOptionPane.OK_OPTION);else dialog.dispose();return;}});
                var timeout=new javax.swing.Timer(4000,a->{for(var window:java.awt.Window.getWindows())if(window instanceof javax.swing.JDialog dialog&&dialog.isShowing()&&dialog.getTitle().equals("Stage hunk"))dialog.dispose();});timeout.setRepeats(false);
                watcher.start();timeout.start();button.doClick();watcher.stop();timeout.stop();return null;
            });
            await(()->Git.git(root,"diff","--cached","--","source.txt").contains("+first"));
            assertFalse(Git.git(root,"diff","--cached","--","source.txt").contains("+second"));
            assertTrue(Git.git(root,"diff","--cached","--","other.txt").contains("+staged elsewhere"));
            assertEquals(working,Files.readString(file));
            await(()->edt(()->((javax.swing.JComboBox<?>)find(editor,"git-hunks")).getItemCount()==1));
            edt(()->{((javax.swing.JComboBox<?>)find(editor,"git-status-filter")).setSelectedIndex(1);return null;});
            await(()->edt(()->((javax.swing.JList<?>)find(editor,"git-changes")).getModel().getSize()==2));
            edt(()->{((javax.swing.JComboBox<?>)find(editor,"git-status-filter")).setSelectedIndex(0);
                var toggle=(javax.swing.JToggleButton)findText(editor,javax.swing.JToggleButton.class,"Tree");assertNotNull(toggle);toggle.doClick();
                var tree=(javax.swing.JTree)find(editor,"git-change-tree");var treeRoot=(javax.swing.tree.DefaultMutableTreeNode)tree.getModel().getRoot();
                var labels=java.util.Collections.list(treeRoot.children()).stream().map(Object::toString).toList();
                assertTrue(labels.contains("Staged"));assertTrue(labels.contains("Working tree"));
                return null;});
        }finally{closeFixture(editor);}
    }
    @Test void actualDiffUsesReadableSyntaxBackgroundAndSeparateHistoryControls(@TempDir Path folder)throws Exception{
        org.junit.jupiter.api.Assumptions.assumeFalse(java.awt.GraphicsEnvironment.isHeadless());
        Path root=folder.toRealPath();GitHunkTest.init(root);Path file=root.resolve("Example.java");
        Files.writeString(file,"public int value = 1;\n");Git.git(root,"add","--","Example.java");Git.git(root,"commit","--author=Alice <test@example.invalid>","--date=2025-01-01T12:00:00Z","-m","first");
        Files.writeString(file,"public int value = 2;\n");Git.git(root,"add","--","Example.java");Git.git(root,"commit","--author=Bob <test@example.invalid>","--date=2026-02-02T12:00:00Z","-m","second");
        Files.writeString(file,"public String value = \"new\";\n");
        var editor=edt(()->{var v=new Editor(new String[0]);v.setSize(950,650);v.folder(root);v.addNotify();v.actions.get("git").actionPerformed(null);return v;});
        try{
            await(()->edt(()->{var pane=(javax.swing.JTextPane)find(editor,"git-diff");return pane!=null&&pane.getText().contains("+public String");}));
            edt(()->{
                var pane=(javax.swing.JTextPane)find(editor,"git-diff");
                int offset=pane.getDocument().getText(0,pane.getDocument().getLength()).indexOf("+public String")+1;
                var token=pane.getStyledDocument().getCharacterElement(offset).getAttributes();
                var bg=javax.swing.text.StyleConstants.getBackground(token);var fg=javax.swing.text.StyleConstants.getForeground(token);
                assertNotEquals(pane.getBackground(),bg);assertTrue(DockStyle.contrast(fg,bg)>=4.5);
                assertEquals(DockStyle.readable(editor.config.theme.color("keyword"),bg),fg);
                var table=(javax.swing.JTable)find(editor,"git-side-by-side");var model=(GitDiffRows)table.getModel();
                assertTrue(java.util.stream.IntStream.range(0,model.getRowCount()).anyMatch(row->model.cell(row,3).spans().stream().anyMatch(span->span.color().equals("string"))));
                invokeDockAction(pane,"git-toggle-view");assertTrue(((javax.swing.JCheckBox)findText(editor,javax.swing.JCheckBox.class,"Side by side")).isSelected());
                invokeDockAction(pane,"git-history-focus");
                ((javax.swing.JTextField)find(editor,"git-history-author")).setText("Alice");
                ((javax.swing.JTextField)find(editor,"git-history-from")).setText("2025-01-01");
                ((javax.swing.JTextField)find(editor,"git-history-to")).setText("2025-01-01");
                var history=(javax.swing.JList<?>)find(editor,"git-history");assertEquals(1,history.getModel().getSize());assertTrue(history.getModel().getElementAt(0).toString().contains("first"));
                ((javax.swing.JTextField)find(editor,"git-history-to")).setText("2024-01-01");
                assertEquals(0,history.getModel().getSize());assertTrue(((javax.swing.JLabel)find(editor,"git-history-status")).getText().contains("ordered date"));
                return null;
            });
        }finally{closeFixture(editor);}
    }
    private static void invokeDockAction(javax.swing.JComponent start,String id){
        for(java.awt.Component c=start;c!=null;c=c.getParent())if(c instanceof javax.swing.JComponent component){
            var action=component.getActionMap().get(id);if(action!=null){action.actionPerformed(null);return;}
        }
        fail("Dock keyboard action not found: "+id);
    }
    @Test void actualConflictDialogDisablesSaveUntilResolvedAndNeverStages(@TempDir Path folder)throws Exception{
        org.junit.jupiter.api.Assumptions.assumeFalse(java.awt.GraphicsEnvironment.isHeadless());
        Path root=folder.toRealPath();GitHunkTest.init(root);Path file=root.resolve("conflict.txt");
        Files.writeString(file,"base\n");Git.git(root,"add","--","conflict.txt");Git.git(root,"commit","-m","base");
        String branch=Git.git(root,"branch","--show-current").strip();Git.git(root,"branch","theirs");
        Files.writeString(file,"ours\n");Git.git(root,"add","--","conflict.txt");Git.git(root,"commit","-m","ours");
        Git.git(root,"switch","theirs");Files.writeString(file,"theirs\n");Git.git(root,"add","--","conflict.txt");Git.git(root,"commit","-m","theirs");
        Git.git(root,"switch",branch);assertThrows(java.io.IOException.class,()->Git.git(root,"merge","--no-commit","theirs"));
        var actualConflict=GitData.snapshot(root).changes().stream().filter(GitData.Change::conflicted).findFirst().orElseThrow();
        assertTrue(GitData.conflictMarkers(GitData.merge(root,actualConflict).current()));
        var editor=edt(()->{var v=new Editor(new String[0]);v.setSize(950,650);v.folder(root);v.addNotify();v.actions.get("git").actionPerformed(null);return v;});
        try{
            await(()->edt(()->{var button=(javax.swing.JButton)findText(editor,javax.swing.JButton.class,"Resolve conflict");return button!=null&&button.isEnabled();}));
            edt(()->{((javax.swing.JButton)findText(editor,javax.swing.JButton.class,"Resolve conflict")).doClick();return null;});
            await(()->edt(()->{
                if(conflictDialog(editor)!=null)return true;
                for(var w:editor.getOwnedWindows())if(w instanceof javax.swing.JDialog d&&d.isShowing()){
                    var option=findOptionPane(d);if(option!=null)fail("Conflict dialog reported: "+option.getMessage());
                }
                return false;
            }));
            edt(()->{
                var dialog=conflictDialog(editor);
                var save=(javax.swing.JButton)findText(dialog,javax.swing.JButton.class,"Save merged result");assertNotNull(save);assertFalse(save.isEnabled());
                var result=findEditableArea(dialog);assertNotNull(result);assertTrue(GitData.conflictMarkers(result.getText()));
                result.setCaretPosition(0);((javax.swing.JButton)findText(dialog,javax.swing.JButton.class,"Next conflict marker")).doClick();assertTrue(result.getCaretPosition()>0);
                result.setText("resolved\n");assertTrue(save.isEnabled());
                var failure=new java.util.concurrent.atomic.AtomicReference<String>();
                var guard=new javax.swing.Timer(100,event->{for(var window:java.awt.Window.getWindows())if(window instanceof javax.swing.JDialog child&&child.isShowing()&&child!=dialog){
                    var option=findOptionPane(child);if(option!=null){failure.set(String.valueOf(option.getMessage()));child.dispose();}
                }});guard.start();try{save.doClick();}finally{guard.stop();}
                if(failure.get()!=null)fail(failure.get());return null;
            });
            await(()->Files.exists(file)&&"resolved\n".equals(GitData.normalize(Files.readString(file))));
            assertTrue(GitData.snapshot(root).changes().stream().anyMatch(GitData.Change::conflicted));
            assertFalse(Git.git(root,"ls-files","-u","--","conflict.txt").isBlank());
        }finally{closeFixture(editor);}
    }
    private static javax.swing.JDialog conflictDialog(Editor editor){
        for(var window:editor.getOwnedWindows())if(window instanceof javax.swing.JDialog d&&d.isShowing()&&d.getTitle().startsWith("Resolve conflict"))return d;return null;
    }
    private static javax.swing.JTextArea findEditableArea(java.awt.Component root){
        if(root instanceof javax.swing.JTextArea area&&area.isEditable())return area;
        if(root instanceof java.awt.Container c)for(var child:c.getComponents()){var result=findEditableArea(child);if(result!=null)return result;}
        return null;
    }

    private static java.awt.Component findText(java.awt.Component c,Class<?> type,String text){
        if(type.isInstance(c)&&c instanceof javax.swing.AbstractButton b&&text.equals(b.getText()))return c;
        if(c instanceof java.awt.Container container)for(var child:container.getComponents()){var found=findText(child,type,text);if(found!=null)return found;}
        return null;
    }
    private static javax.swing.JOptionPane findOptionPane(java.awt.Component c){
        if(c instanceof javax.swing.JOptionPane p)return p;
        if(c instanceof java.awt.Container container)for(var child:container.getComponents()){var found=findOptionPane(child);if(found!=null)return found;}
        return null;
    }
    private static void closeFixture(Editor editor)throws Exception{
        Git owner=edt(()->{
            var split=find(editor,"git-dock-split");Object value=split!=null&&split.getParent() instanceof javax.swing.JComponent panel?panel.getClientProperty("git-read-owner"):null;
            for(var window:editor.getOwnedWindows())window.dispose();editor.dispose();
            return value instanceof Git git?git:null;
        });
        if(owner!=null)assertTrue(owner.awaitReadShutdown(5000),"Git workers must release fixture repository before TempDir cleanup");
    }
    private static java.awt.Component find(java.awt.Component root, String name) {
        if (name.equals(root.getName())) return root;
        if (root instanceof java.awt.Container parent)
            for (var child : parent.getComponents()) {
                var found = find(child, name);
                if (found != null) return found;
            }
        return null;
    }
    private static <T> T edt(java.util.concurrent.Callable<T> task) throws Exception {
        var future = new java.util.concurrent.FutureTask<>(task);
        javax.swing.SwingUtilities.invokeAndWait(future);
        return future.get();
    }
    private static void await(java.util.concurrent.Callable<Boolean> condition) throws Exception {
        long end = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(15);
        while (System.nanoTime() < end) {
            if (condition.call()) return;
            Thread.sleep(100);
        }
        fail("Git dock did not present the expected diff");
    }

    @Test void parsesRenamedPathsAndConflictCodes() {
        String status = "R  new name.txt" + (char)0 + "old name.txt" + (char)0
                + "UU conflicting.txt" + (char)0;
        var changes = GitData.changes(status);
        assertEquals("old name.txt", changes.get(0).original());
        assertEquals("new name.txt", changes.get(0).path());
        assertTrue(changes.get(0).staged());
        assertTrue(changes.get(1).conflicted());
    }
}
