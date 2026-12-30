package ch.framedev.ui;

import ch.framedev.config.Yaml;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import javax.swing.*;
import javax.tools.ToolProvider;
import java.awt.*;
import java.nio.file.*;
import java.util.*;
import java.util.List;
import java.util.concurrent.*;
import java.util.jar.*;
import static org.junit.jupiter.api.Assertions.*;

class WorkbenchContributionTest {
    @TempDir static Path home;
    @BeforeAll static void setup()throws Exception{
        String old=System.getProperty("user.home");
        try{System.setProperty("user.home",home.toString());Yaml.install();}
        finally{System.setProperty("user.home",old);}
    }
    static <T>T edt(Callable<T> call)throws Exception{
        var task=new FutureTask<>(call);SwingUtilities.invokeAndWait(task);return task.get();
    }
    static Component named(Container parent,String name){
        for(Component component:parent.getComponents()){
            if(name.equals(component.getName()))return component;
            if(component instanceof Container child){var found=named(child,name);if(found!=null)return found;}
        }
        return null;
    }
    @Test void realJarContributesMultiplePanelsAndActions(@TempDir Path root)throws Exception{
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless());
        Path directory=Files.createDirectories(Yaml.HOME.resolve("extensions"));
        Path source=Files.writeString(root.resolve("WorkbenchPlugin.java"),"""
                package sample;
                import ch.framedev.extensions.*;
                import javax.swing.*;
                import java.util.*;
                public class WorkbenchPlugin implements FrameExtension {
                    public String id(){return "workbenchtst";}
                    public String name(){return "Workbench fixture";}
                    public void activate(ExtensionContext c){
                        c.registerWorkbenchAction("panels","Open panels",EnumSet.allOf(ExtensionContext.ActionPlacement.class),"ctrl alt F11",()->{
                            JPanel left=new JPanel();left.setName("fixtureLeft");
                            JPanel right=new JPanel();right.setName("fixtureRight");
                            JPanel bottom=new JPanel();bottom.setName("fixtureBottom");
                            c.showToolPanel("left","Left",left,ExtensionContext.DockPosition.LEFT);
                            c.showToolPanel("right","Right",right,ExtensionContext.DockPosition.RIGHT);
                            c.showToolPanel("bottom","Bottom",bottom,ExtensionContext.DockPosition.BOTTOM);
                        });
                        c.onWorkspaceEvent(event->{try{c.writeSetting("event",event.type().name());}catch(Exception ex){throw new RuntimeException(ex);}});
                    }
                }
                """);
        Path classes=Files.createDirectory(root.resolve("classes"));
        assertEquals(0,ToolProvider.getSystemJavaCompiler().run(null,null,null,"--release","25","-cp",System.getProperty("java.class.path"),"-d",classes.toString(),source.toString()));
        Path jar=directory.resolve("workbench-fixture.jar");
        try(var zip=new JarOutputStream(Files.newOutputStream(jar))){
            zip.putNextEntry(new JarEntry("sample/WorkbenchPlugin.class"));Files.copy(classes.resolve("sample/WorkbenchPlugin.class"),zip);zip.closeEntry();
            zip.putNextEntry(new JarEntry("META-INF/services/ch.framedev.extensions.FrameExtension"));zip.write("sample.WorkbenchPlugin".getBytes(java.nio.charset.StandardCharsets.UTF_8));zip.closeEntry();
        }
        var editor=edt(()->{var e=new Editor(new String[]{root.toString()});e.setSize(1200,800);e.setVisible(true);return e;});
        try{
            edt(()->{
                var field=Editor.class.getDeclaredField("extensions");field.setAccessible(true);
                var host=(ExtensionHost)field.get(editor);host.enableExtension(jar.getFileName().toString());
                var action=editor.actions.get("extension.workbenchtst.panels");assertNotNull(action);
                assertEquals(true,action.getValue(Workspace.EXTENSION_TOOLBAR));
                assertEquals(true,action.getValue(Workspace.EXTENSION_CONTEXT));
                assertEquals(true,action.getValue(Workspace.EXTENSION_ACTIVITY));
                assertNotNull(action.getValue(Action.ACCELERATOR_KEY));
                var menu=Arrays.stream(editor.getJMenuBar().getComponents()).filter(c->c instanceof JMenu m&&m.getText().equals("Extension Actions")).map(c->(JMenu)c).findFirst().orElseThrow();
                menu.getItem(0).doClick();
                var docks=editor.terminals.docks;
                Component left=named(editor,"fixtureLeft"),right=named(editor,"fixtureRight"),bottom=named(editor,"fixtureBottom");
                assertEquals(DockManager.Position.LEFT,docks.position(left));assertEquals(DockManager.Position.RIGHT,docks.position(right));assertEquals(DockManager.Position.BOTTOM,docks.position(bottom));
                docks.undock(left);assertNull(docks.position(left));assertTrue(SwingUtilities.getWindowAncestor(left) instanceof JDialog);
                docks.move(left,DockManager.Position.RIGHT);assertEquals(DockManager.Position.RIGHT,docks.position(left));
                docks.undock(left);
                host.disableExtension(jar.getFileName().toString());assertFalse(docks.contains(left));assertFalse(docks.contains(right));assertFalse(docks.contains(bottom));assertNull(editor.actions.get("extension.workbenchtst.panels"));
                host.enableExtension(jar.getFileName().toString());editor.actions.get("extension.workbenchtst.panels").actionPerformed(null);
                var window=Arrays.stream(editor.getOwnedWindows()).filter(w->w instanceof JDialog&&w.isShowing()).map(w->(JDialog)w).filter(w->named(w,"fixtureLeft")!=null).findFirst().orElseThrow();
                window.dispatchEvent(new java.awt.event.WindowEvent(window,java.awt.event.WindowEvent.WINDOW_CLOSING));
                assertEquals(DockManager.Position.RIGHT,docks.position(named(editor,"fixtureLeft")));
                editor.open(Files.writeString(root.resolve("probe.txt"),"fixture"));
                return null;
            });
            edt(()->null);
            assertEquals("ACTIVE_FILE_CHANGED",Files.readString(Yaml.HOME.resolve("extension-data").resolve(UUID.nameUUIDFromBytes("workbenchtst".getBytes(java.nio.charset.StandardCharsets.UTF_8)).toString()).resolve("event.txt")));
        }finally{edt(()->{editor.dispose();return null;});}
    }
}
