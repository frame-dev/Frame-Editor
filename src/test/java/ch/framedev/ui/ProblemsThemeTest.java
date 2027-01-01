package ch.framedev.ui;

import ch.framedev.config.Yaml;
import ch.framedev.theme.Theme;
import ch.framedev.theme.ThemePalette;
import javax.swing.*;
import java.awt.*;
import java.awt.image.BufferedImage;
import java.nio.file.*;
import java.util.List;
import java.util.concurrent.*;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class ProblemsThemeTest {
    @TempDir static Path home;
    @BeforeAll static void isolated()throws Exception{
        System.setProperty("user.home",home.toString());
        assertTrue(Yaml.HOME.toAbsolutePath().normalize().startsWith(home.toAbsolutePath().normalize()),"Never use the production profile");
        Yaml.install();Path path=Yaml.HOME.resolve("settings.yml");var settings=Yaml.read(path);
        settings.data().put("languageServers",false);settings.data().put("autoUpdateLanguageServers",false);
        settings.data().put("autoUpdateExtensions",false);settings.data().put("restoreSession",false);
        Files.writeString(path,settings.dump());
    }
    static Theme theme(String name)throws Exception{
        try(var in=Yaml.openResource("themes/"+name+".yml")){return new Theme(Yaml.parse(new String(in.readAllBytes(),java.nio.charset.StandardCharsets.UTF_8)));}
    }
    @Test void detachedClassicControlsAreRethemedBeforeLateOpenAndDockResize()throws Exception{
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless());
        var editorRef=new java.util.concurrent.atomic.AtomicReference<Editor>();
        try{
            edt(()->{
                UIManager.setLookAndFeel(UIManager.getCrossPlatformLookAndFeelClassName());
                var editor=new Editor(new String[0]);editorRef.set(editor);
                editor.setAutoRequestFocus(false);editor.setFocusableWindowState(false);editor.setSize(1240,790);editor.addNotify();editor.validate();assertFalse(editor.isShowing());
                // Problems was built while the Editor fields were initializing.
                // Open it only after a real dark look-and-feel has installed.
                Theme t=theme("ShadesOfPurple");editor.config.theme=t;editor.apply(t);
                editor.actions.get("problems").actionPerformed(null);editor.validate();return null;
            });
            for(String name:List.of("ShadesOfPurple","Light","Nord","ShadesOfPurple")){
                Theme t=theme(name);
                edt(()->{var e=editorRef.get();e.config.theme=t;e.apply(t);return null;});
                for(var dock:List.of(DockManager.Position.BOTTOM,DockManager.Position.LEFT)){
                    edt(()->{
                        var e=editorRef.get();var panel=e.code.problemsPanel();
                        e.terminals.docks.move(panel,dock);e.validate();return null;
                    });
                    edt(()->{
                        var e=editorRef.get();var panel=e.code.problemsPanel();e.validate();
                        var header=panel.getColumnHeader().getView();assertNotNull(header);
                        var severity=OfficialExtensionBrowserTest.find(header,JComboBox.class,"problemsSeverity");
                        var filter=OfficialExtensionBrowserTest.find(header,JTextField.class,"problemsFilter");
                        var current=OfficialExtensionBrowserTest.find(header,JCheckBox.class,"problemsCurrentFile");
                        var go=OfficialExtensionBrowserTest.find(header,JButton.class,"problemsGoTo");
                        var fix=OfficialExtensionBrowserTest.find(header,JButton.class,"problemsQuickFix");
                        var count=OfficialExtensionBrowserTest.find(header,JLabel.class,"problemsCount");
                        assertNotNull(count);
                        for(JComponent c:List.of(severity,filter,current,go,fix,count)){
                            assertTrue(c.getUI().getClass().getName().startsWith("com.formdev.flatlaf."),name+"/"+dock+" classic delegate: "+c.getUI());
                            assertTrue(c.getWidth()>0&&c.getHeight()>0,"Control is not visible "+c.getName());
                            assertTrue(c.getX()+c.getWidth()<=c.getParent().getWidth(),"Control clipped horizontally "+c.getName());
                            assertTrue(c.getY()+c.getHeight()<=c.getParent().getHeight(),"Control clipped vertically "+c.getName());
                            if(c.isEnabled())assertTrue(ThemePalette.contrast(c.getForeground(),c.getBackground())>=4.5,
                                    name+"/"+dock+" low contrast "+c.getName()+" "+c.getForeground()+" "+c.getBackground());
                        }
                        assertFalse(go.isEnabled());assertFalse(fix.isEnabled());assertTrue(count.getText().startsWith("0 of 0"));
                        severity.setSelectedIndex(1);current.doClick();assertTrue(current.isSelected());
                        current.doClick();severity.setSelectedIndex(0);
                        assertFalse(panel.getHorizontalScrollBar().isVisible());
                        capture(panel,name+"-Problems-"+dock);
                        return null;
                    });
                }
            }
        }finally{if(editorRef.get()!=null)edt(()->{editorRef.get().dispose();return null;});}
    }
    private static void capture(Component component,String name)throws Exception{
        String destination=System.getProperty("frame.palette.snapshots","");if(destination.isBlank()||component.getWidth()<=0||component.getHeight()<=0)return;
        var out=Path.of(destination);Files.createDirectories(out);var image=new BufferedImage(component.getWidth(),component.getHeight(),BufferedImage.TYPE_INT_RGB);
        var g=image.createGraphics();try{component.printAll(g);}finally{g.dispose();}ImageIO.write(image,"png",out.resolve(name+".png").toFile());
    }
    private static <T>T edt(Callable<T> task)throws Exception{FutureTask<T> f=new FutureTask<>(task);SwingUtilities.invokeAndWait(f);return f.get();}
}