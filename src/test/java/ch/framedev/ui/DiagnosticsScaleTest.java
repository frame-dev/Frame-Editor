package ch.framedev.ui;

import ch.framedev.Main;
import ch.framedev.config.InterfaceScale;
import ch.framedev.config.Yaml;
import ch.framedev.theme.ThemePalette;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import javax.swing.*;
import java.awt.*;
import java.nio.file.*;
import java.util.Arrays;
import java.util.concurrent.TimeUnit;
import static org.junit.jupiter.api.Assertions.*;

class DiagnosticsScaleTest {
    @Test void actualStartupEnlargedDiagnosticsAndLiveThemeSwitch(@TempDir Path root)throws Exception{
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless());
        Path source=Files.writeString(root.resolve("ScaleDemo.txt"),"diagnostic scale fixture");
        var ordinary=probe(root,source,100);
        var large=probe(root,source,150);
        var largest=probe(root,source,200);
        assertEquals(100,ordinary[0]);assertEquals(150,large[0]);assertEquals(200,largest[0]);
        assertEquals(ordinary[1],large[1]);assertEquals(ordinary[1],largest[1],"Native display DPI unchanged");
        assertTrue(large[2]>ordinary[2]&&largest[2]>large[2],"Detail text should enlarge");
        assertTrue(large[3]>ordinary[3]&&largest[3]>large[3],"Button text should enlarge");
    }
    private static int[] probe(Path root,Path source,int scale)throws Exception{
        Path home=Files.createDirectory(root.resolve("scale-"+scale)),log=root.resolve("scale-"+scale+".log");
        String java=Path.of(System.getProperty("java.home"),"bin",System.getProperty("os.name").startsWith("Windows")?"java.exe":"java").toString();
        var process=new ProcessBuilder(java,"-Duser.home="+home,"-Dframe.test.home="+home,"-cp",
                System.getProperty("java.class.path"),Fixture.class.getName(),source.toString(),Integer.toString(scale))
                .redirectErrorStream(true).redirectOutput(log.toFile()).start();
        try{
            assertTrue(process.waitFor(45,TimeUnit.SECONDS),"Diagnostics scale child timed out");
            String output=Files.readString(log);assertEquals(0,process.exitValue(),output);
            String metrics=output.lines().filter(s->s.startsWith("DIAGNOSTIC_SCALE=")).findFirst().orElseThrow(()->new AssertionError(output));
            return Arrays.stream(metrics.substring("DIAGNOSTIC_SCALE=".length()).split(",")).mapToInt(Integer::parseInt).toArray();
        }finally{if(process.isAlive()){process.descendants().forEach(ProcessHandle::destroyForcibly);process.destroyForcibly();}}
    }
    public static final class Fixture{
        public static void main(String[] args)throws Exception{
            Yaml.install();
            Path settings=Yaml.HOME.resolve("settings.yml");var config=Yaml.read(settings);
            config.data().put(InterfaceScale.KEY,Integer.parseInt(args[1]));config.data().put("languageServers",false);
            config.data().put("autoUpdateLanguageServers",false);config.data().put("autoUpdateExtensions",false);config.save(settings);
            Main.main(new String[]{args[0]});
            Editor editor=null;long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(15);
            while(editor==null&&System.nanoTime()<deadline){
                editor=InterfaceScaleTest.Fixture.edt(()->Arrays.stream(Window.getWindows()).filter(w->w instanceof Editor e&&e.isShowing()&&e.current()!=null).map(w->(Editor)w).findFirst().orElse(null));
                if(editor==null)Thread.sleep(50);
            }
            if(editor==null)throw new AssertionError("Main did not start editor");
            Editor frame=editor;
            try {
                var dialog=InterfaceScaleTest.Fixture.edt(()->{
                    DiagnosticsView.show(frame,ignored->{});
                    return (JDialog)Arrays.stream(frame.getOwnedWindows()).filter(w->"workbenchDiagnostics".equals(w.getName())).findFirst().orElseThrow();
                });
                for(String name:java.util.List.of("Shades of Purple","Light","Nord")){
                    InterfaceScaleTest.Fixture.edt(()->{var theme=frame.config.themes.values().stream().filter(t->t.name().equals(name)).findFirst().orElseThrow();
                        frame.config.theme=theme;frame.apply(theme);dialog.validate();return null;});
                    InterfaceScaleTest.Fixture.edt(()->{
                        var gc=dialog.getGraphicsConfiguration();Rectangle bounds=new Rectangle(gc.getBounds());
                        Insets insets=Toolkit.getDefaultToolkit().getScreenInsets(gc);
                        bounds.x+=insets.left;bounds.y+=insets.top;bounds.width-=insets.left+insets.right;bounds.height-=insets.top+insets.bottom;
                        assertTrue(bounds.contains(dialog.getBounds()),name+" outside usable display "+dialog.getBounds()+" / "+bounds);
                        var list=MarkdownPreviewTest.find(dialog,JList.class,"diagnosticAreas");
                        var detail=MarkdownPreviewTest.find(dialog,JTextArea.class,"diagnosticDetails");
                        for(String id:java.util.List.of("diagnosticRefresh","diagnosticCopy","diagnosticOpenAction")){
                            var b=MarkdownPreviewTest.find(dialog,JButton.class,id);
                            assertTrue(b.getWidth()>=b.getPreferredSize().width,name+" clipped "+id);
                            assertTrue(b.getHeight()>=b.getPreferredSize().height,name+" clipped height "+id);
                            if(b.isEnabled())assertTrue(ThemePalette.contrast(b.getForeground(),b.getBackground())>=4.5,name+" button contrast");
                        }
                        assertTrue(ThemePalette.contrast(detail.getForeground(),detail.getBackground())>=4.5,name+" detail contrast");
                        assertEquals(6,list.getModel().getSize());
                        list.setSelectedIndex(5);assertFalse(MarkdownPreviewTest.find(dialog,JButton.class,"diagnosticOpenAction").isEnabled());
                        list.setSelectedIndex(0);assertTrue(MarkdownPreviewTest.find(dialog,JButton.class,"diagnosticOpenAction").isEnabled());
                        return null;
                    });
                }
                InterfaceScaleTest.Fixture.edt(()->{
                    var detail=MarkdownPreviewTest.find(dialog,JTextArea.class,"diagnosticDetails");
                    var button=MarkdownPreviewTest.find(dialog,JButton.class,"diagnosticCopy");
                    int dpi=(int)Math.round(frame.getGraphicsConfiguration().getDefaultTransform().getScaleX()*100);
                    System.out.println("DIAGNOSTIC_SCALE="+InterfaceScale.activePercent()+","+dpi+","+Math.round(detail.getFont().getSize2D()*10)+","+Math.round(button.getFont().getSize2D()*10));
                    dialog.dispose();return null;
                });
            }finally{InterfaceScaleTest.Fixture.edt(()->{frame.dispose();return null;});}
            System.exit(0);
        }
    }
}