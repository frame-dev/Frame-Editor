package ch.framedev.ui;

import ch.framedev.config.Yaml;
import ch.framedev.theme.Theme;
import ch.framedev.theme.ThemePalette;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.io.TempDir;
import javax.swing.*;
import javax.swing.text.JTextComponent;
import java.awt.*;
import java.awt.image.BufferedImage;
import java.nio.file.*;
import java.util.*;
import java.util.List;
import java.util.concurrent.*;
import javax.imageio.ImageIO;
import static org.junit.jupiter.api.Assertions.*;

class WorkbenchPaletteTest {
    @TempDir static Path fixtureHome;
    private static String originalHome;
    @BeforeAll static void isolateProfile()throws Exception{
        // Yaml.HOME is a static final path. Set the property before ANY test
        // references Yaml, including pure theme resource parsing. Fail closed.
        originalHome=System.getProperty("user.home");
        System.setProperty("user.home",fixtureHome.toString());
        assertTrue(Yaml.HOME.toAbsolutePath().normalize().startsWith(fixtureHome.toAbsolutePath().normalize()),
                "Theme GUI fixture refuses to use an existing profile");
        Yaml.install();
        Path settings=Yaml.HOME.resolve("settings.yml");
        var yaml=Yaml.read(settings);
        yaml.data().put("autoUpdateLanguageServers",false);
        yaml.data().put("languageServers",false);
        yaml.data().put("restoreSession",false);
        yaml.data().put("autoUpdateExtensions",false);
        Files.writeString(settings,yaml.dump());
    }
    @AfterAll static void restoreJvmHome(){if(originalHome!=null)System.setProperty("user.home",originalHome);}
    static final List<String> THEMES=List.of("Abyss","Aurora","Cobalt","Dark","Ember","Glacier","Light",
            "Midnight","Nord","Orchid","Parchment","Rosewater","ShadesOfPurple");
    static Theme theme(String name)throws Exception{
        try(var in=Yaml.openResource("themes/"+name+".yml")){
            return new Theme(Yaml.parse(new String(in.readAllBytes(),java.nio.charset.StandardCharsets.UTF_8)));
        }
    }
    @Test void actualControlsAndSemanticPaletteSwitchAcrossAllBundledThemes()throws Exception{
        SwingUtilities.invokeAndWait(()->{
            try{
                var panel=new JPanel(new FlowLayout());var button=new JButton("Action");
                var toolbar=DockStyle.tool("Toolbar","settings",true,()->{});
                var selected=new JToggleButton("Selected",true);
                var text=new JTextField("Input",10);var combo=new JComboBox<>(new String[]{"Choice","Other"});
                var label=new JLabel("Readable label");var list=new JList<>(new String[]{"Alpha","Beta"});
                list.setSelectedIndex(0);
                panel.add(button);panel.add(toolbar);panel.add(selected);panel.add(text);panel.add(combo);panel.add(label);panel.add(list);
                var separator=new JPanel();separator.setBorder(DockStyle.divider(1,0,0,0));separator.setSize(180,20);
                var explicit=new JPanel();explicit.setBackground(Color.MAGENTA);
                var syntax=new org.fife.ui.rsyntaxtextarea.RSyntaxTextArea();syntax.setBackground(Color.ORANGE);
                panel.add(explicit);panel.add(syntax);
                for(String name:THEMES){
                    var theme=theme(name);String original=theme.yaml().dump();theme.install();
                    SwingUtilities.updateComponentTreeUI(panel);theme.paintToolPanel(panel);
                    assertEquals(original,theme.yaml().dump(),"Theme YAML must never be mutated: "+name);
                    assertEquals(Color.MAGENTA,explicit.getBackground(),"Explicit extension panel surface preserved");
                    assertEquals(Color.ORANGE,syntax.getBackground(),"Syntax editor's palette is independent of chrome");
                    for(String kind:List.of("Label","Button","TextField","ComboBox","MenuItem","Table","Tree","List","ToolTip"))
                        contrast(UIManager.getColor(kind+".foreground"),UIManager.getColor(kind+".background"),name+" "+kind);
                    for(String kind:List.of("List","Table","Tree","TextField","MenuItem","ComboBox"))
                        contrast(UIManager.getColor(kind+".selectionForeground"),UIManager.getColor(kind+".selectionBackground"),name+" "+kind+" selection");
                    contrast(UIManager.getColor("Frame.muted"),ThemePalette.surface(),name+" muted");
                    contrast(UIManager.getColor("Frame.accentText"),ThemePalette.surface(),name+" accent text");
                    assertTrue(ThemePalette.contrast(UIManager.getColor("Component.focusColor"),ThemePalette.surface())>=3);
                    for(JComponent control:List.of(button,toolbar,text,combo,label)){
                        contrast(control.getForeground(),control.getBackground(),name+" "+control.getClass().getSimpleName());
                        assertTrue(control.getPreferredSize().height>0);
                    }
                    contrast(list.getSelectionForeground(),list.getSelectionBackground(),name+" actual selected list");
                    assertTrue(toolbar.isFocusable());
                    assertEquals("Toolbar",toolbar.getAccessibleContext().getAccessibleName());
                    assertButtonPaint(button,"Button",name);
                    assertButtonPaint(toolbar,"Toolbar",name);
                    var image=new BufferedImage(180,20,BufferedImage.TYPE_INT_RGB);var graphics=image.createGraphics();
                    try{separator.getBorder().paintBorder(separator,graphics,0,0,180,20);}finally{graphics.dispose();}
                    assertEquals(UIManager.getColor("Frame.border").getRGB(),image.getRGB(80,0),"Existing separator must follow live palette");
                }
            }catch(Exception ex){throw new AssertionError(ex);}
        });
    }
    static void assertButtonPaint(JButton button,String kind,String name){
        button.setSize(145,38);button.doLayout();
        int normal=pixel(button);
        button.getModel().setRollover(true);int hover=pixel(button);
        button.getModel().setArmed(true);button.getModel().setPressed(true);int pressed=pixel(button);
        button.getModel().setPressed(false);button.getModel().setArmed(false);button.getModel().setRollover(false);
        button.setEnabled(false);int disabled=pixel(button);button.setEnabled(true);
        assertNotEquals(normal,hover,name+" "+kind+" rendered hover");
        assertNotEquals(hover,pressed,name+" "+kind+" rendered pressed");
        assertNotEquals(pressed,disabled,name+" "+kind+" disabled");
    }
    static int pixel(JComponent component){
        var image=new BufferedImage(component.getWidth(),component.getHeight(),BufferedImage.TYPE_INT_RGB);
        Graphics2D g=image.createGraphics();try{g.setColor(ThemePalette.surface());g.fillRect(0,0,image.getWidth(),image.getHeight());component.paint(g);}finally{g.dispose();}
        return image.getRGB(image.getWidth()-18,image.getHeight()/2);
    }
    static void contrast(Color fg,Color bg,String message){
        assertNotNull(fg,message+" foreground");assertNotNull(bg,message+" background");
        assertTrue(ThemePalette.contrast(fg,bg)>=4.5,()->message+" "+fg+" / "+bg+" ratio "+ThemePalette.contrast(fg,bg));
    }
    @Test void actualWorkbenchToolsAndSettingsRemainReadableAfterPaletteSwitch(@TempDir Path home)throws Exception{
        org.junit.jupiter.api.Assumptions.assumeFalse(GraphicsEnvironment.isHeadless());
        Path project=Files.createDirectories(home.resolve("theme-fixture"));
        Path file=Files.writeString(project.resolve("Sample.java"),"class Sample { int value = 1; }\n");
        Files.writeString(project.resolve("build.gradle"),"plugins { id 'java' }\n");
        git(project,"init");git(project,"add","Sample.java");Files.writeString(file,"class Sample { int value = 2; }\n");
        var editorRef=new java.util.concurrent.atomic.AtomicReference<Editor>();
        try{
            edt(()->{
                var e=new Editor(new String[0]);editorRef.set(e);e.setVisible(true);
                e.setExtendedState(Frame.NORMAL);welcome(e,1116,731);welcome(e,500,350);welcome(e,1120,740);e.setSize(1280,810);
                e.folder(project);e.open(file);
                e.terminals.docks.pin("Structure",DockManager.Position.RIGHT);e.terminals.docks.pin("Git",DockManager.Position.LEFT);
                e.actions.get("structure").actionPerformed(null);
                e.actions.get("problems").actionPerformed(null);
                e.actions.get("testExplorer").actionPerformed(null);
                e.actions.get("git").actionPerformed(null);
                e.actions.get("notifications").actionPerformed(null);
                new JavaProjects(e).tasks();
                var field=Debugger.class.getDeclaredField("panel");field.setAccessible(true);
                e.terminals.panel("Debug",(Component)field.get(e.debugger));
                ReferenceResults.show(e,e.current(),List.of(new org.eclipse.lsp4j.Location(file.toUri().toString(),
                        new org.eclipse.lsp4j.Range(new org.eclipse.lsp4j.Position(0,6),new org.eclipse.lsp4j.Position(0,12)))),loc->{});
                // Real terminal widget and PTY in a synthetic directory; no user data or commands sent.
                e.terminals.open(project);
                return null;
            });
            Editor editor=editorRef.get();
            // Await asynchronous reference and shell components without doing work on the UI thread.
            long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(8);
            while(System.nanoTime()<deadline){
                boolean ready=edt(()->{var git=findTab(editor,"Git");var rows=git==null?null:OfficialExtensionBrowserTest.find(git,JList.class,"git-changes");return findTab(editor,"References")!=null&&rows!=null&&rows.getModel().getSize()>0;});
                if(ready)break;Thread.sleep(35);
            }
            edt(()->{var git=findTab(editor,"Git");assertNotNull(git);var rows=OfficialExtensionBrowserTest.find(git,JList.class,"git-changes");assertNotNull(rows);assertTrue(rows.getModel().getSize()>0,"Git fixture rows must finish loading before theme verification");rows.setSelectedIndex(0);return null;});
            var explicit=List.of("Problems","Structure","Tests","Git","Notifications","Gradle","Debug","References");
            for(String name:THEMES){
                Theme theme=theme(name);
                edt(()->{editor.config.theme=theme;editor.apply(theme);return null;});
                edt(()->{
                    assertEquals(theme.color("sidebar"),editor.explorer.getViewport().getBackground());
                    for(String title:explicit){
                        var tab=findTab(editor,title);assertNotNull(tab,title);
                        tab.setSelectedIndex(index(tab,title));editor.validate();
                        Component component=tab.getSelectedComponent();
                        inspect(component,name+"/"+title);
                        if(name.equals("Light")||name.equals("ShadesOfPurple"))capture(component,name+"-"+title);
                    }
                    assertTrue(editor.terminals.getTabCount()>0);
                    inspect(editor.getJMenuBar(),name+"/header");
                    JTabbedPane terminal=findTab(editor,"theme-fixture");assertNotNull(terminal,"Actual terminal session");terminal.setSelectedIndex(index(terminal,"theme-fixture"));editor.validate();inspect(terminal.getSelectedComponent(),name+"/terminal");
                    if(name.equals("Light")||name.equals("ShadesOfPurple")){
                        capture(editor.getRootPane(),name+"-Workbench");capture(terminal.getSelectedComponent(),name+"-Terminal");
                        var settings=new SettingsDialog(editor);inspectDialog(settings,name+"-Settings");
                        var profile=new ProfilePreferencesDialog(editor);inspectDialog(profile,name+"-ProfilePreferences");
                        showSearch(editor,project,name+"-Search");showOfficialBrowser(editor,home.resolve("official-fixture"),name+"-OfficialExtensions");
                    }
                    return null;
                });
            }
            System.out.println("THIRTEEN PALETTES, ACTUAL TOOL PANES: "+explicit+" plus Explorer/header/terminal; Settings categories, Profile Preferences tabs, project Search, and 20-row official Extension Browser in two themes.");
        }finally{if(editorRef.get()!=null)edt(()->{editorRef.get().dispose();return null;});}
    }
    static void welcome(Editor e,int width,int height)throws Exception{
        e.setSize(width,height);e.validate();var bar=e.getJMenuBar();bar.doLayout();
        for(Component item:bar.getComponents())if(item.isVisible())assertTrue(item.getX()+item.getWidth()<=bar.getWidth(),"Menu exceeds welcome width: "+item);
        JMenu help=null,more=null;
        for(int i=0;i<bar.getMenuCount();i++){JMenu menu=bar.getMenu(i);if(menu==null)continue;
            if(menu.getText().equals("Help"))help=menu;
            if(menu.getText().equals("More"))more=menu;
        }
        assertNotNull(help);assertTrue(help.isVisible()||more!=null&&more.isVisible(),"Help/Updates stay accessible");
        capture(e.getRootPane(),"Welcome-"+width);
    }
    static void git(Path project,String... args)throws Exception{
        var command=new ArrayList<String>();command.add("git");command.addAll(List.of(args));
        var process=new ProcessBuilder(command).directory(project.toFile()).redirectErrorStream(true).start();
        assertTrue(process.waitFor(10,TimeUnit.SECONDS),"Fixture git command timed out");
        assertEquals(0,process.exitValue(),new String(process.getInputStream().readAllBytes(),java.nio.charset.StandardCharsets.UTF_8));
    }
    static void showSearch(Editor editor,Path project,String title)throws Exception{
        var search=new WorkspaceSearchDialog(editor,project);search.show();
        try{editor.validate();inspect(search.component(),title);capture(search.component(),title);}
        finally{search.close();}
    }
    static void showOfficialBrowser(Editor editor,Path directory,String name)throws Exception{
        Files.createDirectories(directory);
        var ids=new java.util.TreeSet<String>();
        for(String file:OfficialExtensionUpdates.NAMES)ids.add(OfficialExtensionUpdates.identity(file));
        ids.addAll(List.of("frame-python-formatting","frame-codex","frame-copilot"));assertEquals(20,ids.size());
        var catalog=ids.stream().map(OfficialExtensionBrowserTest::entry).toList();
        var field=Editor.class.getDeclaredField("extensions");field.setAccessible(true);var host=(ExtensionHost)field.get(editor);
        var result=new CompletableFuture<Void>();
        var timer=new javax.swing.Timer(40,null);timer.addActionListener(event->{
            for(Window window:Window.getWindows())if(window instanceof JDialog d&&d.isShowing()&&d.getTitle().equals("Official Extension Browser")){
                var list=OfficialExtensionBrowserTest.find(d,JList.class,"officialExtensionList");
                if(list==null||list.getModel().getSize()!=20)return;
                try{for(int row=0;row<20;row++){list.setSelectedIndex(row);inspect(d.getContentPane(),name+" row "+row);}
                    list.setSelectedIndex(0);list.ensureIndexIsVisible(0);d.validate();capture(d.getRootPane(),name);result.complete(null);
                }catch(Throwable t){result.completeExceptionally(t);}finally{timer.stop();d.dispose();}
                return;
            }
        });
        var timeout=new javax.swing.Timer(5000,event->{if(!result.isDone()){result.completeExceptionally(new AssertionError("20-row official browser not ready"));for(Window w:Window.getWindows())if(w instanceof JDialog d&&d.getTitle().equals("Official Extension Browser"))d.dispose();}});
        timeout.setRepeats(false);timer.start();timeout.start();
        try{OfficialExtensionBrowser.show(editor,host,directory,()->{},()->catalog);result.get(1,TimeUnit.SECONDS);}
        finally{timer.stop();timeout.stop();}
    }

