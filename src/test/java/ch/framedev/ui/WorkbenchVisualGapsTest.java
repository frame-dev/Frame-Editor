package ch.framedev.ui;

import ch.framedev.config.InterfaceScale;
import ch.framedev.config.Yaml;
import ch.framedev.extensions.ProjectRunner;
import ch.framedev.theme.Theme;
import ch.framedev.theme.ThemePalette;
import javax.swing.*;
import javax.swing.table.DefaultTableModel;
import javax.swing.text.JTextComponent;
import java.awt.*;
import java.awt.image.BufferedImage;
import java.nio.file.*;
import java.util.*;
import java.util.List;
import java.util.concurrent.*;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class WorkbenchVisualGapsTest {
    @TempDir static Path home;
    @BeforeAll static void isolated()throws Exception{
        System.setProperty("user.home",home.toString());
        assertTrue(Yaml.HOME.toAbsolutePath().normalize().startsWith(home.toAbsolutePath().normalize()),"Never use a production profile");
        Yaml.install();Path p=Yaml.HOME.resolve("settings.yml");var settings=Yaml.read(p);
        settings.data().put("languageServers",false);settings.data().put("autoUpdateLanguageServers",false);
        settings.data().put("autoUpdateExtensions",false);settings.data().put("restoreSession",false);
        settings.data().put(InterfaceScale.KEY,125);Files.writeString(p,settings.dump());InterfaceScale.initialize();
        // Local executable and deliberately missing executable only; no provisioning/network.
        var servers=Yaml.read(Yaml.HOME.resolve("servers.yml"));
        String java=Path.of(System.getProperty("java.home"),"bin",System.getProperty("os.name").startsWith("Windows")?"java.exe":"java").toString();
        servers.data().put("java",List.of(java));servers.data().put("xml",List.of(home.resolve("missing-fixture-server").toString()));servers.save(Yaml.HOME.resolve("servers.yml"));
    }
    static Theme theme(String name)throws Exception{
        try(var in=Yaml.openResource("themes/"+name+".yml")){return new Theme(Yaml.parse(new String(in.readAllBytes(),java.nio.charset.StandardCharsets.UTF_8)));}
    }
    @Test void offscreenPopulatedToolsAndThemeServerDialogsAt125Percent()throws Exception{
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless());
        assertEquals(125,InterfaceScale.activePercent());
        Path project=Files.createDirectories(home.resolve("project"));
        Path source=Files.writeString(project.resolve("Sample.java"),"class Sample { int value=7; }\n");
        var ref=new java.util.concurrent.atomic.AtomicReference<Editor>();
        try{
            edt(()->{
                var e=new Editor(new String[0]);ref.set(e);
                e.setAutoRequestFocus(false);e.setFocusableWindowState(false);e.setSize(1450,900);e.addNotify();e.validate();assertFalse(e.isShowing());
                e.folder(project);e.open(source);e.validate();
                var stackModel=modelField(e.debugger,"stackModel",Debugger.FrameView.class);
                stackModel.addElement(new Debugger.FrameView("Sample.run()","Sample.java",null,1,List.of(
                        new Debugger.VariableView("value","int","7"),new Debugger.VariableView("message","String","fixture response"),
                        new Debugger.VariableView("items","String[]","3 elements"))));
                stackModel.addElement(new Debugger.FrameView("Sample.main()","Sample.java",null,3,List.of()));
                var points=modelField(e.debugger,"pointModel",Debugger.Breakpoint.class);points.addElement(new Debugger.Breakpoint(source,1));
                var watches=watchesField(e.debugger);watches.add("value");watches.add("message");
                var stack=field(e.debugger,"stack",JList.class);stack.setSelectedIndex(0);
                field(e.debugger,"sessionStatus",JLabel.class).setText("Paused – synthetic snapshot (no process)");
                field(e.debugger,"output",JTextArea.class).setText("Synthetic debugger console\nPaused at Sample.java:1\n");
                var variables=field(e.debugger,"variablesModel",DefaultTableModel.class);
                assertEquals(3,variables.getRowCount());assertEquals(2,field(e.debugger,"watchModel",DefaultTableModel.class).getRowCount());
                e.terminals.panel("Debug",field(e.debugger,"panel",JPanel.class));
                var diagnostics=modelField(e.projectRunners,"diagnostics",ProjectRunner.Diagnostic.class);
                diagnostics.addElement(new ProjectRunner.Diagnostic(source,1,10,ProjectRunner.Severity.ERROR,"Fixture compiler error"));
                diagnostics.addElement(new ProjectRunner.Diagnostic(source,1,20,ProjectRunner.Severity.WARNING,"Fixture warning"));
                diagnostics.addElement(new ProjectRunner.Diagnostic(source,1,1,ProjectRunner.Severity.INFO,"Fixture informational diagnostic"));
                e.terminals.panel("Runner diagnostics",field(e.projectRunners,"diagnosticPanel",JScrollPane.class));
                return null;
            });
            for(String name:List.of("Light","ShadesOfPurple","Nord")){
                Theme t=theme(name);
                edt(()->{var e=ref.get();e.config.theme=t;e.apply(t);return null;});
                edt(()->{
                    var e=ref.get();assertFalse(e.isShowing());
                    var debug=field(e.debugger,"panel",JPanel.class);var diagnostics=field(e.projectRunners,"diagnosticPanel",JScrollPane.class);
                    e.terminals.docks.move(debug,DockManager.Position.BOTTOM);e.validate();
                    inspect(debug,name+"/debug");capture(debug,name+"-Debug-Populated");
                    var table=field(e.debugger,"variables",JTable.class);assertEquals(3,table.getRowCount());
                    table.setRowSelectionInterval(0,0);contrast(table.getSelectionForeground(),table.getSelectionBackground(),name+" debugger selection");
                    var tabs=field(e.debugger,"variableTabs",JTabbedPane.class);
                    if(tabs.getTabCount()>1){tabs.setSelectedIndex(1);e.validate();capture(debug,name+"-Debug-Watches");tabs.setSelectedIndex(0);}
                    e.terminals.docks.move(diagnostics,DockManager.Position.LEFT);e.validate();inspect(diagnostics,name+"/diagnostics");
                    var list=field(e.projectRunners,"diagnosticList",JList.class);assertEquals(3,list.getModel().getSize());
                    list.setSelectedIndex(1);contrast(list.getSelectionForeground(),list.getSelectionBackground(),name+" diagnostic selection");
                    capture(diagnostics,name+"-RunnerDiagnostics");
                    int before=Yaml.files("themes").size();var editor=new ThemeEditor(e);
                    try{
                        editor.setAutoRequestFocus(false);editor.setFocusableWindowState(false);editor.addNotify();editor.validate();assertFalse(editor.isShowing());
                        editor.name.setText("Fixture custom preview");assertEquals("Fixture custom preview",editor.value().name());
                        for(int i=0;i<editor.sections.getTabCount();i++){editor.sections.setSelectedIndex(i);editor.validate();inspect(editor.getContentPane(),name+"/ThemeEditor/"+i);capture(editor.getRootPane(),name+"-ThemeEditor-"+i);}
                    }finally{editor.dispose();}
                    assertEquals(before,Yaml.files("themes").size(),"Preview/cancel must not create a theme");
                    return null;
                });
                JDialog servers=edt(()->{
                    var e=ref.get();var d=ServerManager.createDialog(e,"java");assertNotNull(d);
                    d.setAutoRequestFocus(false);d.setFocusableWindowState(false);d.addNotify();d.validate();assertFalse(d.isShowing());return d;
                });
                try{
                    await(()->edt(()->{
                        JLabel status=OfficialExtensionBrowserTest.find(servers,JLabel.class,"languageServerStatus");
                        return status!=null&&status.getText().contains("Available");
                    }),"local Java executable status");
                    edt(()->{
                        var list=OfficialExtensionBrowserTest.find(servers,JList.class,"languageServerList");
                        assertNotNull(list);assertTrue(list.getModel().getSize()>=10);
                        inspect(servers.getContentPane(),name+"/LocalServerAvailable");capture(servers.getRootPane(),name+"-LspStatus-Available");
                        list.setSelectedValue("xml",true);return null;
                    });
                    await(()->edt(()->{
                        JLabel status=OfficialExtensionBrowserTest.find(servers,JLabel.class,"languageServerStatus");
                        return status!=null&&(status.getText().contains("unavailable")||status.getText().contains("Install and enable"));
                    }),"missing configured XML server status");
                    edt(()->{inspect(servers.getContentPane(),name+"/LocalServerUnavailable");capture(servers.getRootPane(),name+"-LspStatus-Missing");return null;});
                }finally{edt(()->{servers.dispose();return null;});}
            }
            System.out.println("OFFSCREEN 125%: populated debugger variables/watch rows, fixture runner diagnostics, actual Theme Editor 3 pages, local available/missing LSP status in 3 palettes.");
        }finally{if(ref.get()!=null)edt(()->{ref.get().dispose();return null;});}
    }
    @Test void detachedAndLiveThemeRefreshRetainActualNavigationBindings()throws Exception{
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless());
        Path project=Files.createDirectories(home.resolve("navigation"));
        var count=new java.util.concurrent.atomic.AtomicInteger();
        var editorRef=new java.util.concurrent.atomic.AtomicReference<Editor>();
        try{
            edt(()->{
                UIManager.setLookAndFeel(UIManager.getCrossPlatformLookAndFeelClassName());
                // Deterministically model the native delegate behavior that
                // replaces the local maps rather than only its UI parents.
                @SuppressWarnings("serial") // Test widget is never persisted.
                class ResetList extends JList<String>{
                    boolean reset;
                    @Override public void updateUI(){
                        super.updateUI();
                        if(reset){setActionMap(new ActionMap());setInputMap(WHEN_FOCUSED,new InputMap());}
                    }
                }
                var simulated=new ResetList();simulated.getInputMap().put(KeyStroke.getKeyStroke("ENTER"),"custom");
                simulated.getActionMap().put("custom",new AbstractAction(){public void actionPerformed(java.awt.event.ActionEvent e){count.incrementAndGet();}});
                simulated.reset=true;Theme theme=theme("Light");theme.install();theme.paintToolPanel(simulated);
                assertEquals("custom",simulated.getInputMap().get(KeyStroke.getKeyStroke("ENTER")));
                simulated.getActionMap().get("custom").actionPerformed(null);assertEquals(1,count.get());
                Theme.refreshToolTree(simulated);simulated.getActionMap().get("custom").actionPerformed(null);assertEquals(2,count.get());
                var editor=new Editor(new String[0]);editorRef.set(editor);editor.setAutoRequestFocus(false);editor.setFocusableWindowState(false);
                editor.setSize(900,700);editor.addNotify();editor.validate();assertFalse(editor.isShowing());editor.folder(project);
                var picker=new WorkspaceSymbols(editor,project);
                JDialog dialog=field(picker,"dialog",JDialog.class);var results=listField(picker,"results",ProjectTools.Item.class);
                dialog.setAutoRequestFocus(false);dialog.setFocusableWindowState(false);dialog.addNotify();dialog.validate();assertFalse(dialog.isShowing());
                try{
                    results.setListData(new ProjectTools.Item[]{new ProjectTools.Item("Actual workspace symbol",()->count.incrementAndGet())});results.setSelectedIndex(0);
                    for(String name:List.of("ShadesOfPurple","Light","Nord")){
                        var t=theme(name);editor.config.theme=t;editor.apply(t);t.paintToolPanel(dialog.getContentPane());
                        assertEquals("choose",results.getInputMap().get(KeyStroke.getKeyStroke("ENTER")),name);
                        Action action=results.getActionMap().get("choose");assertNotNull(action,name+" actual symbol picker action");
                        action.actionPerformed(null);
                    }
                    assertEquals(5,count.get());
                }finally{dialog.dispose();}
                return null;
            });
        }finally{if(editorRef.get()!=null)edt(()->{editorRef.get().dispose();return null;});}
    }
    private static <T>T field(Object target,String name,Class<T> type)throws Exception{
        var field=target.getClass().getDeclaredField(name);field.setAccessible(true);return type.cast(field.get(target));
    }
    // Reflective fixture access checks existing element types before making the generic cast.
    @SuppressWarnings("unchecked")
    private static <T>DefaultListModel<T> modelField(Object target,String name,Class<T> element)throws Exception{
        DefaultListModel<?> model=field(target,name,DefaultListModel.class);
        for(int i=0;i<model.getSize();i++)assertTrue(element.isInstance(model.get(i)));
        return (DefaultListModel<T>)model;
    }
    @SuppressWarnings("unchecked")
    private static Set<String> watchesField(Debugger debugger)throws Exception{
        Set<?> watches=field(debugger,"watches",Set.class);
        assertTrue(watches.stream().allMatch(String.class::isInstance));
        return (Set<String>)watches;
    }
    @SuppressWarnings("unchecked")
    private static <T>JList<T> listField(Object target,String name,Class<T> element)throws Exception{
        JList<?> list=field(target,name,JList.class);
        for(int i=0;i<list.getModel().getSize();i++)assertTrue(element.isInstance(list.getModel().getElementAt(i)));
        return (JList<T>)list;
    }
    private static void inspect(Component c,String context){
        if(!c.isVisible())return;
        if(c instanceof AbstractButton&&(c.getParent() instanceof JScrollBar||c.getParent() instanceof JComboBox<?>||c.getParent() instanceof JSpinner))return;
        if(c.isEnabled()&&(c instanceof JButton b&&b.getText()!=null&&!b.getText().isBlank()||c instanceof JComboBox<?>||c instanceof JTextComponent)
                &&c.getForeground()!=null&&c.getBackground()!=null)contrast(c.getForeground(),c.getBackground(),context+" "+c.getClass().getSimpleName());
        if(c instanceof JList<?> list)contrast(list.getSelectionForeground(),list.getSelectionBackground(),context+" selected list");
        if(c instanceof JTable table)contrast(table.getSelectionForeground(),table.getSelectionBackground(),context+" selected table");
        if(c instanceof Container p)for(Component child:p.getComponents())inspect(child,context);
    }
    private static void contrast(Color fg,Color bg,String label){assertTrue(ThemePalette.contrast(fg,bg)>=4.5,()->label+" "+fg+" / "+bg);}
    private static void capture(Component c,String name)throws Exception{
        String directory=System.getProperty("frame.palette.snapshots","");if(directory.isBlank()||c.getWidth()<=0||c.getHeight()<=0)return;
        Path out=Path.of(directory);Files.createDirectories(out);
        BufferedImage image=new BufferedImage(c.getWidth(),c.getHeight(),BufferedImage.TYPE_INT_RGB);Graphics2D g=image.createGraphics();try{c.printAll(g);}finally{g.dispose();}
        ImageIO.write(image,"png",out.resolve(name+".png").toFile());
    }
    private static <T>T edt(Callable<T> task)throws Exception{FutureTask<T> f=new FutureTask<>(task);SwingUtilities.invokeAndWait(f);return f.get();}
    private static void await(Callable<Boolean> condition,String label)throws Exception{
        long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(5);while(!condition.call()){if(System.nanoTime()>deadline)fail("Timed out: "+label);Thread.sleep(30);}
    }
}