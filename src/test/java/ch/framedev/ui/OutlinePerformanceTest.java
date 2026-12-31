package ch.framedev.ui;

import ch.framedev.editor.DocumentTab;
import org.junit.jupiter.api.Test;
import javax.swing.*;
import javax.swing.tree.DefaultMutableTreeNode;
import java.awt.Component;
import java.awt.Container;
import java.util.List;
import java.util.concurrent.*;
import static org.junit.jupiter.api.Assertions.*;

class OutlinePerformanceTest {
    @Test void smallOutlineAndFilterStillUpdateInSameEdtTurn()throws Exception{
        edt(()->{
            var outline=new OutlineView(()->{},(d,s)->{});
            try{
                var tab=tab("class Demo:\n    def first(self): pass\n    def second(self): pass\n");
                outline.populate(tab);
                filter(outline).setText("second");
                assertTrue(hasSymbol(tree(outline),"second"));
                assertFalse(hasSymbol(tree(outline),"first"));
                return null;
            }finally{outline.dispose();}
        });
    }

    @Test void largeLexicalOutlineAndLatestFilterWorkWithoutLanguageServer()throws Exception{
        String text=largeText();
        var outline=edt(()->new OutlineView(()->{},(d,s)->{}));
        try{
            var tab=edt(()->tab(text));
            assertNull(tab.server);
            edt(()->{outline.populate(tab);filter(outline).setText("method7999");return null;});
            await(()->edt(()->hasSymbol(tree(outline),"method7999")));
            edt(()->{
                assertFalse(hasSymbol(tree(outline),"method0000"));
                assertEquals("8000 symbols",summary(outline).getText());
                filter(outline).setText("method0000");return null;
            });
            await(()->edt(()->hasSymbol(tree(outline),"method0000")&&!hasSymbol(tree(outline),"method7999")));
        }finally{edt(()->{outline.dispose();return null;});}
    }

    @Test void slowLargeOutlineCannotBlockEdtOrOverwriteNewerSmallDocument()throws Exception{
        var entered=new CountDownLatch(1);
        var release=new CountDownLatch(1);
        var outline=edt(()->new OutlineView(()->{},(d,s)->{},null,(language,text)->{
            if(text.length()>OutlineView.INLINE_CHARS){
                entered.countDown();
                // Deliberately complete even after cancellation to exercise the generation guard.
                while(true)try{if(!release.await(10,TimeUnit.SECONDS))throw new IllegalStateException("test parser gate");break;}
                catch(InterruptedException ignored){}
                return new OutlineView.LocalResult(List.of(new OutlineView.Symbol("obsolete","Function",0,0,List.of())),false);
            }
            return new OutlineView.LocalResult(OutlineView.localSymbols(language,text),false);
        }));
        try{
            var big=edt(()->tab(largeText()));
            var small=edt(()->tab("def immediate(): pass"));
            edt(()->{outline.populate(big);return null;});
            assertTrue(entered.await(10,TimeUnit.SECONDS),"large lexical parser must run off EDT");
            edt(()->{outline.populate(small);assertTrue(hasSymbol(tree(outline),"immediate"));return null;});
            release.countDown();
            await(outline::backgroundIdle);
            edt(()->{
                assertTrue(hasSymbol(tree(outline),"immediate"));
                assertFalse(hasSymbol(tree(outline),"obsolete"));
                return null;
            });
        }finally{release.countDown();edt(()->{outline.dispose();return null;});}
    }

    private static DocumentTab tab(String text)throws Exception {
        var tab=new DocumentTab(null);
        tab.language="Python";tab.area.setText(text);return tab;
    }
    private static String largeText(){
        var text=new StringBuilder();
        for(int i=0;i<8000;i++)text.append("def method").append(String.format(java.util.Locale.ROOT,"%04d",i)).append("(): pass\n");
        return text.toString();
    }
    private static boolean hasSymbol(JTree tree,String name){
        var root=(DefaultMutableTreeNode)tree.getModel().getRoot();
        var nodes=root.depthFirstEnumeration();
        while(nodes.hasMoreElements()){
            var value=((DefaultMutableTreeNode)nodes.nextElement()).getUserObject();
            if(value instanceof OutlineView.Symbol symbol&&symbol.name().equals(name))return true;
        }
        return false;
    }
    private static JTree tree(OutlineView view){return (JTree)find(view,"structureTree");}
    private static JTextField filter(OutlineView view){return (JTextField)find(view,"structureFilter");}
    private static JLabel summary(OutlineView view){return (JLabel)find(view,"structureSummary");}
    private static Component find(Container parent,String name){
        for(Component child:parent.getComponents()){
            if(name.equals(child.getName()))return child;
            if(child instanceof Container c){var found=find(c,name);if(found!=null)return found;}
        }
        return null;
    }
    private static <T>T edt(Callable<T> f)throws Exception{
        var task=new FutureTask<>(f);SwingUtilities.invokeAndWait(task);return task.get();
    }
    private static void await(Callable<Boolean> check)throws Exception{
        long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(10);
        while(!check.call()){
            if(System.nanoTime()>deadline)fail("Timed out awaiting outline result");
            Thread.sleep(20);
        }
    }
}
