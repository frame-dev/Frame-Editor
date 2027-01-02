package ch.framedev.ui;

import ch.framedev.extensions.ExtensionConsole;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import javax.swing.*;
import java.awt.*;
import java.nio.file.*;
import java.util.*;
import java.util.List;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.jupiter.api.Assertions.*;

class ExtensionConsoleTest {
    private static <T>T edt(Callable<T> task)throws Exception {var f=new FutureTask<>(task);SwingUtilities.invokeAndWait(f);return f.get();}
    private static <T extends Component>T find(Container root,Class<T> type,String name){
        for(Component c:root.getComponents()){if(type.isInstance(c)&&name.equals(c.getName()))return type.cast(c);if(c instanceof Container child){var found=find(child,type,name);if(found!=null)return found;}}return null;
    }
    private static ExtensionConsole.ProcessSpec spec(Path root,String mode){
        String java=Path.of(System.getProperty("java.home"),"bin",System.getProperty("os.name").startsWith("Windows")?"java.exe":"java").toString();
        return new ExtensionConsole.ProcessSpec(List.of(java,"-cp",System.getProperty("java.class.path"),Child.class.getName(),mode),root,Map.of("FRAME_CONSOLE_FIXTURE","yes"));
    }
    @Test void actualConsoleInputOutputAndOwnedCancellation(@TempDir Path root)throws Exception{
        var closed=new AtomicInteger();var panel=edt(()->new ExtensionConsolePanel(closed::incrementAndGet));
        try{
            panel.append("x".repeat(500000));panel.append("TAIL");panel.status("Ready");panel.progress(50,"Half");
            var output=edt(()->find(panel,JTextArea.class,"extensionConsoleOutput"));
            assertEquals(ExtensionConsolePanel.LIMIT,edt(()->output.getDocument().getLength()));assertTrue(edt(()->output.getText().endsWith("TAIL")));
            var received=new LinkedBlockingQueue<String>();var subscription=panel.onInput(received::add);
            var result=panel.launch(spec(root,"echo"));
            assertTrue(panel.launch(spec(root,"echo")).isCompletedExceptionally());
            edt(()->{var input=find(panel,JTextField.class,"extensionConsoleInput");input.setText("hello from UI");input.postActionEvent();return null;});
            assertEquals("hello from UI",received.poll(2,TimeUnit.SECONDS));
            assertEquals(0,result.get(12,TimeUnit.SECONDS));assertTrue(edt(()->output.getText().contains("echo:hello from UI:yes")));
            subscription.close();
            var longProcess=panel.launch(spec(root,"wait"));
            long pid=awaitPid(output);assertTrue(ProcessHandle.of(pid).orElseThrow().isAlive());
            panel.stop();
            assertThrows(ExecutionException.class,()->longProcess.get(12,TimeUnit.SECONDS));
            assertFalse(panel.running());assertFalse(ProcessHandle.of(pid).map(ProcessHandle::isAlive).orElse(false));
            panel.close();edt(()->null);assertEquals(1,closed.get());
            assertTrue(panel.launch(spec(root,"echo")).isCompletedExceptionally());assertFalse(panel.sendInput("ignored"));
        }finally{panel.close();}
    }
    @Test void rootExitAndStopRetireObservedChildWithoutTouchingUnrelatedProcess(@TempDir Path root)throws Exception{
        var panel=edt(()->new ExtensionConsolePanel(()->{}));
        var unrelated=new ProcessBuilder(spec(root,"wait").command()).directory(root.toFile()).start();
        try{
            var output=edt(()->find(panel,JTextArea.class,"extensionConsoleOutput"));
            var normal=panel.launch(spec(root,"spawn-exit"));
            long descendant=awaitChildPid(output);
            assertTrue(ProcessHandle.of(descendant).orElseThrow().isAlive());
            assertEquals(0,normal.get(12,TimeUnit.SECONDS));
            assertFalse(ProcessHandle.of(descendant).map(ProcessHandle::isAlive).orElse(false),"Observed orphan must be retired on normal root exit");
            assertTrue(unrelated.isAlive(),"Unrelated process must survive console cleanup");
            edt(()->{output.setText("");return null;});
            var stopped=panel.launch(spec(root,"spawn-wait"));
            long second=awaitChildPid(output);
            assertTrue(ProcessHandle.of(second).orElseThrow().isAlive());
            panel.stop();
            assertThrows(ExecutionException.class,()->stopped.get(12,TimeUnit.SECONDS));
            assertFalse(ProcessHandle.of(second).map(ProcessHandle::isAlive).orElse(false),"Stop must retire its actual descendant");
            assertTrue(unrelated.isAlive());
        }finally{panel.close();unrelated.destroyForcibly();unrelated.waitFor(5,TimeUnit.SECONDS);}
    }
    private static long awaitChildPid(JTextArea output)throws Exception{
        long end=System.nanoTime()+TimeUnit.SECONDS.toNanos(10);
        while(System.nanoTime()<end){
            String text=edt(output::getText);
            var match=java.util.regex.Pattern.compile("CHILD_PID=(\\d+)").matcher(text);
            if(match.find())return Long.parseLong(match.group(1));
            Thread.sleep(20);
        }
        fail("Owned descendant never started");return -1;
    }

