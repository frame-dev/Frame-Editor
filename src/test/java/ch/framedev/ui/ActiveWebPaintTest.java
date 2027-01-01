package ch.framedev.ui;
import javafx.application.Platform;
import javafx.embed.swing.JFXPanel;
import javax.swing.*;
import java.awt.*;
import java.awt.image.BufferedImage;
import java.nio.file.*;
import java.util.Map;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;
class ActiveWebPaintTest {
    @TempDir Path root;
    static <T>T edt(Callable<T> c)throws Exception{var task=new FutureTask<>(c);SwingUtilities.invokeLater(task);return task.get(12,TimeUnit.SECONDS);}
    static <T>T fx(Callable<T> c)throws Exception{var task=new FutureTask<>(c);Platform.runLater(task);return task.get(12,TimeUnit.SECONDS);}
    @Test void visibleNativePeerPaintsAndReparents()throws Exception{
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless());
        Path page=Files.writeString(root.resolve("index.html"),"<p>disk</p>");
        var preview=edt(()->new ActiveWebPreview(root));
        JFrame frame=edt(()->{
            var w=new JFrame();w.setAutoRequestFocus(false);w.setFocusableWindowState(false);w.setType(Window.Type.UTILITY);
            w.setLocation(-20000,-20000);w.setSize(720,540);w.add(preview);w.setVisible(true);w.validate();return w;});
        try{
            String first="<html><body style='margin:0;background:#12ab34'><p id='data'>hello world</p></body></html>";
            preview.load(page,Map.of(page,first));awaitPaint(preview,0x12ab34);
            edt(()->{frame.remove(preview);var split=new JSplitPane(JSplitPane.HORIZONTAL_SPLIT,new JPanel(),preview);frame.add(split);frame.validate();split.setDividerLocation(.5);frame.validate();return null;});
            String second="<html><body style='margin:0;background:#dc2456'><p id='data'>updated</p></body></html>";
            preview.load(page,Map.of(page,second));awaitPaint(preview,0xdc2456);
            var restarted=edt(()->{preview.close();frame.getContentPane().removeAll();var next=new ActiveWebPreview(root);frame.add(next);frame.validate();return next;});
            try{restarted.load(page,Map.of(page,first));awaitPaint(restarted,0x12ab34);}finally{edt(()->{restarted.close();return null;});}
        }finally{edt(()->{preview.close();frame.dispose();return null;});Platform.exit();}
    }
    private static void awaitPaint(ActiveWebPreview p,int rgb)throws Exception{
        long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(12);int sampled=0;
        while(System.nanoTime()<deadline){
            sampled=edt(()->{int w=p.getWidth(),h=p.getHeight();if(w<=0||h<=0)return 0;var im=new BufferedImage(w,h,BufferedImage.TYPE_INT_RGB);Graphics2D g=im.createGraphics();try{p.printAll(g);}finally{g.dispose();}return im.getRGB(w/2,h/2)&0xffffff;});
            if(sampled==rgb)return;Thread.sleep(100);
        }
        var engine=p.engine().get(3,TimeUnit.SECONDS);var status=fx(()->engine.getLoadWorker().getState()+" "+engine.getLocation()+" "+engine.executeScript("document.body && document.body.innerText"));
        var dimensions=edt(()->{var panel=(JFXPanel)p.getComponent(0);return p.getSize()+" panel="+panel.getSize()+" showing="+panel.isShowing()+" displayable="+panel.isDisplayable();});
        fail("Expected "+Integer.toHexString(rgb)+", painted "+Integer.toHexString(sampled)+", "+status+", "+dimensions);
    }
}
