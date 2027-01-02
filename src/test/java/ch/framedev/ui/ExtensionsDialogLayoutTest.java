package ch.framedev.ui;

import ch.framedev.config.Yaml;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import javax.swing.*;
import javax.tools.ToolProvider;
import java.awt.*;
import java.awt.event.WindowEvent;
import java.nio.file.*;
import java.util.concurrent.FutureTask;
import java.util.concurrent.Callable;
import java.util.jar.*;
import static org.junit.jupiter.api.Assertions.*;

class ExtensionsDialogLayoutTest {
    @TempDir static Path home;
    static String prior;
    @BeforeAll static void isolated()throws Exception{
        prior=System.getProperty("user.home");System.setProperty("user.home",home.toString());
        assertEquals(home.resolve(".framedev/editor").toAbsolutePath().normalize(),Yaml.HOME.toAbsolutePath().normalize());
        Yaml.install();
        var settings=Yaml.HOME.resolve("settings.yml");
        Files.writeString(settings,Files.readString(settings).replace("autoUpdateExtensions: true","autoUpdateExtensions: false")
                .replace("languageServers: true","languageServers: false"));
    }
    @AfterAll static void restore(){System.setProperty("user.home",prior);}
    private static <T>T edt(Callable<T> operation)throws Exception{var f=new FutureTask<>(operation);SwingUtilities.invokeAndWait(f);return f.get();}
    private static void reachable(JDialog dialog,JButton button){
        assertNotNull(button);assertTrue(button.isShowing(),button.getText());
        Rectangle visible=button.getVisibleRect();
        assertTrue(visible.contains(button.getWidth()/2,button.getHeight()/2),
                button.getText()+" clipped: dialog="+dialog.getSize()+", button="+button.getBounds()+", visible="+visible);
        Point point=SwingUtilities.convertPoint(button,button.getWidth()/2,button.getHeight()/2,dialog.getContentPane());
        assertSame(button,SwingUtilities.getDeepestComponentAt(dialog.getContentPane(),point.x,point.y),
                "A native user must be able to reach "+button.getText());
    }
    private static void inDialog(Editor editor,java.util.function.Consumer<JDialog> interaction)throws Exception{
        edt(()->{
            var problem=new java.util.concurrent.atomic.AtomicReference<Throwable>();
            var timer=new javax.swing.Timer(80,null);
            timer.addActionListener(event->{var dialog=ExtensionSettingsTest.dialog("Extensions");if(dialog==null)return;timer.stop();
                try{interaction.accept(dialog);}catch(Throwable failure){problem.set(failure);}finally{if(dialog.isShowing())dialog.dispose();}
            });timer.start();
            var watchdog=new javax.swing.Timer(8000,event->{problem.set(new AssertionError("Extensions dialog timed out"));var dialog=ExtensionSettingsTest.dialog("Extensions");if(dialog!=null)dialog.dispose();});
            watchdog.setRepeats(false);watchdog.start();
            editor.actions.get("extensions").actionPerformed(null);
            timer.stop();watchdog.stop();if(problem.get()!=null)throw new AssertionError(problem.get());return null;
        });
    }
    @Test void realNativeExtensionsButtonRowKeepsEnableDisableAndCloseReachable()throws Exception{
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless());
        var editor=edt(()->{var e=new Editor(new String[0]);e.setVisible(true);return e;});
        try{
            inDialog(editor,dialog->{
                dialog.setSize(760,420);dialog.validate();
                for(String label:new String[]{"Language Extensions","Check updates","Replace with official release","Validate local JAR","Install JAR",
                        "Extension settings","Uninstall","Enable","Disable","Close"})reachable(dialog,ExtensionSettingsTest.button(dialog,label));
                dialog.setSize(620,360);dialog.validate();
                for(String label:new String[]{"Enable","Disable","Close"})reachable(dialog,ExtensionSettingsTest.button(dialog,label));
                ExtensionSettingsTest.button(dialog,"Close").doClick();
                assertFalse(dialog.isDisplayable());
            });
        }finally{edt(()->{editor.dispose();return null;});}
    }

    @Test void realReviewedEnableDisableAndAllClosePaths(@TempDir Path root)throws Exception{
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless());
        var compiler=ToolProvider.getSystemJavaCompiler();assertNotNull(compiler);
        Path classes=Files.createDirectory(root.resolve("classes"));
        Path source=Files.writeString(root.resolve("Plugin.java"),"""
            package sample;
            import ch.framedev.extensions.*;
            public class Plugin implements FrameExtension {
                public String id(){return "fixture.dialog";}
                public String name(){return "Native dialog fixture";}
                public void activate(ExtensionContext c){c.registerCommand("probe","Dialog probe",()->c.status("fixture enabled"));}
            }
            """);
        assertEquals(0,compiler.run(null,null,null,"--release","25","-cp",System.getProperty("java.class.path"),"-d",classes.toString(),source.toString()));
        Path jar=Files.createDirectories(Yaml.HOME.resolve("extensions")).resolve("native-dialog-fixture.jar");
        Path candidate=root.resolve("candidate.jar");
        try(var out=new JarOutputStream(Files.newOutputStream(jar))){
            out.putNextEntry(new JarEntry("sample/Plugin.class"));Files.copy(classes.resolve("sample/Plugin.class"),out);out.closeEntry();
            out.putNextEntry(new JarEntry("META-INF/services/ch.framedev.extensions.FrameExtension"));out.write("sample.Plugin".getBytes());out.closeEntry();
        }
        Files.move(jar,candidate);
        Editor editor=edt(()->{var e=new Editor(new String[0]);e.open(null);e.current().area.setText("unsaved content");e.setVisible(true);return e;});
        try{
            inDialog(editor,dialog->{
                var report=new java.util.concurrent.atomic.AtomicReference<String>();
                var choose=new javax.swing.Timer(50,null);
                choose.addActionListener(e->{
                    for(Window w:Window.getWindows())if(w instanceof JDialog d&&d.isShowing()){
                        var picker=ExtensionSettingsTest.find(d,JFileChooser.class,c->true);
                        if(picker!=null){picker.setSelectedFile(candidate.toFile());picker.approveSelection();return;}
                        if(d.getTitle().equals("Extension JAR validation")){
                            var pane=ExtensionSettingsTest.find(d,JOptionPane.class,p->true);
                            report.set(String.valueOf(pane.getMessage()));pane.setValue(JOptionPane.OK_OPTION);choose.stop();return;
                        }
                    }
                });choose.start();
                var timeout=new javax.swing.Timer(5000,e->{for(Window w:Window.getWindows())if(w instanceof JDialog d&&d.isShowing()&&d!=dialog)d.dispose();});timeout.setRepeats(false);timeout.start();
                try{ExtensionSettingsTest.button(dialog,"Validate local JAR").doClick();}finally{choose.stop();timeout.stop();}
                assertNotNull(report.get());assertTrue(report.get().contains("Code has NOT been executed or trusted"));
                assertFalse(Files.exists(jar));
                // Exercise the actual Install JAR picker; the candidate is copied but not enabled.
                var install=new javax.swing.Timer(50,null);
                install.addActionListener(e->{for(Window w:Window.getWindows())if(w instanceof JDialog d&&d.isShowing()){
                    var picker=ExtensionSettingsTest.find(d,JFileChooser.class,c->true);if(picker!=null){picker.setSelectedFile(candidate.toFile());picker.approveSelection();install.stop();return;}
                }});install.start();timeout.start();
                try{ExtensionSettingsTest.button(dialog,"Install JAR").doClick();}finally{install.stop();timeout.stop();}
                assertTrue(Files.exists(Yaml.HOME.resolve("extensions/candidate.jar")));
                var list=ExtensionSettingsTest.find(dialog,JList.class,l->"Installed extensions".equals(l.getAccessibleContext().getAccessibleName()));
                assertNotNull(list);list.setSelectedValue(candidate.getFileName().toString(),true);
                String action="extension.fixture.dialog.probe";assertFalse(editor.actions.containsKey(action));
                var enable=ExtensionSettingsTest.button(dialog,"Enable");reachable(dialog,enable);
                var confirm=new javax.swing.Timer(50,null);
                confirm.addActionListener(e->{var trust=ExtensionSettingsTest.dialog("Trust extension");if(trust==null)return;confirm.stop();
                    var pane=ExtensionSettingsTest.find(trust,JOptionPane.class,p->true);assertNotNull(pane);pane.setValue(JOptionPane.YES_OPTION);
                });confirm.start();
                try{enable.doClick();}finally{confirm.stop();}
                assertTrue(editor.actions.containsKey(action));editor.actions.get(action).actionPerformed(null);
                assertEquals("fixture enabled",editor.status.getText());assertTrue(dialog.isShowing());
                var disable=ExtensionSettingsTest.button(dialog,"Disable");reachable(dialog,disable);disable.doClick();
                assertFalse(editor.actions.containsKey(action));assertEquals("unsaved content",editor.current().area.getText());assertTrue(editor.current().dirty);
                var rootPane=dialog.getRootPane();
                Object binding=rootPane.getInputMap(JComponent.WHEN_IN_FOCUSED_WINDOW).get(KeyStroke.getKeyStroke(java.awt.event.KeyEvent.VK_ESCAPE,0));
                assertNotNull(binding);var close=rootPane.getActionMap().get(binding);assertNotNull(close);
                close.actionPerformed(new java.awt.event.ActionEvent(dialog,0,"escape"));
                assertFalse(dialog.isDisplayable());
            });
            inDialog(editor,dialog->{
                dialog.dispatchEvent(new WindowEvent(dialog,WindowEvent.WINDOW_CLOSING));
                assertFalse(dialog.isDisplayable(),"Window manager close must dispose rather than leave a hidden modal");
            });
        }finally{edt(()->{editor.dispose();return null;});Files.deleteIfExists(Yaml.HOME.resolve("extensions/candidate.jar"));Files.deleteIfExists(jar);}
    }
}
