package ch.framedev.ui;

import ch.framedev.config.Yaml;
import ch.framedev.editor.CompletionFilterPerformanceProbe;
import javax.swing.*;
import java.awt.*;
import java.awt.image.BufferedImage;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

/** Event-queue edit/scroll to completed Swing viewport paint, with real concurrent project indexing.
 *  Paint is into a reusable image on the EDT; not physical input-device or screen scanout latency. */
public final class EditorResponsivenessProbe {
    public static void main(String[] args)throws Exception{
        if(args.length!=3)throw new IllegalArgumentException("fixture-directory lines idle|index");
        Path root=Files.createDirectories(Path.of(args[0]).toAbsolutePath().normalize());
        int lines=Integer.parseInt(args[1]);boolean load=args[2].equals("index");
        if(lines!=1200&&lines!=12000)throw new IllegalArgumentException("1200 or 12000 lines");
        if(!load&&!args[2].equals("idle"))throw new IllegalArgumentException("idle or index");
        System.setProperty("user.home",Files.createDirectories(root.resolve("home")).toString());
        Yaml.install();Path config=Yaml.HOME.resolve("settings.yml");var prefs=Yaml.read(config);
        prefs.data().put("languageServers",false);prefs.data().put("autoUpdateLanguageServers",false);
        prefs.data().put("autoUpdateExtensions",false);prefs.data().put("restoreSession",false);prefs.save(config);
        Path project=Files.createDirectories(root.resolve("project"));
        var source=new StringBuilder();for(int i=0;i<lines;i++)source.append("def method").append(i).append("():\n    return 42\n\n");
        String original=source.toString();Path file=Files.writeString(project.resolve("probe.py"),original);
        Path files=Files.createDirectories(project.resolve("src"));int count=lines==1200?1500:5000;
        for(int i=0;i<count;i++)Files.writeString(files.resolve("fixture"+i+".txt"),"generated file "+i);
        var editor=edt(()->{var e=new Editor(new String[0]);e.setSize(900,650);e.folder(project);e.open(file);e.setVisible(true);e.validate();return e;});
        var running=new AtomicBoolean(true);var active=new AtomicBoolean();var passes=new AtomicInteger();
        var started=new CountDownLatch(1);var expected=count+1;var failure=new AtomicReference<Throwable>();
        Thread worker=null;
        try{
            var doc=edt(editor::current);
            var image=edt(()->new BufferedImage(doc.pane.getWidth(),doc.pane.getHeight(),BufferedImage.TYPE_INT_ARGB));
            if(load){
                worker=Thread.startVirtualThread(()->{
                    try{
                        do{
                            active.set(true);started.countDown();
                            var index=ProjectFiles.index(project,()->!running.get()||Thread.currentThread().isInterrupted());
                            if(running.get()){
                                if(index.files().size()!=expected||index.limited())throw new IllegalStateException("Index coverage changed: "+index.files().size());
                                passes.incrementAndGet();
                            }
                            active.set(false);
                        }while(running.get());
                    }catch(Throwable error){failure.set(error);}finally{active.set(false);}
                });
                if(!started.await(5,TimeUnit.SECONDS))throw new IllegalStateException("Indexer not started");
            }
            long[] edits=new long[30],scrolls=new long[30];int overlap=0;
            for(int i=-5;i<30;i++){
                int step=i;
                long begin=System.nanoTime();boolean eActive=active.get();
                edt(()->{doc.area.setCaretPosition(10);doc.area.replaceSelection("x");doc.area.replaceRange("",10,11);paint(doc.pane,image);return null;});
                if(i>=0){edits[i]=System.nanoTime()-begin;if(eActive||active.get())overlap++;}
                begin=System.nanoTime();boolean sActive=active.get();
                edt(()->{
                    var bar=doc.pane.getVerticalScrollBar();int max=bar.getMaximum()-bar.getVisibleAmount();
                    int value=(step%2==0)?0:Math.max(1,max/2);bar.setValue(value);
                    if(bar.getValue()!=value||max<=0)throw new IllegalStateException("Scroll not applied");
                    paint(doc.pane,image);return null;
                });
                if(i>=0){scrolls[i]=System.nanoTime()-begin;if(sActive||active.get())overlap++;}
            }
            if(!edt(()->doc.area.getText().equals(original))||!Files.readString(file).equals(original))throw new IllegalStateException("Source changed");
            if(load){
                long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(10);
                while(passes.get()==0&&failure.get()==null&&System.nanoTime()<deadline)Thread.sleep(5);
                if(passes.get()==0||overlap==0)throw new IllegalStateException("No verified concurrent index activity");
                // Identical structured completion requests while the actual index worker remains active.
                CompletionFilterPerformanceProbe.main(new String[]{lines==1200?"50":"10000"});
            }
            running.set(false);if(worker!=null)worker.join(10000);
            if(worker!=null&&worker.isAlive())throw new IllegalStateException("Index worker retained");
            if(failure.get()!=null)throw new IllegalStateException("Indexer failed",failure.get());
            Arrays.sort(edits);Arrays.sort(scrolls);
            System.out.printf(Locale.ROOT,"RESPONSIVENESS_PERF lines=%d index_files=%d index_passes=%d overlapping_samples=%d edit_paint_median_ms=%.2f edit_paint_p95_ms=%.2f scroll_paint_median_ms=%.2f scroll_paint_p95_ms=%.2f%n",lines,expected,passes.get(),overlap,median(edits),p95(edits),median(scrolls),p95(scrolls));
        }finally{running.set(false);if(worker!=null){worker.interrupt();worker.join(10000);}edt(()->{editor.dispose();return null;});}
    }
    private static void paint(JComponent panel,BufferedImage image){var g=image.createGraphics();try{panel.paint(g);}finally{g.dispose();}}
    private static double median(long[] v){return(v[14]+v[15])/2_000_000.0;}
    private static double p95(long[] v){return v[28]/1_000_000.0;}
    private static <T>T edt(Callable<T> task)throws Exception{var f=new FutureTask<>(task);SwingUtilities.invokeAndWait(f);return f.get();}
}
