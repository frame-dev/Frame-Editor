package ch.framedev.ui;

import ch.framedev.config.Yaml;
import ch.framedev.editor.DocumentTab;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import javax.swing.*;
import javax.swing.text.JTextComponent;
import java.awt.*;
import java.nio.file.*;
import java.util.concurrent.*;
import java.util.function.Predicate;
import static org.junit.jupiter.api.Assertions.*;

class WorkspaceSearchGuiTest {
    @TempDir static Path home;
    @BeforeAll static void config()throws Exception{
        String old=System.getProperty("user.home");
        try{
            System.setProperty("user.home",home.toString());assertTrue(Yaml.HOME.toAbsolutePath().normalize().startsWith(home.toAbsolutePath().normalize()),"Never use production profile");Yaml.install();
            Path settings=Yaml.HOME.resolve("settings.yml");
            Files.writeString(settings,Files.readString(settings)
                    .replace("autoUpdateLanguageServers: true","autoUpdateLanguageServers: false")
                    .replace("languageServers: true","languageServers: false"));
        }finally{System.setProperty("user.home",old);}
    }
    @Test void actualSearchReviewSelectiveApplyStaleBufferUndoAndEncoding(@TempDir Path folder)throws Exception{
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless());
        Path root=folder.toRealPath();Path one=Files.writeString(root.resolve("one.txt"),"needle disk\n");
        Path two=Files.writeString(root.resolve("two.txt"),"\uFEFFneedle\r\n");
        byte[] oneDisk=Files.readAllBytes(one),twoDisk=Files.readAllBytes(two);
        Editor editor=edt(()->{
            var e=new Editor(new String[0]);e.setSize(1000,720);e.setVisible(true);e.folder(root);e.open(one);
            e.current().area.setText("needle dirty\nneedle");
            e.terminals.docks.clearPreference(WorkspaceSearchDialog.TITLE);e.actions.get("searchProject").actionPerformed(null);return e;
        });
        try{
            JPanel search=edt(()->find(editor,JPanel.class,c->"workspaceSearch".equals(c.getName())));assertNotNull(search);
            assertSame(DockManager.Position.LEFT,edt(()->editor.terminals.docks.position(search)));
            edt(()->{
                text(search,"workspaceSearchQuery").setText("needle");
                text(search,"workspaceSearchReplacement").setText("changed");
                text(search,"workspaceSearchIncludes").setText("*.txt");
                button(search,"Search").doClick();return null;
            });
            JTable results=find(search,JTable.class,t->"workspaceSearchResults".equals(t.getName()));
            waitFor(()->edt(()->results.getRowCount()==3&&button(search,"Review selected replacements").isEnabled()));
            edt(()->{
                for(int row=0;row<results.getRowCount();row++)if(results.getValueAt(row,1).equals("two.txt")){
                    results.setRowSelectionInterval(row,row);
                    button(search,"Clear file").doClick();assertEquals(false,results.getValueAt(row,0));
                    results.setRowSelectionInterval(row,row);
                    button(search,"Select file").doClick();assertEquals(true,results.getValueAt(row,0));
                    break;
                }
                deselectSecondLine(results);
                button(search,"Review selected replacements").doClick();return null;
            });
            waitFor(()->edt(()->dialog("workspaceReplacePreview")!=null));
            JDialog stale=edt(()->dialog("workspaceReplacePreview"));
            edt(()->{
                editor.current().area.append(" NEW");
                button(stale,"Apply to editor tabs").doClick();return null;
            });
            waitFor(()->edt(()->label(stale,"workspaceReplaceStatus").getText().startsWith("Apply blocked")));
            assertArrayEquals(oneDisk,Files.readAllBytes(one));assertArrayEquals(twoDisk,Files.readAllBytes(two));
            assertEquals("needle dirty\nneedle NEW",edt(()->editor.current().area.getText()));
            edt(()->{button(stale,"Cancel").doClick();button(search,"Search").doClick();return null;});
            waitFor(()->edt(()->results.getRowCount()==3&&button(search,"Review selected replacements").isEnabled()));
            edt(()->{deselectSecondLine(results);button(search,"Review selected replacements").doClick();return null;});
            waitFor(()->edt(()->dialog("workspaceReplacePreview")!=null));
            JDialog diskStale=edt(()->dialog("workspaceReplacePreview"));
            var stamp=Files.getLastModifiedTime(two);
            Files.writeString(two,"\uFEFFneedlz\r\n");Files.setLastModifiedTime(two,stamp);
            edt(()->{button(diskStale,"Apply to editor tabs").doClick();return null;});
            waitFor(()->edt(()->label(diskStale,"workspaceReplaceStatus").getText().startsWith("Apply blocked")));
            assertEquals("needle dirty\nneedle NEW",edt(()->editor.current().area.getText()));
            assertFalse(edt(()->editor.documents.values().stream().anyMatch(tab->two.equals(tab.path))));
            Files.write(two,twoDisk);
            edt(()->{button(diskStale,"Cancel").doClick();button(search,"Search").doClick();return null;});
            waitFor(()->edt(()->results.getRowCount()==3&&button(search,"Review selected replacements").isEnabled()));
            edt(()->{deselectSecondLine(results);button(search,"Review selected replacements").doClick();return null;});
            waitFor(()->edt(()->dialog("workspaceReplacePreview")!=null));
            JDialog reviewed=edt(()->dialog("workspaceReplacePreview"));
            edt(()->{
                var list=find(reviewed,JList.class,l->"workspaceReplaceFiles".equals(l.getName()));
                assertEquals(2,list.getModel().getSize());
                for(int i=0;i<list.getModel().getSize();i++)if(list.getModel().getElementAt(i).toString().startsWith("one.txt"))list.setSelectedIndex(i);
                assertEquals("needle dirty\nneedle NEW",text(reviewed,"workspaceReplaceBefore").getText());
                assertEquals("changed dirty\nneedle NEW",text(reviewed,"workspaceReplaceAfter").getText());
                assertEquals(1,text(reviewed,"workspaceReplaceBefore").getHighlighter().getHighlights().length);
                assertEquals(1,text(reviewed,"workspaceReplaceAfter").getHighlighter().getHighlights().length);
                // A real delegate update must not erase the reviewed changes
                // or duplicate their highlights after the queued refresh.
                ch.framedev.theme.Theme.refreshToolTree(reviewed);
                return null;
            });
            edt(()->{
                assertEquals(1,text(reviewed,"workspaceReplaceBefore").getHighlighter().getHighlights().length);
                assertEquals(1,text(reviewed,"workspaceReplaceAfter").getHighlighter().getHighlights().length);
                assertEquals(0,text(reviewed,"workspaceReplaceBefore").getHighlighter().getHighlights()[0].getStartOffset());
                assertEquals(7,text(reviewed,"workspaceReplaceAfter").getHighlighter().getHighlights()[0].getEndOffset());
                button(reviewed,"Apply to editor tabs").doClick();return null;
            });
            waitFor(()->edt(()->!reviewed.isDisplayable()&&label(search,"workspaceSearchStatus").getText().contains("replacements applied")));
            edt(()->{
                var tabs=editor.documents.values().stream().toList();
                DocumentTab a=tabs.stream().filter(d->one.equals(d.path)).findFirst().orElseThrow();
                DocumentTab b=tabs.stream().filter(d->two.equals(d.path)).findFirst().orElseThrow();
                assertEquals("changed dirty\nneedle NEW",a.area.getText());assertTrue(a.dirty);
                assertEquals("changed\n",b.area.getText());assertTrue(b.dirty);
                assertArrayEquals(oneDisk,Files.readAllBytes(one));assertArrayEquals(twoDisk,Files.readAllBytes(two));
                a.area.undoLastAction();b.area.undoLastAction();
                assertEquals("needle dirty\nneedle NEW",a.area.getText());assertEquals("needle\n",b.area.getText());
                b.area.redoLastAction();b.save(two);
                assertEquals("\uFEFFchanged\r\n",Files.readString(two));
                return null;
            });
        }finally{edt(()->{editor.dispose();return null;});}
    }
    @Test void hiddenDockCanMoveReopenNavigateAndCancelOnProjectChange(@TempDir Path folder)throws Exception{
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless());
        Path one=Files.createDirectory(folder.resolve("one"));Path two=Files.createDirectory(folder.resolve("two"));
        Path source=Files.writeString(one.resolve("sample.txt"),"first\nneedle here\n");
        Path other=Files.writeString(two.resolve("other.txt"),"different needle\n");
        Editor editor=edt(()->{
            var e=new Editor(new String[0]);e.setSize(880,620);e.addNotify();e.folder(one);e.validate();
            assertFalse(e.isShowing());
            e.terminals.docks.clearPreference(WorkspaceSearchDialog.TITLE);e.actions.get("searchProject").actionPerformed(null);e.validate();return e;
        });
        try{
            var search=edt(()->find(editor,JPanel.class,c->"workspaceSearch".equals(c.getName())));
            assertNotNull(search);
            var docks=editor.terminals.docks;
            edt(()->{
                assertSame(DockManager.Position.LEFT,docks.position(search));
                var left=docks.group(DockManager.Position.LEFT);
                assertSame(search,left.getSelectedComponent());
                assertTrue(left.getTabCount()>=2,"Search alongside Explorer");
                assertNull(dialog("workspaceSearch"),"Search is no longer a separate dialog");
                assertTrue(editor.config.layout.group("menus").list("View").contains("searchProject"));
                assertTrue(editor.config.layout.group("menus").list("Window").contains("searchProject"));
                assertTrue(new CommandPalette(editor).commands().stream().anyMatch(c->c.id().equals("searchProject")));
                text(search,"workspaceSearchQuery").setText("needle");
                button(search,"Search").doClick();return null;
            });
            var results=find(search,JTable.class,t->"workspaceSearchResults".equals(t.getName()));
            waitFor(()->edt(()->results.getRowCount()==1&&button(search,"Review selected replacements").isEnabled()));
            for(String name:java.util.List.of("Light","ShadesOfPurple")){
                edt(()->{
                    var theme=WorkbenchVisualGapsTest.theme(name);
                    editor.config.theme=theme;editor.apply(theme);editor.validate();
                    assertFalse(editor.isShowing());
                    assertTrue(search.getWidth()>120&&search.getHeight()>150);
                    assertEquals(1,results.getRowCount());
                    assertTrue(ch.framedev.theme.ThemePalette.contrast(text(search,"workspaceSearchQuery").getForeground(),text(search,"workspaceSearchQuery").getBackground())>=4.5);
                    WorkbenchPaletteTest.capture(search,name+"-SearchDock");
                    var advanced=find(search,JToggleButton.class,b->"Search options".equals(b.getText()));advanced.doClick();editor.validate();
                    WorkbenchPaletteTest.capture(search,name+"-SearchDockOptions");advanced.doClick();editor.validate();
                    return null;
                });
            }
            edt(()->{
                docks.move(search,DockManager.Position.RIGHT);
                assertSame(DockManager.Position.RIGHT,docks.position(search));
                assertEquals(1,results.getRowCount());
                editor.actions.get("searchProject").actionPerformed(null);
                assertSame(search,docks.group(DockManager.Position.RIGHT).getSelectedComponent());
                ch.framedev.theme.Theme.refreshToolTree(search);
                results.setRowSelectionInterval(0,0);
                assertNotNull(results.getActionMap().get("openMatch"));
                results.getActionMap().get("openMatch").actionPerformed(null);
                return null;
            });
            waitFor(()->edt(()->editor.current()!=null&&editor.current().path!=null
                    &&Files.isSameFile(source,editor.current().path)));
            edt(()->{
                assertEquals(1,editor.current().area.getCaretLineNumber());
                button(search,"Search").doClick();
                editor.folder(two);
                return null;
            });
            waitFor(()->edt(()->!docks.contains(search)));
            edt(()->{
                assertEquals(0,results.getRowCount(),"Old results discarded on project change");
                editor.actions.get("searchProject").actionPerformed(null);
                var reopened=find(editor,JPanel.class,c->"workspaceSearch".equals(c.getName()));
                assertNotNull(reopened);assertNotSame(search,reopened);
                assertSame(DockManager.Position.RIGHT,docks.position(reopened));
                text(reopened,"workspaceSearchQuery").setText("needle");
                button(reopened,"Search").doClick();
                docks.removeTitle(WorkspaceSearchDialog.TITLE);
                assertFalse(docks.contains(reopened));
                assertFalse(editor.isShowing());
                return null;
            });
            assertEquals("different needle\n",Files.readString(other));
        }finally{edt(()->{editor.dispose();return null;});}
    }
    private static void deselectSecondLine(JTable table){
        for(int row=0;row<table.getRowCount();row++)
            if(table.getValueAt(row,1).toString().equals("one.txt")&&table.getValueAt(row,2).toString().startsWith("2:"))table.setValueAt(false,row,0);
    }
    private static <T>T edt(Callable<T> task)throws Exception{
        FutureTask<T> f=new FutureTask<>(task);SwingUtilities.invokeAndWait(f);return f.get();
    }
    private static void waitFor(Callable<Boolean> ready)throws Exception{
        long end=System.nanoTime()+8_000_000_000L;
        while(!ready.call()){if(System.nanoTime()>end)fail("Timed out waiting for project search UI");Thread.sleep(40);}
    }
    private static JDialog dialog(String name){
        for(Window window:Window.getWindows())if(window instanceof JDialog d&&d.isShowing()&&name.equals(d.getName()))return d;
        return null;
    }
    private static JTextComponent text(Container owner,String name){return find(owner,JTextComponent.class,c->name.equals(c.getName()));}
    private static JLabel label(Container owner,String name){return find(owner,JLabel.class,c->name.equals(c.getName()));}
    private static JButton button(Container owner,String caption){return find(owner,JButton.class,b->caption.equals(b.getText()));}
    private static <T extends Component>T find(Container parent,Class<T> type,Predicate<T> check){
        for(Component child:parent.getComponents()){
            if(type.isInstance(child)&&check.test(type.cast(child)))return type.cast(child);
            if(child instanceof Container nested){var result=find(nested,type,check);if(result!=null)return result;}
        }
        return null;
    }
}