    @Test void thirdPartyJarConsoleClosesOnDisableWithoutRemovingOtherTools(@TempDir Path fixture)throws Exception{
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless());
        var compiler=javax.tools.ToolProvider.getSystemJavaCompiler();Assumptions.assumeTrue(compiler!=null);
        String original=System.getProperty("user.home");
        Path home=Files.createDirectory(fixture.resolve("home"));
        try{System.setProperty("user.home",home.toString());ch.framedev.config.Yaml.install();}
        finally{System.setProperty("user.home",original);}
        assertTrue(ch.framedev.config.Yaml.HOME.startsWith(home),"Isolated home required");
        Path extensionDirectory=Files.createDirectories(ch.framedev.config.Yaml.HOME.resolve("extensions"));
        Path classes=Files.createDirectory(fixture.resolve("classes"));
        Path source=Files.writeString(fixture.resolve("Demo.java"),"""
            package sample;
            import ch.framedev.extensions.*;
            import java.nio.file.*;
            import java.util.*;
            public class Demo implements FrameExtension {
                public String id(){return "console.sample";}
                public String name(){return "Console sample";}
                public void activate(ExtensionContext c){
                    c.registerCommand("open","Open owned console",()->{
                        var console=c.openConsole("demo","Demo");
                        console.append("third-party public API");
                    });
                    c.registerCommand("side","Open side console",()->c.openConsole("side","Side",ExtensionContext.DockPosition.LEFT).append("side console"));
                }
            }
            """);
        assertEquals(0,compiler.run(null,null,null,"--release","25","-cp",System.getProperty("java.class.path"),"-d",classes.toString(),source.toString()));
        Path jarPath=extensionDirectory.resolve("console.jar");
        try(var jar=new java.util.jar.JarOutputStream(Files.newOutputStream(jarPath));var files=Files.walk(classes)){
            for(Path f:files.filter(Files::isRegularFile).toList()){jar.putNextEntry(new java.util.jar.JarEntry(classes.relativize(f).toString().replace('\\','/')));Files.copy(f,jar);jar.closeEntry();}
            jar.putNextEntry(new java.util.jar.JarEntry("META-INF/services/ch.framedev.extensions.FrameExtension"));jar.write("sample.Demo".getBytes(java.nio.charset.StandardCharsets.UTF_8));jar.closeEntry();
        }
        Editor editor=edt(()->new Editor(new String[0]));Path project=fixture;
        try {
            var field=Editor.class.getDeclaredField("extensions");field.setAccessible(true);var host=(ExtensionHost)field.get(editor);
            var ordinary=new JPanel();
            var console=edt(()->{
                editor.terminals.panel("Independent tool",ordinary);
                host.activate(jarPath);
                var action=editor.actions.get("extension.console.sample.open");assertNotNull(action);action.actionPerformed(new java.awt.event.ActionEvent(editor,0,"open"));
                var bottom=editor.terminals.docks.group(DockManager.Position.BOTTOM);
                var opened=find(bottom,ExtensionConsolePanel.class,"extensionConsole");assertNotNull(opened);
                action.actionPerformed(new java.awt.event.ActionEvent(editor,0,"open"));
                assertSame(opened,find(bottom,ExtensionConsolePanel.class,"extensionConsole"));
                var side=editor.actions.get("extension.console.sample.side");assertNotNull(side);side.actionPerformed(new java.awt.event.ActionEvent(editor,0,"side"));
                var left=editor.terminals.docks.group(DockManager.Position.LEFT);
                var other=find(left,ExtensionConsolePanel.class,"extensionConsole");assertNotNull(other);assertNotSame(opened,other);
                editor.terminals.docks.move(other,DockManager.Position.RIGHT);
                side.actionPerformed(new java.awt.event.ActionEvent(editor,0,"side"));
                assertSame(other,find(editor.terminals.docks.group(DockManager.Position.RIGHT),ExtensionConsolePanel.class,"extensionConsole"));
                return opened;
            });
            var output=edt(()->find(console,JTextArea.class,"extensionConsoleOutput"));
            assertTrue(edt(()->output.getText().contains("third-party public API")));
            var result=console.launch(spec(project,"wait"));
            long pid=awaitPid(output);assertTrue(ProcessHandle.of(pid).orElseThrow().isAlive());
            edt(()->{host.disableExtension("console.jar");return null;});
            assertThrows(ExecutionException.class,()->result.get(12,TimeUnit.SECONDS));
            assertTrue(console.isClosed());assertFalse(ProcessHandle.of(pid).map(ProcessHandle::isAlive).orElse(false));
            assertTrue(edt(()->editor.terminals.docks.contains(ordinary)));
            assertFalse(edt(()->editor.terminals.docks.contains(console)));
        }finally{edt(()->{editor.dispose();return null;});}
    }    private static long awaitPid(JTextArea output)throws Exception {
        long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(5);
        while(System.nanoTime()<deadline){var text=edt(output::getText);var match=java.util.regex.Pattern.compile("PID=(\\d+)").matcher(text);if(match.find())return Long.parseLong(match.group(1));Thread.sleep(20);}
        fail("Child never started");return -1;
    }
    public static final class Child {
        public static void main(String[] args)throws Exception {
            if(args[0].startsWith("spawn-")){
                var child=new ProcessBuilder(spec(Path.of("."),"wait").command()).inheritIO().start();
                System.out.println("CHILD_PID="+child.pid());System.out.flush();
                Thread.sleep(args[0].equals("spawn-exit")?1000:10000);
                return;
            }
            if(args[0].equals("wait")){System.out.println("PID="+ProcessHandle.current().pid());System.out.flush();Thread.sleep(10000);return;}
            var line=new java.io.BufferedReader(new java.io.InputStreamReader(System.in,java.nio.charset.StandardCharsets.UTF_8)).readLine();
            System.out.println("echo:"+line+":"+System.getenv("FRAME_CONSOLE_FIXTURE"));
        }
    }
}
