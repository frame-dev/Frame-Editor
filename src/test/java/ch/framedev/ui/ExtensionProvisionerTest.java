package ch.framedev.ui;

import ch.framedev.config.Yaml;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import javax.swing.*;
import javax.tools.ToolProvider;
import java.awt.GraphicsEnvironment;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.*;
import java.util.jar.*;
import static org.junit.jupiter.api.Assertions.*;

class ExtensionProvisionerTest {
    @TempDir static Path home;
    private static <T>T edt(Callable<T> callback)throws Exception {
        var task=new FutureTask<>(callback);SwingUtilities.invokeAndWait(task);return task.get();
    }
    private static Notifications.Notice await(Editor editor,String title)throws Exception{
        long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(10);
        while(System.nanoTime()<deadline){
            var notice=edt(()->editor.notifications.history().stream().filter(n->title.equals(n.title())).findFirst().orElse(null));
            if(notice!=null)return notice;
            Thread.sleep(50);
        }
        fail("Missing notification "+title);return null;
    }
    @Test void provisionerRespectsToggleRunsOffEdtAndCanRetry()throws Exception {
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless());
        var compiler=ToolProvider.getSystemJavaCompiler();Assumptions.assumeTrue(compiler!=null);
        String original=System.getProperty("user.home");
        try{System.setProperty("user.home",home.toString());Yaml.install();}
        finally{System.setProperty("user.home",original);}
        Path directory=Files.createDirectories(Yaml.HOME.resolve("extensions"));
        Path classes=Files.createDirectory(home.resolve("classes"));
        Path source=Files.writeString(home.resolve("Fixture.java"),"""
                package sample;
                import ch.framedev.extensions.*;
                public class Fixture implements FrameExtension {
                    public String id(){return "fixture.provision";}
                    public String name(){return "Fixture";}
                    public void activate(ExtensionContext context){
                        context.registerProvisioner("dependency","Fixture dependency",()->{
                            if(javax.swing.SwingUtilities.isEventDispatchThread())throw new AssertionError("EDT");
                            int count=Integer.parseInt(System.getProperty("frame.test.provision.attempts","0"))+1;
                            System.setProperty("frame.test.provision.attempts",String.valueOf(count));
                            if(count==1)throw new java.io.IOException("fixture retry");
                        });
                    }
                }
                """);
        assertEquals(0,compiler.run(null,null,null,"--release","25","-cp",System.getProperty("java.class.path"),"-d",classes.toString(),source.toString()));
        try(var jar=new JarOutputStream(Files.newOutputStream(directory.resolve("fixture.jar")))){
            jar.putNextEntry(new JarEntry("sample/Fixture.class"));Files.copy(classes.resolve("sample/Fixture.class"),jar);jar.closeEntry();
            jar.putNextEntry(new JarEntry("META-INF/services/ch.framedev.extensions.FrameExtension"));
            jar.write("sample.Fixture".getBytes(StandardCharsets.UTF_8));jar.closeEntry();
        }
        Editor editor=edt(()->{var frame=new Editor(new String[0]);frame.setVisible(true);return frame;});
        try{
            var field=Editor.class.getDeclaredField("extensions");field.setAccessible(true);var host=(ExtensionHost)field.get(editor);
            edt(()->{editor.config.settings.data().put("autoUpdateLanguageServers",false);host.enableExtension("fixture.jar");return null;});
            assertNull(System.getProperty("frame.test.provision.attempts"));
            assertTrue(edt(()->editor.notifications.history().stream().anyMatch(n->n.title().equals("Extension enabled")&&n.message().equals("fixture.jar"))));
            edt(()->{editor.config.settings.data().put("autoUpdateLanguageServers",true);editor.refreshLanguageSupport();assertTrue(editor.toolSetupStatus.isVisible());assertTrue(editor.toolSetupStatus.getToolTipText().contains("Fixture dependency"));return null;});
            var notice=await(editor,"Fixture dependency setup failed");
            assertFalse(edt(()->editor.toolSetupStatus.isVisible()));
            assertEquals("fixture retry",notice.message());assertEquals("Retry",notice.actionLabel());
            edt(()->{notice.action().run();return null;});
            await(editor,"Fixture dependency");
            assertEquals("2",System.getProperty("frame.test.provision.attempts"));
            edt(()->{host.disableExtension("fixture.jar");notice.action().run();return null;});
            Thread.sleep(150);
            assertEquals("2",System.getProperty("frame.test.provision.attempts"));
        }finally{edt(()->{editor.dispose();return null;});System.clearProperty("frame.test.provision.attempts");}
    }
}
