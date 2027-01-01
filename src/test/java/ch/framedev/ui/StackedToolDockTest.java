package ch.framedev.ui;

import ch.framedev.config.Yaml;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import javax.swing.*;
import java.awt.*;
import java.nio.file.*;
import java.util.concurrent.*;
import static org.junit.jupiter.api.Assertions.*;

class StackedToolDockTest {
    @TempDir static Path home;
    @BeforeAll static void settings()throws Exception{
        String old=System.getProperty("user.home");
        try{
            System.setProperty("user.home",home.toString());
            assertTrue(Yaml.HOME.toAbsolutePath().normalize().startsWith(home.toAbsolutePath().normalize()),"Never use production profile");
            Yaml.install();Path file=Yaml.HOME.resolve("settings.yml");
            Files.writeString(file,Files.readString(file).replace("languageServers: true","languageServers: false").replace("autoUpdateLanguageServers: true","autoUpdateLanguageServers: false"));
        }finally{System.setProperty("user.home",old);}
    }
    @Test void realHiddenStackGroupsBothSidesTabsMenusDividersStateAndRestart(@TempDir Path project)throws Exception{
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless());
        Editor editor=edt(()->create(project));
        var first=new JPanel();var input=new JTextField("Retained input");first.add(input);
        var second=new JPanel();var third=new JPanel();var fourth=new JPanel();var fifth=new JPanel();
        var rightPrimary=new JPanel();
        try{
            edt(()->{
                var d=editor.terminals.docks;
                d.show("Fixture Search",first,DockManager.Position.LEFT);
                d.show("Fixture Git",second,DockManager.Position.LEFT);
                d.show("Fixture terminal output",third);
                d.show("Fixture AI [fixture.extension]",fourth,DockManager.Position.RIGHT);
                d.show("Fixture Problems",fifth);
                d.show("Fixture Inspector",rightPrimary,DockManager.Position.RIGHT);
                // Existing menu items remain in their original order; new groups
                // are reached using the real Dock popup actions, without showing it.
                assertEquals("Dock left",((JMenuItem)d.menu(first).getComponent(0)).getText());
                newGroup(d,first,"Stack left");int left=d.stackGroup(first);assertTrue(left>0);
                group(d,second,"Stack left",left);assertEquals(left,d.stackGroup(second));
                newGroup(d,third,"Stack left");assertTrue(d.stackGroup(third)>left);
                newGroup(d,fourth,"Stack right");int right=d.stackGroup(fourth);assertTrue(right>0);
                group(d,fifth,"Stack right",right);
                assertSame(first.getParent(),second.getParent());
                assertSame(fourth.getParent(),fifth.getParent());
                assertEquals(2,((JTabbedPane)first.getParent()).getTabCount());
                assertEquals(2,((JTabbedPane)fourth.getParent()).getTabCount());
                assertSame(rightPrimary,d.group(DockManager.Position.RIGHT).getSelectedComponent());
                assertEquals(DockManager.Position.LEFT,d.position(third));
                assertTrue(SwingUtilities.isDescendingFrom(first,editor.workspace));
                assertTrue(SwingUtilities.isDescendingFrom(fourth,editor.workspace));
                d.show("Fixture Search",first);
                assertSame(first,((JTabbedPane)first.getParent()).getSelectedComponent());
                assertEquals("Retained input",input.getText());
                editor.validate();return null;
            });
            for(String name:java.util.List.of("Light","ShadesOfPurple"))edt(()->{
                var theme=WorkbenchVisualGapsTest.theme(name);editor.config.theme=theme;editor.apply(theme);editor.validate();
                assertFalse(editor.isShowing());
                assertNotNull(find(editor,"leftStackDivider1"));assertNotNull(find(editor,"rightStackDivider1"));
                WorkbenchPaletteTest.capture(editor.getRootPane(),name+"-StackedDocks");
                return null;
            });
            edt(()->{
                var d=editor.terminals.docks;
                var split=(JSplitPane)find(editor,"rightStackDivider1");
                assertTrue(split.getHeight()>100);
                split.setDividerLocation(split.getHeight()/3);
                // Move across sides to an existing tab stack and back, then
                // explicitly unpin into the ordinary primary tab group.
                group(d,first,"Stack right",d.stackGroup(fourth));
                assertEquals(DockManager.Position.RIGHT,d.position(first));
                ((JMenuItem)d.menu(first).getComponent(0)).doClick();
                assertEquals(0,d.stackGroup(first));assertEquals(DockManager.Position.LEFT,d.position(first));
                assertEquals("Retained input",input.getText());
                group(d,first,"Stack left",d.stackGroup(second));
                assertSame(first.getParent(),second.getParent());
                assertFalse(editor.isShowing());
                return null;
            });
        }finally{edt(()->{editor.dispose();return null;});}
        var saved=Yaml.read(Yaml.HOME.resolve("tool-docks.yml")).data();
        assertEquals("LEFT",saved.get("Fixture Search"));
        assertEquals(saved.get("__frame_stack_slot_Fixture Search"),saved.get("__frame_stack_slot_Fixture Git"));
        assertEquals("RIGHT",saved.get("Fixture AI [fixture.extension]"));
        assertTrue(saved.containsKey("__frame_stack_height_RIGHT_1"),"Resized stack divider saved");
        Editor restart=edt(()->create(project));
        try{edt(()->{
            var d=restart.terminals.docks;var a=new JPanel();var b=new JPanel();var c=new JPanel();var r=new JPanel();var p=new JPanel();
            d.show("Fixture Search",a);d.show("Fixture Git",b);d.show("Fixture terminal output",c);
            d.show("Fixture AI [fixture.extension]",r);d.show("Fixture Inspector",p);
            assertEquals(DockManager.Position.LEFT,d.position(a));assertSame(a.getParent(),b.getParent());
            assertSame(b,((JTabbedPane)a.getParent()).getComponentAt(0),"Persisted tab order, opened in reverse order");
            assertTrue(d.stackGroup(c)>d.stackGroup(a));
            assertEquals(DockManager.Position.RIGHT,d.position(r));assertTrue(d.stackGroup(r)>0);
            assertEquals(0,d.stackGroup(p));assertSame(p,d.group(DockManager.Position.RIGHT).getSelectedComponent());
            var closed=new java.util.concurrent.atomic.AtomicInteger();d.onHide(a,closed::incrementAndGet);
            d.removeTitle("Fixture Search");assertEquals(1,closed.get());assertNull(d.position(a));
            assertNotNull(d.position(b));
            restart.terminals.closeAll();assertFalse(d.hasTools());assertFalse(restart.isShowing());
            return null;
        });}finally{edt(()->{restart.dispose();return null;});}
    }

    private static Editor create(Path project)throws Exception{
        var e=new Editor(new String[0]);e.setSize(1240,790);e.addNotify();e.folder(project);e.validate();assertFalse(e.isShowing());return e;
    }
    private static void newGroup(DockManager manager,Component c,String side){
        JMenu menu=menu(manager,c,side);assertTrue(menu.getItem(0).isEnabled());menu.getItem(0).doClick();
    }
    private static void group(DockManager manager,Component c,String side,int slot){
        JMenu menu=menu(manager,c,side);
        for(int i=0;i<menu.getItemCount();i++){
            var item=menu.getItem(i);
            if(item!=null&&item.getText().equals("Group "+slot+" (tabs)")){assertTrue(item.isEnabled());item.doClick();return;}
        }
        fail("Missing existing stack group "+slot);
    }
    private static JMenu menu(DockManager manager,Component c,String label){
        for(Component child:manager.menu(c).getComponents())if(child instanceof JMenu m&&label.equals(m.getText()))return m;
        throw new AssertionError("Missing "+label);
    }
    private static Component find(Container root,String name){
        for(Component child:root.getComponents()){
            if(name.equals(child.getName()))return child;
            if(child instanceof Container nested){Component result=find(nested,name);if(result!=null)return result;}
        }
        return null;
    }
    private static <T>T edt(Callable<T> action)throws Exception{
        var future=new FutureTask<>(action);SwingUtilities.invokeAndWait(future);return future.get();
    }
}
