package ch.framedev.ui;

import ch.framedev.config.Yaml;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import javax.swing.*;
import java.awt.*;
import java.nio.file.*;
import java.util.List;
import java.util.Map;
import java.util.concurrent.*;
import static org.junit.jupiter.api.Assertions.*;
import static ch.framedev.config.InterfaceScale.px;

class GitToolbarTest {
    @Test void compactMenuDelegatesOnlyEnabledActionsAndRestoresWideControls()throws Exception{
        edt(()->{
            var calls=new java.util.concurrent.atomic.AtomicInteger();
            var refresh=new JButton("Refresh",new Glyph("refresh",14));var branches=new JButton("Branches / Remote",new Glyph("git",14));
            var stage=new JButton("Stage selected");stage.addActionListener(e->calls.incrementAndGet());
            var check=new JCheckBox("Ignore whitespace");var disabled=new JButton("Commit staged");disabled.setEnabled(false);disabled.addActionListener(e->fail("Disabled action ran"));
            var toolbar=new GitToolbar("fixture","Actions",640,List.of(refresh,branches,stage,disabled,check),List.of(List.of(refresh,branches)),List.of(stage,disabled,check),Map.of(refresh,"",branches,"Branches"));
            toolbar.setSize(px(226),px(60));toolbar.doLayout();
            assertTrue(refresh.isVisible());assertTrue(branches.isVisible());assertFalse(stage.isVisible());assertFalse(disabled.isVisible());assertFalse(check.isVisible());
            assertTrue(toolbar.getPreferredSize().height<=px(44),"Compact toolbar is one row");
            for(Component c:toolbar.getComponents())if(c.isVisible())assertTrue(c.getX()+c.getWidth()<=toolbar.getWidth());
            var menu=toolbar.popup();var item=(JMenuItem)menu.getComponent(0);assertTrue(item.isEnabled());item.doClick();assertEquals(1,calls.get());
            stage.setEnabled(false);item.doClick();assertEquals(1,calls.get(),"Stale popup must recheck current enable state");
            assertFalse(((JMenuItem)toolbar.popup().getComponent(0)).isEnabled());assertFalse(((JMenuItem)menu.getComponent(1)).isEnabled());
            ((JMenuItem)menu.getComponent(2)).doClick();assertTrue(check.isSelected());assertTrue(((JCheckBoxMenuItem)toolbar.popup().getComponent(2)).isSelected());
            toolbar.setSize(px(900),px(100));toolbar.doLayout();assertTrue(stage.isVisible());assertTrue(disabled.isVisible());assertTrue(check.isVisible());assertFalse(stage.isEnabled());assertEquals("Refresh",refresh.getText());assertEquals("Branches / Remote",branches.getText());
            toolbar.setSize(px(226),px(60));toolbar.doLayout();assertFalse(stage.isVisible());assertTrue(check.isSelected());return null;
        });
    }
    @Test void actualLeftDockRemainsUsableAndWideDockRestoresActions(@TempDir Path folder)throws Exception{
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless());
        String configured=System.getProperty("frame.test.home");Assumptions.assumeTrue(configured!=null,"Requires startup-isolated test JVM home");
        Path expected=Path.of(configured).toAbsolutePath().normalize();
        assertEquals(expected,Path.of(System.getProperty("user.home")).toAbsolutePath().normalize());
        assertTrue(Yaml.HOME.toAbsolutePath().normalize().startsWith(expected),"Frame home must be isolated before Editor initialization");
        System.out.println("Git GUI fixture startup home verified isolated: "+expected);
        Path root=folder.toRealPath();GitHunkTest.init(root);Path file=Files.writeString(root.resolve("example.txt"),"before\n");Git.git(root,"add","--","example.txt");Git.git(root,"commit","-m","fixture");Files.writeString(file,"after\n");
        // Native peer without showing or requesting focus; the fixture itself is sized exactly.
        Editor editor=edt(()->{var value=new Editor(new String[0]);value.setSize(950,680);value.addNotify();value.folder(root);value.actions.get("git").actionPerformed(null);return value;});
        Git owner=null;
        try{
            await(()->edt(()->{var diff=(JTextPane)find(editor,"git-diff");return diff!=null&&diff.getText().contains("+after");}));
            var panel=edt(()->{for(var pane:List.of(editor.terminals.docks.group(DockManager.Position.LEFT),editor.terminals.docks.group(DockManager.Position.RIGHT),editor.terminals.docks.group(DockManager.Position.BOTTOM)))for(int i=0;i<pane.getTabCount();i++)if(pane.getTitleAt(i).equals("Git"))return (JComponent)pane.getComponentAt(i);throw new AssertionError("Git dock not found");});
            owner=(Git)panel.getClientProperty("git-read-owner");assertNotNull(owner);
            edt(()->{editor.terminals.docks.move(panel,DockManager.Position.LEFT);return null;});
            for(String themeName:List.of("Shades of Purple","Light")){
                edt(()->{
                    var theme=editor.config.themes.get(themeName);assertNotNull(theme);editor.config.theme=theme;editor.apply(theme);
                    layoutAt(panel,px(235),px(392));
                    assertUsable(panel);
                    var split=(JSplitPane)find(panel,"git-dock-split");assertEquals(JSplitPane.VERTICAL_SPLIT,split.getOrientation());
                    // Move the divider within its legal range. Layout must not snap back to its default.
                    int manual=Math.min(split.getMaximumDividerLocation(),split.getMinimumDividerLocation()+px(22));
                    split.setDividerLocation(manual);layoutAt(panel,px(235),px(392));assertEquals(manual,split.getDividerLocation());
                    assertUsable(panel);
                    layoutAt(panel,px(235),px(570));assertUsable(panel);
                    // Simulate a previously large list and then shrink back to the reported height.
                    split.setDividerLocation(split.getMaximumDividerLocation());layoutAt(panel,px(235),px(570));
                    layoutAt(panel,px(235),px(392));assertUsable(panel);
                    return null;
                });
            }
            edt(()->{
                var toolbar=(GitToolbar)find(panel,"git-main-toolbar");
                var open=(JMenuItem)java.util.Arrays.stream(toolbar.popup().getComponents()).filter(c->c instanceof JMenuItem item&&"Open file".equals(item.getText())).findFirst().orElseThrow();assertTrue(open.isEnabled());open.doClick();return null;
            });
            await(()->edt(()->editor.current()!=null&&file.equals(editor.current().path)));
            edt(()->{editor.terminals.docks.move(panel,DockManager.Position.BOTTOM);layoutAt(panel,px(900),px(420));
                var toolbar=(GitToolbar)find(panel,"git-main-toolbar");assertTrue(toolbar.getWidth()>=px(640));assertFalse(find(toolbar,"git-main-toolbar-overflow").isVisible());assertTrue(findText(toolbar,"Stage selected").isVisible());
                assertEquals(JSplitPane.HORIZONTAL_SPLIT,((JSplitPane)find(panel,"git-dock-split")).getOrientation());return null;});
        }finally{
            edt(()->{editor.dispose();return null;});
            if(owner!=null)assertTrue(owner.awaitReadShutdown(5000),"Git worker must release temporary repository");
        }
    }
    private static void assertUsable(JComponent panel){
        var toolbar=(GitToolbar)find(panel,"git-main-toolbar");assertTrue(toolbar.getHeight()<=px(44));assertTrue(find(toolbar,"git-main-toolbar-overflow").isVisible());
        var list=(JList<?>)find(panel,"git-changes");var listViewport=(JViewport)list.getParent();
        assertTrue(listViewport.getExtentSize().height>=px(20),"Changes viewport: "+listViewport.getExtentSize());
        var hunks=(JComboBox<?>)find(panel,"git-hunks");assertTrue(hunks.getItemCount()>0);assertTrue(hunks.isVisible());
        var diffToolbar=(GitToolbar)find(panel,"git-diff-toolbar");var diffToolbarBounds=SwingUtilities.convertRectangle(hunks.getParent(),hunks.getBounds(),diffToolbar);
        assertTrue(diffToolbarBounds.y>=0&&diffToolbarBounds.y+diffToolbarBounds.height<=diffToolbar.getHeight(),"Hunk selector clipped: "+diffToolbarBounds+" in "+diffToolbar.getSize());
        var diff=(JTextPane)find(panel,"git-diff");var viewport=(JViewport)diff.getParent();
        assertTrue(viewport.getExtentSize().height>=px(60),"Diff viewport must show actual patch lines: "+viewport.getExtentSize());assertTrue(diff.getText().contains("+after"));
        System.out.println("Git hidden peer "+panel.getSize()+" changes "+listViewport.getExtentSize()+" diff "+viewport.getExtentSize()+" hunk "+diffToolbarBounds);
    }
    private static void layoutAt(JComponent panel,int width,int height){
        panel.setSize(width,height);
        for(int i=0;i<4;i++)layoutTree(panel);
    }
    private static void layoutTree(Container container){
        container.doLayout();for(Component child:container.getComponents())if(child instanceof Container nested&&child.isVisible())layoutTree(nested);
    }
    private static AbstractButton findText(Component c,String text){if(c instanceof AbstractButton b&&text.equals(b.getText()))return b;if(c instanceof Container p)for(var child:p.getComponents()){var found=findText(child,text);if(found!=null)return found;}return null;}
    private static Component find(Component c,String name){if(name.equals(c.getName()))return c;if(c instanceof Container p)for(var child:p.getComponents()){var found=find(child,name);if(found!=null)return found;}return null;}
    private static <T>T edt(Callable<T> task)throws Exception{var future=new FutureTask<>(task);SwingUtilities.invokeAndWait(future);return future.get(15,TimeUnit.SECONDS);}
    private static void await(Callable<Boolean> condition)throws Exception{long until=System.nanoTime()+TimeUnit.SECONDS.toNanos(15);while(System.nanoTime()<until){if(condition.call())return;Thread.sleep(30);}fail("Git dock layout did not settle");}
}
