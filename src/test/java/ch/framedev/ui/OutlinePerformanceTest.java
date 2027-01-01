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

    @Test void lexicalCacheReusesExactTextAndLanguageAndEvictsOldEntries()throws Exception{
        var parses=new java.util.concurrent.atomic.AtomicInteger();
        edt(()->{
            var outline=new OutlineView(()->{},(d,s)->{},null,(language,text)->{
                parses.incrementAndGet();return new OutlineView.LocalResult(OutlineView.localSymbols(language,text),false);
            });
            try{
                var first=tab("def first(): pass");var second=tab("def second(): pass");
                outline.populate(first);outline.populate(second);outline.populate(first);
                assertEquals(2,parses.get());assertTrue(hasSymbol(tree(outline),"first"));
                first.area.setText("def changed(): pass"); // unchanged public revision must not create stale result
                outline.populate(first);assertEquals(3,parses.get());assertTrue(hasSymbol(tree(outline),"changed"));
                assertFalse(hasSymbol(tree(outline),"first"));
                first.language="Java";outline.populate(first);assertEquals(4,parses.get());
                outline.populate(tab("def fourth(): pass"));outline.populate(second);assertEquals(6,parses.get());
                outline.clearLexicalCache();outline.populate(second);assertEquals(7,parses.get());
                return null;
            }finally{outline.dispose();}
        });
    }

    @Test void largeLexicalCacheAvoidsRepeatedParsingButRemainsCurrent()throws Exception{
        var parses=new java.util.concurrent.atomic.AtomicInteger();
        var outline=edt(()->new OutlineView(()->{},(d,s)->{},null,(language,text)->{
            parses.incrementAndGet();return new OutlineView.LocalResult(OutlineView.localSymbols(language,text),false);
        }));
        try{
            var large=edt(()->tab(largeText()));var small=edt(()->tab("def other(): pass"));
            edt(()->{filter(outline).setText("method7999");outline.populate(large);return null;});
            await(()->edt(()->hasSymbol(tree(outline),"method7999")));
            edt(()->{outline.populate(small);outline.populate(large);return null;});
            await(()->edt(()->hasSymbol(tree(outline),"method7999")));
            assertEquals(2,parses.get());
            edt(()->{large.area.setText(largeText().replace("method7999","replacement"));
                filter(outline).setText("replacement");outline.populate(large);return null;});
            await(()->edt(()->hasSymbol(tree(outline),"replacement")));
            assertEquals(3,parses.get());
        }finally{edt(()->{outline.dispose();return null;});}
    }

    @Test void largeSymbolEntriesAreEvictedWithinTheSymbolBudget()throws Exception{
        var parses=new java.util.concurrent.atomic.AtomicInteger();
        var outline=edt(()->new OutlineView(()->{},(d,s)->{},null,(language,text)->{
            parses.incrementAndGet();return new OutlineView.LocalResult(OutlineView.localSymbols(language,text),false);
        }));
        try{
            var one=edt(()->tab(largeText()));var two=edt(()->tab(largeText().replace("method","second")));
            edt(()->{filter(outline).setText("method7999");outline.populate(one);return null;});
            await(()->edt(()->hasSymbol(tree(outline),"method7999")));
            edt(()->{filter(outline).setText("second7999");outline.populate(two);return null;});
            await(()->edt(()->hasSymbol(tree(outline),"second7999")));
            edt(()->{filter(outline).setText("method7999");outline.populate(one);return null;});
            await(()->edt(()->hasSymbol(tree(outline),"method7999")));
            assertEquals(3,parses.get(),"Two 8000-symbol entries exceed the aggregate budget");
        }finally{edt(()->{outline.dispose();return null;});}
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
