package ch.framedev.ui;

import ch.framedev.Main;
import ch.framedev.config.InterfaceScale;
import ch.framedev.config.Yaml;
import com.formdev.flatlaf.util.UIScale;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import javax.swing.*;
import java.awt.*;
import java.nio.file.*;
import java.util.*;
import java.util.List;
import java.util.concurrent.*;
import static org.junit.jupiter.api.Assertions.*;

class InterfaceScaleTest {
    @Test void supportedScalesAndInvalidFallback(){
        assertTrue(InterfaceScale.STEPS.containsAll(List.of(50,75,100,125,150,175,200)));
        assertEquals(100,InterfaceScale.configured(null));assertEquals(100,InterfaceScale.configured(999));
    }
    @Test void actualMainStartupScalesWorkbenchAndPersistsReset(@TempDir Path root)throws Exception{
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless());
        Path project=Files.createDirectory(root.resolve("project"));
        Path source=Files.writeString(project.resolve("Example.txt"),"scale fixture\n");
        Path home=Files.createDirectory(root.resolve("home"));
        var baseline=probe(home,source,125);
        var enlarged=probe(home,source,100);
        var reset=probe(home,source,50);
        var reduced=probe(home,source,100);
        assertEquals(100,baseline[0]);assertEquals(125,enlarged[0]);assertEquals(100,reset[0]);assertEquals(50,reduced[0]);
        assertEquals(baseline[1],enlarged[1],"Native display DPI remains unchanged");
        assertEquals(baseline[1],reset[1]);assertEquals(baseline[1],reduced[1]);
        for(int i=2;i<baseline.length;i++){
            assertTrue(enlarged[i]>baseline[i], "Representative control did not scale, index="+i+" normal="+baseline[i]+" enlarged="+enlarged[i]);
            assertEquals(baseline[i],reset[i],"Reset should restore default geometry");
            assertTrue(reduced[i]<baseline[i],"Reduced scale not reflected at metric "+i);
        }
    }
    private static int[] probe(Path home,Path source,int next)throws Exception{
        Path log=Files.createTempFile("frame-interface-scale-",".log");
        String java=Path.of(System.getProperty("java.home"),"bin",System.getProperty("os.name").startsWith("Windows")?"java.exe":"java").toString();
        var process=new ProcessBuilder(java,"-Duser.home="+home,"-cp",System.getProperty("java.class.path"),
                Fixture.class.getName(),source.toString(),Integer.toString(next))
                .redirectErrorStream(true).redirectOutput(log.toFile()).start();
        try{
            assertTrue(process.waitFor(50,TimeUnit.SECONDS),"Scale fixture timed out");
            String output=Files.readString(log);assertEquals(0,process.exitValue(),output);
            String metric=output.lines().filter(s->s.startsWith("SCALE_METRICS=")).findFirst().orElseThrow(()->new AssertionError(output));
            return Arrays.stream(metric.substring("SCALE_METRICS=".length()).split(",")).mapToInt(Integer::parseInt).toArray();
        }finally{if(process.isAlive()){process.descendants().forEach(ProcessHandle::destroyForcibly);process.destroyForcibly();}}
    }
    public static final class Fixture{
        static <T>T edt(Callable<T> work)throws Exception{var task=new FutureTask<>(work);SwingUtilities.invokeAndWait(task);return task.get();}
        static JComponent find(Container parent,String name){
            for(Component c:parent.getComponents()){
                if(c instanceof JComponent j&&name.equals(j.getName()))return j;
                if(c instanceof Container child){var match=find(child,name);if(match!=null)return match;}
            }
            return null;
        }
        public static void main(String[] args)throws Exception{
            // A fresh user profile prevents any impact on personal settings.
            Yaml.install();Path settings=Yaml.HOME.resolve("settings.yml");
            String text=Files.readString(settings).replace("autoUpdateLanguageServers: true","autoUpdateLanguageServers: false");
            if(!text.contains("autoUpdateExtensions:"))text+="\nautoUpdateExtensions: false\n";
            Files.writeString(settings,text);
            Main.main(new String[]{args[0]});
            Editor editor=null;long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(15);
            while(editor==null&&System.nanoTime()<deadline){
                editor=edt(()->Arrays.stream(Window.getWindows()).filter(w->w instanceof Editor e&&e.isShowing()&&e.current()!=null).map(w->(Editor)w).findFirst().orElse(null));
                if(editor==null)Thread.sleep(100);
            }
            if(editor==null)throw new AssertionError("Main did not open editor");
            Editor frame=editor;int next=Integer.parseInt(args[1]);
            try{
                edt(()->{
                    assertEquals(InterfaceScale.activePercent()/100f,UIScale.getUserScaleFactor(),.01f);
                    var doc=frame.current();
                    var toolbar=Workspace.tool(frame.actions,"run");
                    var rail=frame.navigation.rail();
                    var button=Arrays.stream(((Container)rail).getComponents()).filter(c->c instanceof AbstractButton).map(c->(AbstractButton)c).findFirst().orElseThrow();
                    var dockButton=new JButton("Dock action");
                    frame.terminals.docks.pin("Scale test",DockManager.Position.RIGHT);
                    frame.terminals.panel("Scale test",dockButton);frame.validate();
                    var dock=frame.terminals.docks.group(DockManager.Position.RIGHT);
                    assertTrue(dock.isShowing());
                    int dpi=(int)Math.round(frame.getGraphicsConfiguration().getDefaultTransform().getScaleX()*100);
                    System.out.println("SCALE_METRICS="+InterfaceScale.activePercent()+","+dpi+","+Math.round(doc.area.getFont().getSize2D()*10)+","+
                            Math.round(toolbar.getFont().getSize2D()*10)+","+toolbar.getIcon().getIconWidth()+","+button.getPreferredSize().width+","+
                            dockButton.getPreferredSize().height+","+dock.getFontMetrics(dock.getFont()).getHeight());
                    if(next!=0){
                        var dialog=new SettingsDialog(frame);
                        try{
                            var combo=(JComboBox<?>)find(dialog,"interfaceScale");assertNotNull(combo);
                            combo.setSelectedItem(next+"%");dialog.save();
                            assertEquals(next,Yaml.read(settings).data().get(InterfaceScale.KEY));
                            assertNotEquals(next,InterfaceScale.activePercent(),"Scale should apply only at restart");
                        }finally{dialog.dispose();}
                    }
                    return null;
                });
            }finally{edt(()->{frame.dispose();return null;});}
            System.exit(0);
        }
    }
}
