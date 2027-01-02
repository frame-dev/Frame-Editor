package ch.framedev.extensions.copilot;

import ch.framedev.assistant.AssistantTranscript;
import ch.framedev.config.Yaml;
import ch.framedev.extensions.ExtensionContext;
import ch.framedev.theme.Theme;
import ch.framedev.theme.ThemePalette;
import javax.swing.*;
import javax.swing.text.JTextComponent;
import java.awt.*;
import java.awt.image.BufferedImage;
import java.lang.reflect.Proxy;
import java.nio.file.*;
import java.util.*;
import java.util.List;
import java.util.concurrent.*;
import java.util.function.Consumer;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class CopilotThemeTest {
    @TempDir static Path home;
    @BeforeAll static void isolate(){
        System.setProperty("user.home",home.toString());
        assertTrue(Yaml.HOME.toAbsolutePath().normalize().startsWith(home.toAbsolutePath().normalize()),"No production profile permitted");
    }
    private static final List<String> THEMES=List.of("Abyss","Aurora","Cobalt","Dark","Ember","Glacier","Light","Midnight","Nord","Orchid","Parchment","Rosewater","ShadesOfPurple");
    private static Theme theme(String name)throws Exception{
        try(var in=Yaml.openResource("themes/"+name+".yml")){return new Theme(Yaml.parse(new String(in.readAllBytes(),java.nio.charset.StandardCharsets.UTF_8)));}
    }
    @Test void actualCopilotPanelUsesEveryBundledPaletteWithSyntheticProviderOnly()throws Exception{
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless());
        ExtensionContext context=(ExtensionContext)Proxy.newProxyInstance(ExtensionContext.class.getClassLoader(),new Class<?>[]{ExtensionContext.class},(p,m,a)->switch(m.getName()){
            case "runOnUiThread"->{SwingUtilities.invokeLater((Runnable)a[0]);yield null;}
            case "dataDirectory" -> home.resolve("history");
            case "projectFolder" -> null;
            case "dirtyDocumentPaths" -> Set.of();
            default -> throw new UnsupportedOperationException(m.getName());
        });
        CopilotProvider provider=new CopilotProvider(){
            public void prepare(){throw new AssertionError("No live provider");}
            public Auth status(){return new Auth(false,null,"Synthetic offline fixture");}
            public Auth login(Consumer<String> out){throw new AssertionError("No account login");}
            public Auth logout(){throw new AssertionError("No account logout");}
            public String request(String text,Consumer<String> delta){throw new AssertionError("No inference");}
            public void cancel(){}public void close(){}
        };
        var panelRef=new java.util.concurrent.atomic.AtomicReference<CopilotPanel>();
        var frameRef=new java.util.concurrent.atomic.AtomicReference<JFrame>();
        try{
            edt(()->{
                theme("ShadesOfPurple").install();var panel=new CopilotPanel(context,provider);panelRef.set(panel);
                var frame=new JFrame("Synthetic Copilot theme check");frameRef.set(frame);
                // A tool pane has no top-level title bar. Keep a native peer for
                // fonts/layout, but do not let platform decorations consume dock space.
                frame.setUndecorated(true);frame.getRootPane().setWindowDecorationStyle(JRootPane.NONE);
                frame.setContentPane(panel);frame.setAutoRequestFocus(false);frame.setFocusableWindowState(false);frame.setSize(445,800);frame.addNotify();frame.validate();assertFalse(frame.isShowing());
                var transcript=find(panel,AssistantTranscript.class);
                transcript.begin("Inspect fixture");transcript.appendAnswer("**Sample response**\n\n| Check | Status |\n| --- | --- |\n| Read | Ready |\n\n```java\nint sample=1;\n```");transcript.flush();return null;
            });
            for(String name:THEMES){
                Theme current=theme(name);edt(()->{current.install();SwingUtilities.updateComponentTreeUI(panelRef.get());current.paintToolPanel(panelRef.get());return null;});
                atSize(frameRef.get(),new Dimension(445,800),()->{
                    inspect(panelRef.get(),name);
                    if(name.equals("Light")||name.equals("ShadesOfPurple"))capture(frameRef.get().getRootPane(),name+"-Copilot");
                    return null;
                });
                if(name.equals("Light")||name.equals("ShadesOfPurple")){
                    atSize(frameRef.get(),new Dimension(320,800),()->{
                        inspect(panelRef.get(),name+"/narrow");assertControlBounds(panelRef.get(),name);
                        capture(frameRef.get().getRootPane(),name+"-Copilot-narrow");return null;
                    });
                }
                for(Dimension size:List.of(new Dimension(275,386),new Dimension(320,440))){
                    atSize(frameRef.get(),size,()->{
                        var scroll=find(panelRef.get(),JScrollPane.class,s->"copilotDockScroll".equals(s.getName()));
                        assertNotNull(scroll);scroll.getViewport().doLayout();frameRef.get().validate();scroll.getViewport().setViewPosition(new Point());
                        var view=scroll.getViewport().getView();
                        assertTrue(view.getHeight()>scroll.getViewport().getExtentSize().height,()->name+" short dock must scroll; requested="+size+" frame="+frameRef.get().getSize()+" root="+frameRef.get().getRootPane().getSize()+" panel="+panelRef.get().getSize()+" scroll="+scroll.getSize()+" extent="+scroll.getViewport().getExtentSize()+" view="+view.getSize()+" pref="+view.getPreferredSize());
                        assertControlBounds(panelRef.get(),name+" "+size);inspect(panelRef.get(),name+" "+size);
                        for(String text:List.of("Sign in","Sign out","New chat","History","Check connection","Open GitHub","Privacy","Refresh models","Select files","Send","Stop","Review changes","Discard"))
                            reveal(scroll,find(panelRef.get(),JButton.class,b->text.equals(b.getText())),name+" "+size+" "+text);
                        reveal(scroll,find(panelRef.get(),JTextArea.class,JTextArea::isEditable),name+" message composer");
                        for(Component child:all(panelRef.get(),JComboBox.class))reveal(scroll,(JComponent)child,name+" model/mode/effort");
                        if(size.width==275){
                            scroll.getViewport().setViewPosition(new Point());capture(frameRef.get().getRootPane(),name+"-Copilot-short-top");
                            var extent=scroll.getViewport().getExtentSize();scroll.getViewport().setViewPosition(new Point(0,view.getHeight()-extent.height));
                            capture(frameRef.get().getRootPane(),name+"-Copilot-short-bottom");
                        }
                        return null;
                    });
                }
            }
        }finally{edt(()->{if(panelRef.get()!=null)panelRef.get().close();if(frameRef.get()!=null)frameRef.get().dispose();return null;});}
    }
    /** Native hidden-window geometry can lag an EDT setSize (especially Cocoa).
     * Verify the requested frame AND content bounds before running the assertions once.
     * Never retry a failed scrolling, contrast, sizing or control-reachability assertion. */
    private static void atSize(JFrame frame,Dimension requested,Callable<Void> inspect)throws Exception{
        // Tall snapshots may run on a small CI desktop. Choose the actual
        // available work area before resizing, not a tolerance on failed
        // geometry. The two short-dock sizes remain exact on every platform.
        Dimension size=edt(()->{
            int height=GraphicsEnvironment.getLocalGraphicsEnvironment().getMaximumWindowBounds().height;
            if(requested.height==800&&height<800){
                assertTrue(height>440,"Native desktop is too small for the tall dock fixture: "+height);
                System.out.println("Tall Copilot dock uses native work-area height "+height+" rather than 800");
                return new Dimension(requested.width,height);
            }
            return new Dimension(requested);
        });
        edt(()->{frame.getRootPane().setWindowDecorationStyle(JRootPane.NONE);frame.setSize(size);frame.validate();return null;});
        long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(3);
        int stable=0;
        while(System.nanoTime()<deadline){
            boolean ready=edt(()->{
                if(!frame.getSize().equals(size)){frame.setSize(size);frame.validate();return false;}
                frame.validate();
                var insets=frame.getInsets();
                var expected=new Dimension(size.width-insets.left-insets.right,size.height-insets.top-insets.bottom);
                return frame.getRootPane().getSize().equals(expected)&&frame.getContentPane().getSize().equals(expected);
            });
            stable=ready?stable+1:0;
            if(stable>=2 && edt(()->{
                var insets=frame.getInsets();
                var expected=new Dimension(size.width-insets.left-insets.right,size.height-insets.top-insets.bottom);
                if(!frame.getSize().equals(size)||!frame.getRootPane().getSize().equals(expected)
                        ||!frame.getContentPane().getSize().equals(expected))return false;
                inspect.call();
                return true;
            }))return;
            Thread.sleep(25);
        }
        fail(edt(()->"Native resize did not establish fixture bounds: requested="+size+" frame="+frame.getSize()
                +" root="+frame.getRootPane().getSize()+" content="+frame.getContentPane().getSize()));
    }
    private static void assertControlBounds(Component c,String scope){
        if(!c.isVisible())return;
        if(c instanceof JButton button&&button.getText()!=null&&!button.getText().isBlank()&&button.getParent()!=null){
            var p=button.getParent();
            assertTrue(button.getWidth()>0&&button.getHeight()>0&&button.getX()+button.getWidth()<=p.getWidth()
                    &&button.getY()+button.getHeight()<=p.getHeight(),scope+" "+button.getText()+" "+button.getBounds()+" parent="+p.getSize());
        }
        if(c instanceof Container p)for(Component child:p.getComponents())assertControlBounds(child,scope);
    }
    private static void inspect(Component c,String scope){
        if(!c.isVisible())return;
        // FlatLaf internal scrollbar arrows are transparent, hidden by Frame's
        // scrollbar policy, and not an actual visible text/action control.
        if(c instanceof AbstractButton&&(c.getParent() instanceof JScrollBar||c.getParent() instanceof JComboBox<?>||c.getParent() instanceof JSpinner))return;
        if(c.isEnabled()&&(c instanceof JButton||c instanceof JComboBox<?>||c instanceof JTextComponent)&&c.getForeground()!=null&&c.getBackground()!=null)
            assertTrue(ThemePalette.contrast(c.getForeground(),c.getBackground())>=4.5,()->scope+" "+c.getName()+" "+c.getForeground()+" "+c.getBackground());
        if(c instanceof Container p)for(Component child:p.getComponents())inspect(child,scope);
    }
    private static void reveal(JScrollPane scroll,JComponent control,String scope){
        assertNotNull(control,scope);assertTrue(control.isVisible(),scope);
        var viewport=scroll.getViewport();var view=(JComponent)viewport.getView();
        var bounds=SwingUtilities.convertRectangle(control.getParent(),control.getBounds(),view);
        assertTrue(bounds.width>0&&bounds.height>0&&bounds.x>=0&&bounds.y>=0&&bounds.x+bounds.width<=view.getWidth()&&bounds.y+bounds.height<=view.getHeight(),scope+" bounds="+bounds+" body="+view.getSize());
        view.scrollRectToVisible(bounds);assertTrue(viewport.getViewRect().contains(bounds),scope+" not reachable by scroll "+bounds+" viewport="+viewport.getViewRect());
    }
    private static <T extends Component>java.util.List<T> all(Component c,Class<T> type){
        var result=new java.util.ArrayList<T>();if(type.isInstance(c))result.add(type.cast(c));if(c instanceof Container p)for(Component child:p.getComponents())result.addAll(all(child,type));return result;
    }
    private static <T extends Component>T find(Component c,Class<T> type,java.util.function.Predicate<T> predicate){
        if(type.isInstance(c)&&predicate.test(type.cast(c)))return type.cast(c);if(c instanceof Container p)for(Component child:p.getComponents()){T got=find(child,type,predicate);if(got!=null)return got;}return null;
    }
    private static <T extends Component>T find(Component c,Class<T> type){
        if(type.isInstance(c))return type.cast(c);if(c instanceof Container p)for(Component child:p.getComponents()){T found=find(child,type);if(found!=null)return found;}return null;
    }
    private static void capture(Component c,String name)throws Exception{
        String destination=System.getProperty("frame.palette.snapshots","");if(destination.isBlank()||c.getWidth()<=0||c.getHeight()<=0)return;
        Path out=Path.of(destination);Files.createDirectories(out);
        var image=new BufferedImage(c.getWidth(),c.getHeight(),BufferedImage.TYPE_INT_RGB);var g=image.createGraphics();try{c.printAll(g);}finally{g.dispose();}
        ImageIO.write(image,"png",out.resolve(name+".png").toFile());
    }
    private static <T>T edt(Callable<T> task)throws Exception{var f=new FutureTask<>(task);SwingUtilities.invokeAndWait(f);return f.get();}
}