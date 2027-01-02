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
            Path renamed=Files.move(closed,root.resolve("Renamed.java"));
            Files.writeString(root.resolve("New.java"),"class NewSymbol {}");
            edt(()->{results.getActionMap().get("choose").actionPerformed(null);assertTrue(picker.isShowing());return null;});
            waitFor(()->edt(()->results.getModel().getSize()==1&&results.getModel().getElementAt(0).toString().contains("Renamed.java:2")));
            edt(()->{find(picker,JTextField.class,"workspaceSymbolQuery").setText("NewSymbol");return null;});
            waitFor(()->edt(()->results.getModel().getSize()==1&&results.getModel().getElementAt(0).toString().contains("New.java")));
            edt(()->{find(picker,JTextField.class,"workspaceSymbolQuery").setText("HiddenSymbol");return null;});
            waitFor(()->edt(()->results.getModel().getSize()==1&&results.getModel().getElementAt(0).toString().contains("Renamed.java:2")));
            edt(()->{results.getActionMap().get("choose").actionPerformed(null);
                assertEquals(renamed,editor.current().path);assertEquals(1,editor.current().area.getCaretLineNumber());return null;});
        }finally{edt(()->{for(Window w:editor.getOwnedWindows())w.dispose();editor.dispose();return null;});LanguageServers.awaitShutdowns();}
    }
    @Test void realCompletionCancellationRemainsCurrentDuringIndexing(@TempDir Path folder)throws Exception{
        Path root=folder.toRealPath(), source=Files.writeString(root.resolve("source.txt"),"start"), log=root.resolve("launch.log");
        Path files=Files.createDirectory(root.resolve("fixtures"));for(int i=0;i<300;i++)Files.writeString(files.resolve("fixture"+i+".txt"),"fixture");
        // Index only the stable synthetic fixture subtree; LSP logs are outside this index.
        var running=new java.util.concurrent.atomic.AtomicBoolean(true);
        var scans=new java.util.concurrent.atomic.AtomicInteger();var indexFailure=new java.util.concurrent.atomic.AtomicReference<Throwable>();
        var ready=new CountDownLatch(1);
        var worker=Thread.ofVirtual().unstarted(()->{
            try{while(running.get()){
                var index=ProjectFiles.index(files,()->!running.get());
                if(!running.get())break;
                if(index.files().size()!=300||index.limited())throw new IllegalStateException("Index inventory changed");
                scans.incrementAndGet();ready.countDown();
            }}catch(Throwable failure){indexFailure.set(failure);ready.countDown();}
        });
        String javaExe=Path.of(System.getProperty("java.home"),"bin",System.getProperty("os.name").startsWith("Windows")?"java.exe":"java").toString();
        var command=java.util.Map.of("test",List.of(javaExe,"-cp",System.getProperty("surefire.test.class.path",System.getProperty("java.class.path")),CrashLspFixture.class.getName(),log.toString(),"completionCancellation"));
        var callbacks=new CopyOnWriteArrayList<String>();var fresh=new CountDownLatch(1);int firstScans;
        try(var servers=new LanguageServers();var doc=servers.connect(source,root,"test",command)){
            // Establish wire readiness before stressing cancellation. Startup has its own tests;
            // otherwise a slow process launch competes with indexing and obscures the failure.
            var initial=doc.query("start",(service,id)->service.completion(new CompletionParams(id,new Position(0,5)))).get(15,TimeUnit.SECONDS);
            assertTrue(initial.isLeft());assertTrue(initial.getLeft().stream().anyMatch(item->"launch1".equals(item.getLabel())));
            worker.start();
            assertTrue(ready.await(10,TimeUnit.SECONDS));assertNull(indexFailure.get());firstScans=scans.get();
            var obsoleteFailure=new java.util.concurrent.atomic.AtomicReference<Throwable>();
            edt(()->{doc.request("slowResponse",new Position(0,12),items->callbacks.add("obsolete"),error->{obsoleteFailure.set(error);callbacks.add("obsolete error");});return null;});
            Path events=root.resolve("launch.log.events");
            waitFor(()->{assertNull(obsoleteFailure.get(),"Slow request failed before cancellation");assertTrue(callbacks.isEmpty(),"Slow request completed unexpectedly");return Files.exists(events)&&Files.readString(events).contains("start:slowResponse");});
            edt(()->{
                doc.request("newText",new Position(0,7),items->{callbacks.add(items.getFirst().getLabel());fresh.countDown();},error->{callbacks.add("error");fresh.countDown();});
                return null;
            });
            assertTrue(fresh.await(5,TimeUnit.SECONDS),"Latest completion delivered during indexing");
            waitFor(()->Files.exists(events)&&Files.readString(events).contains("cancel:slowResponse"));
            assertEquals(List.of("launch1"),callbacks);waitFor(()->scans.get()>firstScans);
            assertNull(indexFailure.get(),"Verified index passes must continue through cancellation");
        }finally{running.set(false);worker.join(10000);LanguageServers.awaitShutdowns();}
        assertFalse(worker.isAlive());assertNull(indexFailure.get());
        long pid=Long.parseLong(Files.readAllLines(log).getFirst());assertFalse(ProcessHandle.of(pid).map(ProcessHandle::isAlive).orElse(false));
    }

    private static <T>T edt(Callable<T> c)throws Exception{var f=new FutureTask<>(c);SwingUtilities.invokeAndWait(f);return f.get();}
    private static void waitFor(Callable<Boolean> c)throws Exception{long end=System.nanoTime()+TimeUnit.SECONDS.toNanos(15);while(!c.call()){if(System.nanoTime()>end)fail("Navigation/Problems UI timed out");Thread.sleep(50);}}
    private static JDialog dialog(String name){for(Window w:Window.getWindows())if(w instanceof JDialog d&&d.isShowing()&&name.equals(d.getName()))return d;return null;}
    private static <T extends Component>T find(Container parent,Class<T> type,String name){
        for(Component c:parent.getComponents()){if(type.isInstance(c)&&name.equals(c.getName()))return type.cast(c);if(c instanceof Container n){T result=find(n,type,name);if(result!=null)return result;}}
        return null;
    }
}
