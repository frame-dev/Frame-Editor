package ch.framedev.ui;

import ch.framedev.editor.DocumentTab;
import javax.swing.*;
import javax.swing.tree.DefaultMutableTreeNode;
import java.awt.Component;
import java.awt.Container;
import java.util.*;
import java.util.concurrent.*;

/** Identical synthetic outline workload against either Build 25 or the 1.0.4 candidate. */
public final class OutlinePerformanceProbe {
    public static void main(String[] args)throws Exception{
        int count=args.length==0?8000:Integer.parseInt(args[0]);
        if(count<1000||count>10000)throw new IllegalArgumentException("Use 1,000–10,000 symbols");
        var text=new StringBuilder();
        for(int i=0;i<count;i++)text.append("def method").append(String.format(Locale.ROOT,"%04d",i)).append("(): pass\n");
        String first="method0000",last=String.format(Locale.ROOT,"method%04d",count-1);
        var tab=edt(()->{var d=new DocumentTab(null);d.language="Python";d.area.setText(text.toString());return d;});
        long[] populate=new long[5], ready=new long[5], filter=new long[5], filtered=new long[5];
        for(int pass=-1;pass<5;pass++){
            var outline=edt(()->new OutlineView(()->{},(d,s)->{}));
            try{
                var tree=edt(()->(JTree)find(outline,"structureTree"));
                var field=edt(()->(JTextField)find(outline,"structureFilter"));
                long begin=System.nanoTime();
                edt(()->{outline.populate(tab);return null;});
                long returned=System.nanoTime();
                await(()->edt(()->tree.getModel().getChildCount(tree.getModel().getRoot())==count && hasSymbol(tree,last)));
                long populated=System.nanoTime();
                long filterStart=System.nanoTime();
                edt(()->{field.setText(last);return null;});
                long filterReturn=System.nanoTime();
                await(()->edt(()->hasSymbol(tree,last)&&!hasSymbol(tree,first)));
                long filterReady=System.nanoTime();
                if(pass>=0){
                    populate[pass]=returned-begin;ready[pass]=populated-begin;
                    filter[pass]=filterReturn-filterStart;filtered[pass]=filterReady-filterStart;
                }
            }finally{
                // Build 25 lacks a disposal method; candidate releases its background executor.
                edt(()->{
                    try{var dispose=OutlineView.class.getDeclaredMethod("dispose");dispose.invoke(outline);}
                    catch(NoSuchMethodException baseline){}
                    return null;
                });
            }
        }
        System.out.printf(Locale.ROOT,
                "OUTLINE_PERF symbols=%d chars=%d populate_edt_median_ms=%.2f populate_ready_median_ms=%.2f filter_edt_median_ms=%.2f filter_ready_median_ms=%.2f%n",
                count,text.length(),median(populate),median(ready),median(filter),median(filtered));
    }
    private static double median(long[] values){Arrays.sort(values);return values[values.length/2]/1_000_000.0;}
    private static boolean hasSymbol(JTree tree,String name){
        var nodes=((DefaultMutableTreeNode)tree.getModel().getRoot()).depthFirstEnumeration();
        while(nodes.hasMoreElements()){
            var value=((DefaultMutableTreeNode)nodes.nextElement()).getUserObject();
            if(value instanceof OutlineView.Symbol symbol&&symbol.name().equals(name))return true;
        }
        return false;
    }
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
        long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(20);
        while(!check.call()){
            if(System.nanoTime()>deadline)throw new IllegalStateException("Outline fixture failed to become ready");
            Thread.sleep(5);
        }
    }
}
