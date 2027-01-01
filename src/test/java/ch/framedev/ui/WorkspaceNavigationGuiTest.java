package ch.framedev.ui;

import ch.framedev.config.Yaml;
import ch.framedev.editor.CrashLspFixture;
import ch.framedev.editor.LanguageServers;
import org.eclipse.lsp4j.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import javax.swing.*;
import java.awt.*;
import java.nio.file.*;
import java.util.List;
import java.util.concurrent.*;
import static org.junit.jupiter.api.Assertions.*;

class WorkspaceNavigationGuiTest {
    @TempDir static Path home;
    @BeforeAll static void config()throws Exception{
        String old=System.getProperty("user.home");
        try{System.setProperty("user.home",home.toString());Yaml.install();Path settings=Yaml.HOME.resolve("settings.yml");
            Files.writeString(settings,Files.readString(settings).replace("autoUpdateLanguageServers: true","autoUpdateLanguageServers: false"));
        }finally{System.setProperty("user.home",old);}
    }
    @Test void actualWorkspaceSymbolsProblemsAndRecentLocations(@TempDir Path folder)throws Exception{
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless());
        Path root=folder.toRealPath(), one=Files.writeString(root.resolve("One.java"),"class One {}\n"), two=Files.writeString(root.resolve("Two.java"),"class Two {}\n");
        var java=Path.of(System.getProperty("java.home"),"bin",System.getProperty("os.name").startsWith("Windows")?"java.exe":"java").toString();
        var editor=edt(()->{
            var e=new Editor(new String[0]);e.setVisible(true);e.folder(root);
            e.config.settings.data().put("autoComplete",false);e.config.servers.put("java",List.of(java,"-cp",
                    System.getProperty("surefire.test.class.path",System.getProperty("java.class.path")),CrashLspFixture.class.getName(),root.resolve("launch.log").toString(),"navigation"));
            e.open(one);return e;
        });
        try{
            var tab=edt(editor::current);
            assertNotNull(tab.server);
            Thread.sleep(650);
            tab.server.query(edt(()->tab.area.getText()),(s,id)->s.completion(new CompletionParams(id,new Position(0,1)))).get(15,TimeUnit.SECONDS);
            edt(()->{editor.actions.get("problems").actionPerformed(null);return null;});
            var problems=edt(()->find(editor.code.problemsPanel(),JList.class,"problemsList"));
            waitFor(()->edt(()->problems.getModel().getSize()==3));
            edt(()->{
                assertTrue(problems.getModel().getElementAt(1).toString().contains("Error"));
                assertTrue(problems.getModel().getElementAt(2).toString().contains("Warning"));
                var severity=find(editor.code.problemsPanel(),JComboBox.class,"problemsSeverity");severity.setSelectedItem("Warning");
                assertEquals(2,problems.getModel().getSize());problems.setSelectedIndex(1);
                find(editor.code.problemsPanel(),JButton.class,"problemsGoTo").doClick();assertEquals(1,tab.area.getCaretPosition());
                var filter=find(editor.code.problemsPanel(),JTextField.class,"problemsFilter");filter.setText("no match");
                assertEquals(0,problems.getModel().getSize());filter.setText("");
                severity.setSelectedItem("All severities");assertEquals(3,problems.getModel().getSize());
                tab.area.append(" ");assertEquals(0,problems.getModel().getSize());tab.area.undoLastAction();
                editor.actions.get("workspaceSymbols").actionPerformed(null);return null;
            });
            var picker=edt(()->dialog("workspaceSymbols"));assertNotNull(picker);
            edt(()->{find(picker,JTextField.class,"workspaceSymbolQuery").setText("Semantic");return null;});
            var results=edt(()->find(picker,JList.class,"workspaceSymbolResults"));
            waitFor(()->edt(()->results.getModel().getSize()==1&&results.getModel().getElementAt(0).toString().contains("SemanticResult")));
            edt(()->{results.setSelectedIndex(0);results.getActionMap().get("choose").actionPerformed(null);assertEquals(one,editor.current().path);
                tab.area.setCaretPosition(4);editor.open(two);editor.removeTab(tab);
                editor.actions.get("recentLocations").actionPerformed(null);return null;});
            var recent=edt(()->{for(Window w:editor.getOwnedWindows())if(w instanceof JDialog d&&d.isShowing()&&d.getTitle().equals("Recent locations"))return d;return null;});
            assertNotNull(recent);
            edt(()->{var items=find(recent,JList.class,"recentLocations");boolean found=false;
                for(int i=0;i<items.getModel().getSize();i++)if(items.getModel().getElementAt(i).toString().contains("One.java:1:5")){
                    items.setSelectedIndex(i);items.getActionMap().get("choose").actionPerformed(null);found=true;break;}
                assertTrue(found);assertEquals(one,editor.current().path);assertEquals(4,editor.current().area.getCaretPosition());return null;});
        }finally{edt(()->{for(Window w:editor.getOwnedWindows())w.dispose();editor.dispose();return null;});LanguageServers.awaitShutdowns();}
    }
    @Test void closedFileLexicalFallbackRefreshesAfterDiskChange(@TempDir Path folder)throws Exception{
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless());
        Path root=folder.toRealPath();
        Path closed=Files.writeString(root.resolve("Closed.java"),"class HiddenSymbol {}");
        Path ignored=Files.createDirectories(root.resolve("target"));
        Files.writeString(ignored.resolve("Ignored.java"),"class HiddenSymbol {}");
        var editor=edt(()->{
            var e=new Editor(new String[0]);e.setVisible(true);e.folder(root);
            e.config.settings.data().put("languageServers",false);
            e.actions.get("workspaceSymbols").actionPerformed(null);return e;
        });
        try{
            var picker=edt(()->dialog("workspaceSymbols"));assertNotNull(picker);
            var results=edt(()->find(picker,JList.class,"workspaceSymbolResults"));
            edt(()->{find(picker,JTextField.class,"workspaceSymbolQuery").setText("HiddenSymbol");return null;});
            waitFor(()->edt(()->results.getModel().getSize()==1&&results.getModel().getElementAt(0).toString().contains("Closed.java")));
            assertTrue(edt(()->find(picker,JLabel.class,"workspaceSymbolStatus").getText().contains("lexical fallback")));
            Files.writeString(closed,"\nclass HiddenSymbol {}");
            edt(()->{results.getActionMap().get("choose").actionPerformed(null);assertTrue(picker.isShowing());assertTrue(editor.documents.isEmpty());return null;});
            waitFor(()->edt(()->results.getModel().getSize()==1&&results.getModel().getElementAt(0).toString().endsWith(":2")));
            edt(()->{results.getActionMap().get("choose").actionPerformed(null);
                assertEquals(closed,editor.current().path);assertEquals(1,editor.current().area.getCaretLineNumber());return null;});
        }finally{edt(()->{for(Window w:editor.getOwnedWindows())w.dispose();editor.dispose();return null;});LanguageServers.awaitShutdowns();}
    }
    private static <T>T edt(Callable<T> c)throws Exception{var f=new FutureTask<>(c);SwingUtilities.invokeAndWait(f);return f.get();}
    private static void waitFor(Callable<Boolean> c)throws Exception{long end=System.nanoTime()+TimeUnit.SECONDS.toNanos(15);while(!c.call()){if(System.nanoTime()>end)fail("Navigation/Problems UI timed out");Thread.sleep(50);}}
    private static JDialog dialog(String name){for(Window w:Window.getWindows())if(w instanceof JDialog d&&d.isShowing()&&name.equals(d.getName()))return d;return null;}
    private static <T extends Component>T find(Container parent,Class<T> type,String name){
        for(Component c:parent.getComponents()){if(type.isInstance(c)&&name.equals(c.getName()))return type.cast(c);if(c instanceof Container n){T result=find(n,type,name);if(result!=null)return result;}}
        return null;
    }
}
