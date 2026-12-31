package ch.framedev.ui;

import ch.framedev.editor.CrashLspFixture;
import ch.framedev.editor.DocumentTab;
import ch.framedev.editor.LanguageServers;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.swing.*;
import javax.swing.tree.DefaultMutableTreeNode;
import java.awt.Component;
import java.awt.Container;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import static org.junit.jupiter.api.Assertions.*;

class OutlineCancellationTest {
    @Test void replacesAndCancelsOutstandingSymbols(@TempDir Path root) throws Exception {
        Path source=Files.writeString(root.resolve("probe.txt"),"slowSymbolsFirst"), log=root.resolve("launch");
        Path events=root.resolve("launch.events");
        String java=Path.of(System.getProperty("java.home"),"bin",
                System.getProperty("os.name").startsWith("Windows")?"java.exe":"java").toString();
        var command=Map.of("test",List.of(java,"-cp",System.getProperty("surefire.test.class.path",
                System.getProperty("java.class.path")),CrashLspFixture.class.getName(),log.toString(),"symbols"));
        try (var servers=new LanguageServers();var doc=servers.connect(source,root,"test",command)) {
            var tab=edt(()->{var t=new DocumentTab(source);t.server=doc;return t;});
            var outline=edt(()->new OutlineView(()->{},(d,s)->{}));
            edt(()->{outline.populate(tab);return null;});
            await(()->hasEvent(events,"start:slowSymbolsFirst"));
            edt(()->{
                tab.area.setText("freshSymbol");tab.revision++;
                outline.populate(tab);return null;
            });
            await(()->hasEvent(events,"cancel:slowSymbolsFirst"));
            await(()->edt(()->{
                JTree tree=findTree(outline);
                var top=(DefaultMutableTreeNode)tree.getModel().getRoot();
                return top.getChildCount()==1 && ((DefaultMutableTreeNode)top.getChildAt(0)).getUserObject()
                        instanceof OutlineView.Symbol s && s.name().equals("freshSymbol");
            }));
            edt(()->{tab.area.setText("slowSymbolsSecond");tab.revision++;outline.populate(tab);return null;});
            await(()->hasEvent(events,"start:slowSymbolsSecond"));
            edt(()->{outline.cancelPending();return null;});
            await(()->hasEvent(events,"cancel:slowSymbolsSecond"));
        } finally { LanguageServers.awaitShutdowns(); }
    }
    private static boolean hasEvent(Path file,String event)throws Exception {
        return Files.isRegularFile(file)&&Files.readAllLines(file).contains(event);
    }
    private static JTree findTree(Container parent){
        for(Component child:parent.getComponents()){
            if(child instanceof JTree tree)return tree;
            if(child instanceof Container c){var found=findTree(c);if(found!=null)return found;}
        }
        return null;
    }
    private static <T>T edt(Callable<T> f)throws Exception {
        var task=new FutureTask<>(f);SwingUtilities.invokeAndWait(task);return task.get();
    }
    private static void await(Callable<Boolean> check)throws Exception{
        long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(8);
        while(!check.call()){
            if(System.nanoTime()>deadline)fail("Timed out waiting for outline symbol request or cancellation");
            Thread.sleep(25);
        }
    }
}
