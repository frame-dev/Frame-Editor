package ch.framedev.ui;

import ch.framedev.config.Yaml;
import ch.framedev.editor.SourceFormatter;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.io.TempDir;
import javax.swing.*;
import javax.tools.ToolProvider;
import java.awt.GraphicsEnvironment;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.*;
import java.util.jar.*;
import static org.junit.jupiter.api.Assertions.*;

@EnabledIfSystemProperty(named="frame.live.extension.activation",matches="true")
class FormatterActivationSmokeTest {
    @TempDir static Path home;
    private static <T>T edt(Callable<T> callback)throws Exception {
        var task=new FutureTask<>(callback);SwingUtilities.invokeAndWait(task);return task.get();
    }
    @Test void formatterExtensionPreparesRuffBeforeDocumentOrFormat()throws Exception {
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless());
        var compiler=ToolProvider.getSystemJavaCompiler();Assumptions.assumeTrue(compiler!=null);
        String original=System.getProperty("user.home");
        try{System.setProperty("user.home",home.toString());Yaml.install();}
        finally{System.setProperty("user.home",original);}
        Path directory=Files.createDirectories(Yaml.HOME.resolve("extensions"));
        Path classes=Files.createDirectory(home.resolve("classes"));
        Path source=Path.of("extensions/python-formatting/src/main/java/ch/framedev/extensions/pythonformat/PythonFormatting.java");
        assertEquals(0,compiler.run(null,null,null,"--release","25","-cp",System.getProperty("java.class.path"),"-d",classes.toString(),source.toString()));
        try(var jar=new JarOutputStream(Files.newOutputStream(directory.resolve("python-formatting.jar")));var files=Files.walk(classes)){
            for(Path f:files.filter(Files::isRegularFile).toList()){
                jar.putNextEntry(new JarEntry(classes.relativize(f).toString().replace('\\','/')));Files.copy(f,jar);jar.closeEntry();
            }
            jar.putNextEntry(new JarEntry("META-INF/services/ch.framedev.extensions.FrameExtension"));
            jar.write("ch.framedev.extensions.pythonformat.PythonFormatting".getBytes(StandardCharsets.UTF_8));jar.closeEntry();
        }
        Editor editor=edt(()->{var frame=new Editor(new String[0]);frame.setVisible(true);return frame;});
        try{
            var f=Editor.class.getDeclaredField("extensions");f.setAccessible(true);var host=(ExtensionHost)f.get(editor);
            assertNull(edt(editor::current));
            edt(()->{host.enableExtension("python-formatting.jar");return null;});
            boolean ready=false;long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(130);
            while(System.nanoTime()<deadline){
                ready=edt(()->editor.notifications.history().stream().anyMatch(n->n.title().equals("Python Formatting (Ruff)")&&!n.error()));
                if(ready)break;
                var failure=edt(()->editor.notifications.history().stream().filter(n->n.title().equals("Python Formatting (Ruff) setup failed")).findFirst().orElse(null));
                if(failure!=null)fail(failure.message());
                Thread.sleep(300);
            }
            assertTrue(ready,"Ruff provisioner did not complete");
            assertNull(edt(editor::current));
            // Do not allow lazy installation: format must already be available from activation.
            String result=SourceFormatter.pythonFormat("def foo(x,y):\n return x+y\n",false);
            assertTrue(result.contains("def foo(x, y):"));assertTrue(result.contains("    return x + y"));
            assertEquals(1,edt(()->editor.formatters("python").size()));
            edt(()->{host.disableExtension("python-formatting.jar");return null;});
            assertTrue(edt(()->editor.formatters("python").isEmpty()));
            System.out.println("EAGER RUFF ACTIVATION AND FORMATTING VERIFIED");
        }finally{edt(()->{editor.dispose();return null;});}
    }
}
