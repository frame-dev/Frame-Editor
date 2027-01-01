package ch.framedev.ui;

import ch.framedev.editor.DocumentTab;
import javax.swing.*;
import javax.swing.tree.DefaultMutableTreeNode;
import java.awt.Component;
import java.awt.Container;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

/** Repeated unchanged tab switches, retaining identical verified lexical results. */
public final class OutlineReusePerformanceProbe {
    public static void main(String[] args)throws Exception{
        var calls=new AtomicInteger();
        var outline=edt(()->new OutlineView(()->{},(d,s)->{},null,(language,text)->{
            calls.incrementAndGet();return new OutlineView.LocalResult(OutlineView.localSymbols(language,text),false);
        }));
        try{
            var a=edt(()->tab("alpha"));var b=edt(()->tab("beta"));
            var tree=edt(()->(JTree)find(outline,"structureTree"));
            var filter=edt(()->(JTextField)find(outline,"structureFilter"));
            edt(()->{filter.setText("3999");return null;});
            long[] samples=new long[12];
            for(int i=-2;i<samples.length;i++){
                boolean first=i%2==0;String wanted=first?"alpha3999":"beta3999";
                String other=first?"beta3999":"alpha3999";
                long start=System.nanoTime();
                edt(()->{outline.populate(first?a:b);return null;});
                long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(10);
                while(!edt(()->hasSymbol(tree,wanted)&&!hasSymbol(tree,other))){
                    if(System.nanoTime()>=deadline)throw new IllegalStateException("Missing current symbols: "+wanted);
                    Thread.sleep(1);
                }
                if(i>=0)samples[i]=System.nanoTime()-start;
            }
            Arrays.sort(samples);
            System.out.printf(Locale.ROOT,"OUTLINE_REUSE_PERF switches=14 parse_calls=%d warm_switches=12 median_ms=%.2f p95_ms=%.2f%n",
                    calls.get(),(samples[5]+samples[6])/2_000_000.0,samples[11]/1_000_000.0);
        }finally{edt(()->{outline.dispose();return null;});}
    }
    private static DocumentTab tab(String prefix)throws Exception{
        var s=new StringBuilder();for(int i=0;i<4000;i++)s.append(String.format(Locale.ROOT,"def %s%04d(): pass%n",prefix,i));
        var tab=new DocumentTab(null);tab.language="Python";tab.area.setText(s.toString());return tab;
    }
    private static boolean hasSymbol(JTree tree,String name){
        var nodes=((DefaultMutableTreeNode)tree.getModel().getRoot()).depthFirstEnumeration();
        while(nodes.hasMoreElements()){
            var value=((DefaultMutableTreeNode)nodes.nextElement()).getUserObject();
            if(value instanceof OutlineView.Symbol s&&s.name().equals(name))return true;
        }return false;
    }
    private static Component find(Container parent,String name){
        for(Component child:parent.getComponents()){
            if(name.equals(child.getName()))return child;
            if(child instanceof Container container){var found=find(container,name);if(found!=null)return found;}
        }return null;
    }
    private static <T>T edt(Callable<T> task)throws Exception{
        var future=new FutureTask<>(task);SwingUtilities.invokeAndWait(future);return future.get();
    }
}
