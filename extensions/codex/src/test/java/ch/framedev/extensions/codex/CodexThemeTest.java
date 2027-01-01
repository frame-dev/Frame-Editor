package ch.framedev.extensions.codex;

import ch.framedev.assistant.AssistantTranscript;
import ch.framedev.config.Yaml;
import ch.framedev.theme.Theme;
import ch.framedev.theme.ThemePalette;
import javax.swing.*;
import javax.swing.text.JTextComponent;
import java.awt.*;
import java.awt.image.BufferedImage;
import java.nio.file.*;
import java.util.List;
import java.util.concurrent.*;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class CodexThemeTest {
    @TempDir static Path home;
    @BeforeAll static void isolate(){
        System.setProperty("user.home",home.toString());
        assertTrue(Yaml.HOME.toAbsolutePath().normalize().startsWith(home.toAbsolutePath().normalize()),"No production profile permitted");
    }
    private static final List<String> THEMES=List.of("Abyss","Aurora","Cobalt","Dark","Ember","Glacier","Light","Midnight","Nord","Orchid","Parchment","Rosewater","ShadesOfPurple");
    private static Theme theme(String name)throws Exception{
        try(var in=Yaml.openResource("themes/"+name+".yml")){return new Theme(Yaml.parse(new String(in.readAllBytes(),java.nio.charset.StandardCharsets.UTF_8)));}
    }
    @Test void actualCodexPanelAndSettingsFollowAllBundledThemesWithoutConnecting()throws Exception{
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless());
        var extension=new CodexExtension();
        var ref=new java.util.concurrent.atomic.AtomicReference<JFrame>();
        var panelRef=new java.util.concurrent.atomic.AtomicReference<JPanel>();
        try{
            edt(()->{
                theme("ShadesOfPurple").install();
                var build=CodexExtension.class.getDeclaredMethod("build");build.setAccessible(true);build.invoke(extension);
                var field=CodexExtension.class.getDeclaredField("panel");field.setAccessible(true);var panel=(JPanel)field.get(extension);
                panelRef.set(panel);var fixture=new JFrame("Synthetic Codex theme check");ref.set(fixture);
                fixture.setContentPane(panel);fixture.setSize(445,800);fixture.setVisible(true);
                AssistantTranscript transcript=find(panel,AssistantTranscript.class);
                transcript.begin("Inspect fixture");transcript.appendActivity("command","Running command","mvn test");transcript.appendActivity("command","Command finished","exit 0");
                transcript.appendAnswer("**Build complete**\n\n| Check | Result |\n| --- | --- |\n| Compile | Passed |\n\n```java\nint sample=1;\n```");transcript.flush();
                return null;
            });
            for(String name:THEMES){
                Theme current=theme(name);edt(()->{current.install();SwingUtilities.updateComponentTreeUI(panelRef.get());current.paintToolPanel(panelRef.get());return null;});
                edt(()->{
                    var frame=ref.get();frame.validate();inspect(panelRef.get(),name+"/chat");
                    if(name.equals("Light")||name.equals("ShadesOfPurple")){
                        capture(frame.getRootPane(),name+"-Codex");
                        var dialog=new CodexSettingsDialog(frame,new CodexSettingsDialog.Listener(){
                            public void action(CodexSettingsDialog.Action a){}
                            public void model(String id){}public void effort(String id){}public void zoom(int percent){}
                            public void mode(boolean edit){}public void access(boolean full){}
                        });
                        dialog.setVisible(true);try{
                            var tabs=find(dialog,JTabbedPane.class);assertNotNull(tabs);
                            for(int i=0;i<tabs.getTabCount();i++){tabs.setSelectedIndex(i);dialog.validate();inspect(dialog.getContentPane(),name+"/settings/"+tabs.getTitleAt(i));capture(dialog.getRootPane(),name+"-CodexSettings-"+i);}
                        }finally{dialog.dispose();}
                        var approval=CodexUi.approval(frame,"HIGH RISK: Allow this exact command once?\nSynthetic command: mvn test");
                        approval.setModalityType(Dialog.ModalityType.MODELESS);approval.setVisible(true);
                        try{approval.validate();inspect(approval.getContentPane(),name+"/approval");assertEquals("Deny",approval.getRootPane().getDefaultButton().getText());capture(approval.getRootPane(),name+"-CodexApproval");}finally{approval.dispose();}
                    }
                    return null;
                });
            }
        }finally{edt(()->{if(ref.get()!=null)ref.get().dispose();extension.close();return null;});}
    }
    private static void inspect(Component c,String scope){
        if(!c.isVisible())return;
        // FlatLaf internal scrollbar arrows are transparent, hidden by Frame's
        // scrollbar policy, and not an actual visible text/action control.
        if(c instanceof AbstractButton&&(c.getParent() instanceof JScrollBar||c.getParent() instanceof JComboBox<?>||c.getParent() instanceof JSpinner))return;
        if(c.isEnabled()&&(c instanceof JButton||c instanceof JComboBox<?>||c instanceof JTextComponent)&&c.getForeground()!=null&&c.getBackground()!=null)
            assertTrue(ThemePalette.contrast(c.getForeground(),c.getBackground())>=4.5,()->scope+" "+c.getClass().getName()+" "+c.getName()+" opaque="+(c instanceof JComponent j&&j.isOpaque())+" parent="+(c.getParent()==null?null:c.getParent().getBackground())+" "+c.getForeground()+" "+c.getBackground());
        if(c instanceof Container p)for(Component child:p.getComponents())inspect(child,scope);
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
    private static <T>T edt(Callable<T> c)throws Exception{var f=new FutureTask<>(c);SwingUtilities.invokeAndWait(f);return f.get();}
}