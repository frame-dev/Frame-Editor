package ch.framedev.ui;

import ch.framedev.config.Yaml;
import ch.framedev.extensions.ExtensionContext;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

import javax.swing.*;
import javax.tools.ToolProvider;
import java.awt.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.concurrent.FutureTask;
import java.util.concurrent.atomic.AtomicReference;
import java.util.jar.*;
import static org.junit.jupiter.api.Assertions.*;

class ExtensionConfigurationTest {
    @TempDir static Path home;
    private static final String OPEN="frame.test.configuration.open",CLOSE="frame.test.configuration.close";
    @BeforeAll static void config()throws Exception{
        String old=System.getProperty("user.home");
        try{System.setProperty("user.home",home.toString());Yaml.install();}
        finally{System.setProperty("user.home",old);}
    }

    @Test void configurationMethodsAreAdditive()throws Exception{
        assertTrue(ExtensionContext.class.getMethod("registerConfiguration",String.class,String.class,ExtensionContext.ConfigurationFactory.class).isDefault());
        assertTrue(ExtensionContext.class.getMethod("showConfiguration",String.class).isDefault());
        assertThrows(NullPointerException.class,()->new ExtensionContext.ConfigurationPage(null));
    }

    @Test void realJarCustomPanelOpensFromSettingsAndCommandAndClosesWithOwnership(@TempDir Path root)throws Exception{
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless());
        Assumptions.assumeTrue(ToolProvider.getSystemJavaCompiler()!=null);
        Path directory=Files.createDirectory(root.resolve("extensions"));
        Path source=Files.writeString(root.resolve("ConfigPlugin.java"),"""
                package sample;
                import javax.swing.*;
                import ch.framedev.extensions.*;
                public final class ConfigPlugin implements FrameExtension {
                    public String id(){return "configfixture";}
                    public String name(){return "Fixture";}
                    private static void add(String key){System.setProperty(key,Integer.toString(Integer.getInteger(key,0)+1));}
                    public void activate(ExtensionContext context){
                        context.registerConfiguration("custom","Custom settings",()->{
                            add("frame.test.configuration.open");
                            var panel=new JPanel();
                            var field=new JTextField(context.readSetting("value").orElse("default"),12);
                            field.setName("customValue");panel.add(field);
                            var save=new JButton("Save fixture");save.addActionListener(event->{
                                try{context.writeSetting("value",field.getText());}
                                catch(java.io.IOException e){throw new IllegalStateException(e);}
                            });
                            panel.add(save);
                            return new ExtensionContext.ConfigurationPage(panel,()->add("frame.test.configuration.close"));
                        });
                        context.registerCommand("configure","Configure fixture",()->context.showConfiguration("custom"));
                    }
                }
                """);
        Path classes=Files.createDirectory(root.resolve("classes"));
        assertEquals(0,ToolProvider.getSystemJavaCompiler().run(null,null,null,"--release","25","-cp",
                System.getProperty("java.class.path"),"-d",classes.toString(),source.toString()));
        Path jar=directory.resolve("fixture.jar");
        try(var archive=new JarOutputStream(Files.newOutputStream(jar))){
            archive.putNextEntry(new JarEntry("sample/ConfigPlugin.class"));Files.copy(classes.resolve("sample/ConfigPlugin.class"),archive);archive.closeEntry();
            archive.putNextEntry(new JarEntry("META-INF/services/ch.framedev.extensions.FrameExtension"));
            archive.write("sample.ConfigPlugin".getBytes(StandardCharsets.UTF_8));archive.closeEntry();
        }
        System.clearProperty(OPEN);System.clearProperty(CLOSE);
        try{
            FutureTask<Void> task=new FutureTask<>(()->{
                var editor=new Editor(new String[0]);
                try(var host=new ExtensionHost(editor,directory)){
                    host.start();host.enableExtension("fixture.jar");
                    assertEquals(0,Integer.getInteger(OPEN,0),"Factory must be lazy");
                    var problem=new AtomicReference<Throwable>();
                    var driver=new javax.swing.Timer(100,null);
                    driver.addActionListener(event->{
                        for(Window window:editor.getOwnedWindows())if(window instanceof JDialog manager&&manager.isShowing()&&manager.getTitle().equals("Extensions")){
                            driver.stop();
                            try{
                                var list=find(manager,JList.class,c->c.getModel().getSize()>0);
                                assertNotNull(list);list.setSelectedValue("fixture.jar",true);
                                var button=find(manager,JButton.class,b->b.getText().equals("Extension settings"));
                                assertNotNull(button);button.doClick();
                                JDialog first=window();
                                assertNotNull(first);assertTrue(first.isShowing());assertSame(manager,first.getOwner());
                                var field=find(first,JTextField.class,f->"customValue".equals(f.getName()));
                                assertNotNull(field);field.setText("saved");
                                find(first,JButton.class,b->b.getText().equals("Save fixture")).doClick();
                                find(first,JButton.class,b->b.getText().equals("Close")).doClick();
                                assertFalse(first.isDisplayable());
                            }catch(Throwable e){problem.set(e);}
                            finally{manager.dispose();}
                        }
                    });
                    driver.setRepeats(true);driver.start();host.show();driver.stop();
                    if(problem.get()!=null)throw new AssertionError(problem.get());
                    assertEquals(1,Integer.getInteger(OPEN,0));assertEquals(1,Integer.getInteger(CLOSE,0));
                    var command=editor.actions.get("extension.configfixture.configure");
                    assertNotNull(command);command.actionPerformed(null);
                    JDialog second=window();assertNotNull(second);
                    assertEquals("saved",find(second,JTextField.class,f->"customValue".equals(f.getName())).getText());
                    command.actionPerformed(null);
                    assertSame(second,window());assertEquals(2,Integer.getInteger(OPEN,0));
                    host.createProfile("Without extension",false);
                    assertFalse(second.isDisplayable());assertEquals(2,Integer.getInteger(CLOSE,0));
                    command.actionPerformed(null);assertNull(window()); // A stale command cannot reopen it.
                    host.selectProfile("Default");
                    editor.actions.get("extension.configfixture.configure").actionPerformed(null);
                    JDialog third=window();assertNotNull(third);
                    host.uninstallExtension("fixture.jar");
                    assertFalse(third.isDisplayable());assertEquals(3,Integer.getInteger(CLOSE,0));
                    assertNull(window());assertFalse(Files.exists(jar));
                } finally { editor.dispose(); }
                return null;
            });
            SwingUtilities.invokeAndWait(task);task.get();
        } finally {System.clearProperty(OPEN);System.clearProperty(CLOSE);}
    }

    private static JDialog window(){
        for(Window window:Window.getWindows())if(window instanceof JDialog dialog&&dialog.isDisplayable()
                &&"extensionConfiguration.configfixture.custom".equals(dialog.getName()))return dialog;
        return null;
    }
    private static <T extends Component>T find(Container parent,Class<T> type,java.util.function.Predicate<T> predicate){
        for(Component child:parent.getComponents()){
            if(type.isInstance(child)&&predicate.test(type.cast(child)))return type.cast(child);
            if(child instanceof Container nested){T found=find(nested,type,predicate);if(found!=null)return found;}
        }
        return null;
    }
}