    static JTabbedPane findTab(Editor editor,String title){
        for(var p:DockManager.Position.values()){var tabs=editor.terminals.docks.group(p);if(index(tabs,title)>=0)return tabs;}return null;
    }
    static int index(JTabbedPane tabs,String title){
        for(int i=0;i<tabs.getTabCount();i++)if(tabs.getTitleAt(i).equals(title))return i;return -1;
    }
    static void inspect(Component component,String scope){
        if(!component.isVisible())return;
        if(component instanceof JButton b&&b.isEnabled()&&b.getText()!=null&&!b.getText().isBlank()&&b.getForeground()!=null){
            // LAF-owned standard surfaces are governed by the new shared palette; explicitly
            // colored feature-specific controls are checked against their own background.
            if(b.getBackground()!=null)contrast(b.getForeground(),b.getBackground(),scope+" button "+b.getText());
        }
        if(component instanceof JComboBox<?> combo&&combo.isEnabled())contrast(combo.getForeground(),combo.getBackground(),scope+" dropdown");
        if(component instanceof JList<?> list)contrast(list.getSelectionForeground(),list.getSelectionBackground(),scope+" list selected");
        if(component instanceof JTable table)contrast(table.getSelectionForeground(),table.getSelectionBackground(),scope+" table selected");
        if(component instanceof JTextComponent text&&!(text instanceof org.fife.ui.rsyntaxtextarea.RSyntaxTextArea)
                &&text.isEnabled()&&text.getBackground()!=null&&text.getForeground()!=null)
            contrast(text.getForeground(),text.getBackground(),scope+" text control");
        if(component instanceof Container parent)for(Component c:parent.getComponents())inspect(c,scope);
    }
    static void inspectDialog(JDialog dialog,String name)throws Exception{
        var failure=new java.util.concurrent.atomic.AtomicReference<Throwable>();
        javax.swing.Timer timer=new javax.swing.Timer(80,event->{((javax.swing.Timer)event.getSource()).stop();try{
            dialog.validate();inspect(dialog.getContentPane(),name);capture(dialog.getRootPane(),name);
            var categories=OfficialExtensionBrowserTest.find(dialog,JList.class,"settingsCategories");
            if(categories!=null)for(int i=0;i<categories.getModel().getSize();i++){categories.setSelectedIndex(i);dialog.validate();inspect(dialog.getContentPane(),name+"/"+categories.getSelectedValue());
                if(i==1||i==categories.getModel().getSize()-2)capture(dialog.getRootPane(),name+"-category-"+i); }
            var tabs=OfficialExtensionBrowserTest.find(dialog,JTabbedPane.class,"profilePreferenceTabs");
            if(tabs!=null)for(int i=0;i<tabs.getTabCount();i++){tabs.setSelectedIndex(i);dialog.validate();inspect(dialog.getContentPane(),name+"/"+tabs.getTitleAt(i));if(i>0)capture(dialog.getRootPane(),name+"-shortcuts");}
        }catch(Throwable t){failure.set(t);}finally{dialog.dispose();}});
        timer.setRepeats(false);timer.start();dialog.setVisible(true);timer.stop();
        if(failure.get()!=null)throw new AssertionError(failure.get());
    }
    static void capture(Component component,String name)throws Exception{
        String destination=System.getProperty("frame.palette.snapshots","");
        if(destination.isBlank()||component.getWidth()<=0||component.getHeight()<=0)return;
        var out=Path.of(destination);Files.createDirectories(out);
        var image=new BufferedImage(component.getWidth(),component.getHeight(),BufferedImage.TYPE_INT_RGB);
        var g=image.createGraphics();try{component.printAll(g);}finally{g.dispose();}
        ImageIO.write(image,"png",out.resolve(name+".png").toFile());
    }
    static <T>T edt(Callable<T> task)throws Exception{
        FutureTask<T> f=new FutureTask<>(task);SwingUtilities.invokeAndWait(f);return f.get();
    }
}