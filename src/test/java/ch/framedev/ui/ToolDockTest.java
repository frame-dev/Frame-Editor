package ch.framedev.ui;

import ch.framedev.config.Yaml;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import javax.swing.*;
import java.awt.*;
import java.nio.file.*;
import java.util.List;
import java.util.Map;
import java.util.concurrent.FutureTask;
import java.util.concurrent.Callable;

import static org.junit.jupiter.api.Assertions.*;

class ToolDockTest {
    @TempDir static Path home;
    @BeforeAll static void settings() throws Exception {
        String original=System.getProperty("user.home");
        try{
            System.setProperty("user.home",home.toString());Yaml.install();
            Path settings=Yaml.HOME.resolve("settings.yml");
            Files.writeString(settings,Files.readString(settings).replace("autoUpdateLanguageServers: true","autoUpdateLanguageServers: false"));
        }finally {System.setProperty("user.home",original);}
    }

    private static <T> T edt(Callable<T> command)throws Exception{
        var task=new FutureTask<>(command);SwingUtilities.invokeAndWait(task);return task.get();
    }

    @Test void toolMenuMovesExistingComponentAndRestoresPreferredPosition()throws Exception {
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless());
        edt(()->{
            var editor=new Editor(new String[0]);
            try {
                editor.setSize(1100,760);editor.setVisible(true);
                var tests=new JPanel(new BorderLayout());
                var input=new JTextField("Preserved");tests.add(input);
                editor.terminals.panel("Tests",tests);
                var docks=editor.terminals.docks;
                assertEquals(DockManager.Position.BOTTOM,docks.position(tests));
                var trailing=(Container)editor.terminals.getClientProperty("JTabbedPane.trailingComponent");
                var button=(JButton)java.util.Arrays.stream(trailing.getComponents())
                        .filter(c->c instanceof JButton b&&"Dock".equals(b.getText())).findFirst().orElseThrow();
                assertTrue(button.isEnabled());
                // Exercise the visible dock control rather than only programmatic placement.
                button.doClick();
                var path=MenuSelectionManager.defaultManager().getSelectedPath();
                var popup=(JPopupMenu)java.util.Arrays.stream(path).filter(m->m instanceof JPopupMenu).findFirst().orElseThrow();
                var left=(JMenuItem)popup.getComponent(0);
                assertEquals("Dock left",left.getText());
                left.doClick();popup.setVisible(false);
                assertEquals(DockManager.Position.LEFT,docks.position(tests));
                assertSame(tests,docks.group(DockManager.Position.LEFT).getSelectedComponent());
                assertTrue(SwingUtilities.isDescendingFrom(tests,editor.workspace));
                assertEquals("Preserved",input.getText());
                assertEquals(0,editor.terminals.getTabCount());
                var debug=new JPanel();
                editor.terminals.panel("Debug",debug);
                docks.move(debug,DockManager.Position.RIGHT);
                assertSame(debug,docks.group(DockManager.Position.RIGHT).getSelectedComponent());
                assertTrue(SwingUtilities.isDescendingFrom(debug,editor.workspace));
                editor.terminals.apply(editor.config.theme);
                assertEquals(DockManager.Position.LEFT,docks.position(tests));
                docks.move(tests,DockManager.Position.BOTTOM);
                assertSame(tests,editor.terminals.getSelectedComponent());
                docks.move(tests,DockManager.Position.RIGHT);
                assertSame(tests,docks.group(DockManager.Position.RIGHT).getSelectedComponent());
                assertEquals("Preserved",input.getText());
                editor.terminals.removeTool("Debug");
                assertNull(docks.position(debug));assertTrue(editor.terminals.hasToolTabs());
                editor.terminals.closeAll();
                assertNull(docks.position(tests));assertFalse(editor.terminals.hasToolTabs());
            }finally {editor.dispose();}
            var restart=new Editor(new String[0]);
            try{
                restart.setSize(1100,760);restart.setVisible(true);
                var panel=new JPanel();
                restart.terminals.panel("Tests",panel);
                assertEquals(DockManager.Position.RIGHT,restart.terminals.docks.position(panel));
                assertTrue(SwingUtilities.isDescendingFrom(panel,restart.workspace));
            }finally{restart.dispose();}
            return null;
        });
    }

    @Test void pendingRunCanBeStoppedBeforeCompletionAndRetried(@TempDir Path project)throws Exception {
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless());
        Path source=Files.writeString(project.resolve("Pending.java"),"""
                class Pending {
                    public static void main(String[] args)throws Exception{
                        if(args[0].equals("cancel"))Thread.sleep(1500);
                        java.nio.file.Files.writeString(java.nio.file.Path.of(args[0]+".txt"),"ok");
                    }
                }
                """);
        String javaExec=ch.framedev.config.JdkHomes.javaExecutable(Path.of(System.getProperty("java.home"))).toString();
        Editor editor=edt(()->{var frame=new Editor(new String[0]);frame.setVisible(true);return frame;});
        try {
            edt(()->{
                // SwingWorker.done cannot have run during this EDT invocation.
                editor.terminals.execute(project,"Pending run",List.of(javaExec,source.toString(),"cancel"),Map.of());
                assertTrue(editor.terminals.automaticRunBusy());
                assertTrue(editor.terminals.hasActiveRuns(),"A pending native launch counts as active");
                assertTrue(editor.actions.get("stopRun").isEnabled(),"Stop must be available immediately");
                editor.actions.get("stopRun").actionPerformed(null);
                assertFalse(editor.actions.get("stopRun").isEnabled(),"Stop remains disabled during cleanup");
                assertTrue(editor.terminals.automaticRunBusy(),"Do not release Run before pending cleanup");
                return null;
            });
            long end=System.nanoTime()+java.util.concurrent.TimeUnit.SECONDS.toNanos(20);
            while(System.nanoTime()<end&&edt(()->editor.terminals.automaticRunBusy()))Thread.sleep(50);
            assertFalse(edt(()->editor.terminals.automaticRunBusy()),"Cancelled startup did not release Run");
            assertFalse(Files.exists(project.resolve("cancel.txt")));
            edt(()->{editor.terminals.execute(project,"Retry run",List.of(javaExec,source.toString(),"retry"),Map.of());return null;});
            end=System.nanoTime()+java.util.concurrent.TimeUnit.SECONDS.toNanos(30);
            while(System.nanoTime()<end&&(!Files.isRegularFile(project.resolve("retry.txt"))||edt(()->editor.terminals.automaticRunBusy())))Thread.sleep(50);
            assertEquals("ok",Files.readString(project.resolve("retry.txt")));
            assertFalse(edt(()->editor.terminals.automaticRunBusy()));
            assertFalse(Files.exists(project.resolve("cancel.txt")),"Cancelled launch must not finish in the background");
        }finally{edt(()->{editor.dispose();return null;});}
    }

    @Test void stoppingTerminalTerminatesOwnedChildAndParent(@TempDir Path project)throws Exception {
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless());
        Path source=Files.writeString(project.resolve("Tree.java"),"""
                class Tree {
                    public static void main(String[] args)throws Exception{
                        if(args.length==0){Thread.sleep(60000);return;}
                        var child=new ProcessBuilder(args[0],args[1]).inheritIO().start();
                        java.nio.file.Files.writeString(java.nio.file.Path.of("pids.txt"),ProcessHandle.current().pid()+" "+child.pid());
                        Thread.sleep(60000);
                    }
                }
                """);
        String javaExec=ch.framedev.config.JdkHomes.javaExecutable(Path.of(System.getProperty("java.home"))).toString();
        Editor editor=edt(()->{
            var frame=new Editor(new String[0]);frame.setVisible(true);
            frame.terminals.execute(project,"Owned process tree",List.of(javaExec,source.toString(),javaExec,source.toString()),Map.of());
            return frame;
        });
        List<ProcessHandle> processes=List.of();
        try{
            Path pids=project.resolve("pids.txt");
            long end=System.nanoTime()+java.util.concurrent.TimeUnit.SECONDS.toNanos(30);
            while(System.nanoTime()<end&&(!Files.isRegularFile(pids)||Files.readString(pids).strip().split(" ").length!=2))Thread.sleep(50);
            processes=java.util.Arrays.stream(Files.readString(pids).strip().split(" "))
                    .mapToLong(Long::parseLong).mapToObj(pid->ProcessHandle.of(pid).orElseThrow()).toList();
            assertEquals(2,processes.size());assertTrue(processes.stream().allMatch(ProcessHandle::isAlive));
            edt(()->{assertTrue(editor.actions.get("stopRun").isEnabled());editor.actions.get("stopRun").actionPerformed(null);return null;});
            end=System.nanoTime()+java.util.concurrent.TimeUnit.SECONDS.toNanos(20);
            while(System.nanoTime()<end&&(edt(()->editor.terminals.automaticRunBusy())||processes.stream().anyMatch(ProcessHandle::isAlive)))Thread.sleep(50);
            assertFalse(edt(()->editor.terminals.automaticRunBusy()),"Run must be released after the owned tree stops");
            assertFalse(processes.stream().anyMatch(ProcessHandle::isAlive),"Owned subprocesses must actually exit");
        }finally{
            edt(()->{editor.dispose();return null;});
            for(var process:processes)if(process.isAlive())process.destroyForcibly();
        }
    }

    @Test void stagedRunnerPlansReleasedAfterRunCancelRejectionAndStartFailure(@TempDir Path project)throws Exception {
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless());
        String javaExec=ch.framedev.config.JdkHomes.javaExecutable(Path.of(System.getProperty("java.home"))).toString();
        var plan=new ch.framedev.extensions.ProjectRunner.Plan(List.of(new ch.framedev.extensions.ProjectRunner.Command(project,List.of(javaExec,"-version"),Map.of())));
        Path cancelled=RunnerProcess.stage(plan),rejected=RunnerProcess.stage(plan),failed=RunnerProcess.stage(plan),success=RunnerProcess.stage(plan);
        Editor editor=edt(()->{var frame=new Editor(new String[0]);frame.setVisible(true);return frame;});
        try{
            edt(()->{
                editor.terminals.executeRunner(project,"Pending staged runner",cancelled,Map.of(),null);
                assertTrue(editor.terminals.automaticRunBusy());
                editor.terminals.executeRunner(project,"Rejected staged runner",rejected,Map.of(),null);
                editor.actions.get("stopRun").actionPerformed(null);
                return null;
            });
            long end=System.nanoTime()+java.util.concurrent.TimeUnit.SECONDS.toNanos(30);
            while(System.nanoTime()<end&&(Files.exists(cancelled)||Files.exists(rejected)||edt(()->editor.terminals.automaticRunBusy())))Thread.sleep(50);
            assertFalse(Files.exists(cancelled),"Pending cancellation must release stage");
            assertFalse(Files.exists(rejected),"Busy-launch rejection must release stage");
            assertFalse(edt(()->editor.terminals.automaticRunBusy()));

            edt(()->{editor.terminals.executeRunner(project.resolve("missing-directory"),"Startup failure",failed,Map.of(),null);return null;});
            end=System.nanoTime()+java.util.concurrent.TimeUnit.SECONDS.toNanos(30);
            while(System.nanoTime()<end&&(Files.exists(failed)||edt(()->editor.terminals.automaticRunBusy())))Thread.sleep(50);
            assertFalse(Files.exists(failed),"Native startup failure must release stage");
            assertFalse(edt(()->editor.terminals.automaticRunBusy()));
            assertTrue(edt(()->editor.notifications.history().stream().anyMatch(n->n.error()&&n.title().equals("Cannot run command")&&n.message().equals(RecoveryMessage.Kind.MISSING_FILE.message))),"Startup failure must notify with the actionable, sanitized working-directory error");

            edt(()->{editor.terminals.executeRunner(project,"Successful staged runner",success,Map.of(),null);return null;});
            end=System.nanoTime()+java.util.concurrent.TimeUnit.SECONDS.toNanos(30);
            while(System.nanoTime()<end&&(Files.exists(success)||edt(()->editor.terminals.automaticRunBusy())))Thread.sleep(50);
            assertFalse(Files.exists(success),"Successful launch must consume stage");
            assertFalse(edt(()->editor.terminals.automaticRunBusy()));
            assertTrue(edt(()->editor.terminals.getTabCount()>0&&editor.terminals.getTitleAt(0).endsWith("exit 0")));
        }finally{
            edt(()->{editor.dispose();return null;});
            for(Path stage:List.of(cancelled,rejected,failed,success))RunnerProcess.discard(stage);
        }
    }

    @Test void movingToolsDoesNotStopRunningTerminal(@TempDir Path project)throws Exception {
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless());
        Path source=Files.writeString(project.resolve("Wait.java"),"class Wait {public static void main(String[] args)throws Exception{Thread.sleep(60000);}}");
        Editor editor=edt(()->{
            var frame=new Editor(new String[0]);frame.setVisible(true);
            frame.terminals.execute(project,"Dock process test",List.of("java",source.toString()),Map.of());
            return frame;
        });
        try {
            long deadline=System.nanoTime()+java.util.concurrent.TimeUnit.SECONDS.toNanos(20);
            while(System.nanoTime()<deadline&&!edt(()->editor.terminals.hasActiveRuns()))Thread.sleep(150);
            assertTrue(edt(()->editor.terminals.hasActiveRuns()));
            edt(()->{
                var terminal=editor.terminals.getSelectedComponent();
                var panel=new JPanel();
                editor.terminals.panel("Process inspection",panel);
                editor.terminals.docks.move(panel,DockManager.Position.LEFT);
                assertTrue(editor.terminals.hasActiveRuns());
                assertTrue(editor.terminals.indexOfComponent(terminal)>=0);
                editor.terminals.docks.move(panel,DockManager.Position.RIGHT);
                assertTrue(editor.terminals.hasActiveRuns());
                editor.terminals.setSelectedComponent(terminal);
                assertTrue(editor.actions.get("stopRun").isEnabled());
                editor.terminals.stopSelected();
                return null;
            });
            deadline=System.nanoTime()+java.util.concurrent.TimeUnit.SECONDS.toNanos(15);
            while(System.nanoTime()<deadline&&edt(()->editor.terminals.hasActiveRuns()))Thread.sleep(150);
            assertFalse(edt(()->editor.terminals.hasActiveRuns()));
        }finally {edt(()->{editor.dispose();return null;});}
    }
    @Test void dragDropUsesVisibleSideZonesAndStructureCanReturnToExplorer()throws Exception {
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless());
        edt(()->{
            var editor=new Editor(new String[0]);
            try {
                editor.setSize(1200,820);editor.setVisible(true);
                var panel=new JPanel(new BorderLayout());
                panel.add(new JTextField("Retained state"));
                editor.terminals.panel("Drag tests",panel);
                var manager=editor.terminals.docks;
                editor.validate();
                drag(editor,manager.group(DockManager.Position.BOTTOM),panel,DockManager.Position.LEFT);
                assertEquals(DockManager.Position.LEFT,manager.position(panel));
                editor.validate();
                drag(editor,manager.group(DockManager.Position.LEFT),panel,DockManager.Position.RIGHT);
                assertEquals(DockManager.Position.RIGHT,manager.position(panel));
                editor.validate();
                drag(editor,manager.group(DockManager.Position.RIGHT),panel,DockManager.Position.BOTTOM);
                assertEquals(DockManager.Position.BOTTOM,manager.position(panel));
                assertSame(panel,editor.terminals.getSelectedComponent());

                editor.navigation.toggleStructure();
                var structure=editor.navigation.structurePanel();
                assertNull(manager.position(structure)); // default keeps original explorer structure section
                var dock=findDock(structure);
                assertNotNull(dock);
                dock.doClick();
                var popup=selectedMenu();
                java.util.Arrays.stream(popup.getComponents()).filter(c->c instanceof JMenuItem item&&"Dock right".equals(item.getText())).map(JMenuItem.class::cast).findFirst().orElseThrow().doClick();popup.setVisible(false);
                assertEquals(DockManager.Position.RIGHT,manager.position(structure));
                assertTrue(editor.navigation.structureVisible());
                assertTrue(SwingUtilities.isDescendingFrom(structure,editor.workspace));
                // The same OutlineView instance restores to its original Explorer location.
                dock.doClick();
                popup=selectedMenu();
                java.util.Arrays.stream(popup.getComponents()).filter(c->c instanceof JMenuItem item&&"Return to Explorer".equals(item.getText())).map(JMenuItem.class::cast).findFirst().orElseThrow().doClick();popup.setVisible(false);
                assertNull(manager.position(structure));
                assertTrue(editor.navigation.structureVisible());
                assertTrue(SwingUtilities.isDescendingFrom(structure,editor.workspace));
            }finally{editor.dispose();}
            return null;
        });
    }

    private static JButton findDock(Container parent){
        for(Component child:parent.getComponents()){
            if(child instanceof JButton b&&"Dock".equals(b.getText()))return b;
            if(child instanceof Container nested){var result=findDock(nested);if(result!=null)return result;}
        }
        return null;
    }

    private static JPopupMenu selectedMenu(){
        return (JPopupMenu)java.util.Arrays.stream(MenuSelectionManager.defaultManager().getSelectedPath())
                .filter(m->m instanceof JPopupMenu).findFirst().orElseThrow();
    }

    private static void drag(Editor editor,JTabbedPane pane,Component tool,DockManager.Position target){
        int index=pane.indexOfComponent(tool);
        assertTrue(index>=0);
        Rectangle tab=pane.getBoundsAt(index);
        Point from=new Point(tab.x+Math.max(1,Math.min(tab.width-2,tab.width/2)),tab.y+Math.max(1,tab.height/2));
        assertEquals(index,pane.indexAtLocation(from.x,from.y),"Tab is not laid out: "+pane.getSize()+" / "+tab);
        Dimension size=editor.workspace.getSize();
        assertTrue(size.width>0&&size.height>0);
        Point destination=switch(target){
            case LEFT->new Point(10,size.height/2);
            case RIGHT->new Point(size.width-10,size.height/2);
            case BOTTOM->new Point(size.width/2,size.height-10);
        };
        assertEquals(target,DockManager.dropPosition(destination,size));
        Point local=SwingUtilities.convertPoint(editor.workspace,destination,pane);
        long now=System.currentTimeMillis();
        pane.dispatchEvent(new java.awt.event.MouseEvent(pane,java.awt.event.MouseEvent.MOUSE_PRESSED,now,
                java.awt.event.InputEvent.BUTTON1_DOWN_MASK,from.x,from.y,1,false,java.awt.event.MouseEvent.BUTTON1));
        pane.dispatchEvent(new java.awt.event.MouseEvent(pane,java.awt.event.MouseEvent.MOUSE_DRAGGED,now+50,
                java.awt.event.InputEvent.BUTTON1_DOWN_MASK,local.x,local.y,0,false,java.awt.event.MouseEvent.NOBUTTON));
        var overlay=java.util.Arrays.stream(editor.getLayeredPane().getComponents())
                .filter(c->"toolDockDropOverlay".equals(c.getName())&&c.isVisible()).findFirst().orElseThrow();
        var preview=new java.awt.image.BufferedImage(overlay.getWidth(),overlay.getHeight(),java.awt.image.BufferedImage.TYPE_INT_ARGB);
        var graphics=preview.createGraphics();try{overlay.paint(graphics);}finally{graphics.dispose();}
        assertTrue((preview.getRGB(12,size.height/2)>>>24)>0,"No visible side drop preview");
        pane.dispatchEvent(new java.awt.event.MouseEvent(pane,java.awt.event.MouseEvent.MOUSE_RELEASED,now+100,0,
                local.x,local.y,1,false,java.awt.event.MouseEvent.BUTTON1));
        assertFalse(java.util.Arrays.stream(editor.getLayeredPane().getComponents())
                .anyMatch(c->"toolDockDropOverlay".equals(c.getName())));
    }

    @Test void zoneHitTestsRejectCenterAndOutside(){
        var size=new Dimension(1000,600);
        assertEquals(DockManager.Position.LEFT,DockManager.dropPosition(new Point(1,100),size));
        assertEquals(DockManager.Position.RIGHT,DockManager.dropPosition(new Point(999,100),size));
        assertEquals(DockManager.Position.BOTTOM,DockManager.dropPosition(new Point(500,599),size));
        assertNull(DockManager.dropPosition(new Point(500,300),size));
        assertNull(DockManager.dropPosition(new Point(-1,100),size));
        assertNull(DockManager.dropPosition(new Point(1000,100),size));
    }
    @Test void explorerAndToolsShareSidebarAndRecallResizedWidth()throws Exception {
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless());
        var tool=new JPanel();
        Editor editor=edt(()->{
            var frame=new Editor(new String[0]);frame.setSize(1250,800);frame.setVisible(true);
            frame.visible=true;frame.layoutPanels();
            frame.terminals.panel("Same-side fixture",tool);
            frame.terminals.docks.move(tool,DockManager.Position.LEFT);
            return frame;
        });
        try{
            edt(()->{
                editor.validate();
                var left=editor.terminals.docks.group(DockManager.Position.LEFT);
                assertEquals("Explorer",left.getTitleAt(0));
                assertEquals(2,left.getTabCount());
                assertSame(tool,left.getSelectedComponent());
                assertFalse(editor.explorer.isShowing());
                assertTrue(SwingUtilities.isDescendingFrom(editor.explorer,left));
                assertTrue(left.getParent() instanceof JSplitPane);
                ((JSplitPane)left.getParent()).setDividerLocation(335);
                editor.validate();
                return null;
            });
            edt(()->{
                var left=editor.terminals.docks.group(DockManager.Position.LEFT);
                int width=((JSplitPane)left.getParent()).getDividerLocation();
                assertEquals(335,width);
                editor.actions.get("explorer").actionPerformed(null);editor.validate();
                assertEquals("Explorer",left.getTitleAt(left.getSelectedIndex()));
                assertSame(left.getComponentAt(1),tool);
                assertTrue(editor.explorer.isShowing());
                assertEquals(width,((JSplitPane)left.getParent()).getDividerLocation());
                editor.actions.get("explorer").actionPerformed(null);editor.validate();
                assertFalse(left.isShowing(),"Second Explorer click collapses that sidebar");
                assertTrue(editor.terminals.docks.contains(tool));
                editor.terminals.panel("Same-side fixture",tool);editor.validate();
                assertTrue(left.isShowing());
                assertSame(tool,left.getSelectedComponent());
                assertEquals(width,((JSplitPane)left.getParent()).getDividerLocation());
                return null;
            });
        }finally {edt(()->{editor.dispose();return null;});}
        var prefs=Yaml.read(Yaml.HOME.resolve("tool-docks.yml"));
        assertEquals(335,prefs.data().get("__frame_left_width"));
        edt(()->{
            var restart=new Editor(new String[0]);
            try{
                restart.setSize(1250,800);restart.setVisible(true);
                var panel=new JPanel();restart.terminals.panel("Same-side fixture",panel);restart.validate();
                var left=restart.terminals.docks.group(DockManager.Position.LEFT);
                assertSame(panel,left.getSelectedComponent());
                assertEquals(335,((JSplitPane)left.getParent()).getDividerLocation());
            }finally{restart.dispose();}return null;
        });
    }
    @Test void rerunsReuseFinishedTabsAndTerminalScrollbarsFollowTheme(@TempDir Path project) throws Exception {
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless());
        Path source = Files.writeString(project.resolve("Output.java"), """
                class Output { public static void main(String[] args) {
                    for (int i = 0; i < 140; i++) System.out.println(args[0] + "-" + i);
                } }
                """);
        Editor editor = edt(() -> {
            var frame = new Editor(new String[0]);
            frame.setSize(1050, 760);
            frame.setVisible(true);
            return frame;
        });
        try {
            for (String title : List.of("Maven · Test First", "Maven · Test Second",
                    "Run · First", "Run · Second")) {
                edt(() -> {
                    editor.terminals.execute(project, title, List.of("java", source.toString(),
                            title.endsWith("First") ? "FIRST" : "SECOND"), Map.of());
                    return null;
                });
                long deadline = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(30);
                while (System.nanoTime() < deadline && !edt(() ->
                        editor.terminals.getSelectedComponent() instanceof com.jediterm.terminal.ui.JediTermWidget widget
                                && editor.terminals.getTitleAt(editor.terminals.getSelectedIndex()).endsWith("exit 0")
                                && widget.getTerminalTextBuffer().getScreenLines().contains(
                                        (title.endsWith("First") ? "FIRST" : "SECOND") + "-139"))) Thread.sleep(60);
                edt(() -> {
                    assertEquals(1, editor.terminals.getTabCount(),
                            "automatic Run and Test must share the existing finished console");
                    var widget = (com.jediterm.terminal.ui.JediTermWidget) editor.terminals.getSelectedComponent();
                    assertTrue(editor.terminals.getTitleAt(editor.terminals.getSelectedIndex()).endsWith("exit 0"));
                    assertTrue(widget.getTerminalTextBuffer().getScreenLines().contains(
                            (title.endsWith("First") ? "FIRST" : "SECOND") + "-139"));
                    assertTrue(widget.getTerminalTextBuffer().getHistoryLinesCount() > 0);
                    JScrollBar bar = findScrollbar(widget);
                    assertNotNull(bar);
                    assertInstanceOf(com.formdev.flatlaf.ui.FlatScrollBarUI.class, bar.getUI());
                    var model = bar.getModel();
                    for (String themeName : List.of("Light", "Shades of Purple")) {
                        var theme = editor.config.themes.values().stream()
                                .filter(t -> t.name().equalsIgnoreCase(themeName)).findFirst().orElseThrow();
                        editor.apply(theme);
                        assertSame(widget, editor.terminals.getSelectedComponent());
                        assertSame(model, bar.getModel(), "theme switch cannot replace terminal scrollback");
                        assertInstanceOf(com.formdev.flatlaf.ui.FlatScrollBarUI.class, bar.getUI());
                        assertTrue(widget.getTerminalTextBuffer().getHistoryLinesCount() > 0);
                        assertEquals(theme.color("sidebar"), UIManager.getColor("ScrollBar.track"));
                    }
                    return null;
                });
            }
        } finally { edt(() -> { editor.dispose(); return null; }); }
    }

    private static JScrollBar findScrollbar(Container parent) {
        for (Component child : parent.getComponents()) {
            if (child instanceof JScrollBar bar) return bar;
            if (child instanceof Container nested) {
                JScrollBar found = findScrollbar(nested);
                if (found != null) return found;
            }
        }
        return null;
    }
}
