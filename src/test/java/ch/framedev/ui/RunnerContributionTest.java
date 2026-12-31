package ch.framedev.ui;

import ch.framedev.config.*;
import ch.framedev.extensions.ProjectRunner;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import javax.swing.*;
import java.awt.*;
import java.nio.file.*;
import java.util.*;
import java.util.List;
import java.util.concurrent.*;
import java.util.jar.*;
import static org.junit.jupiter.api.Assertions.*;

class RunnerContributionTest {
    @TempDir static Path home;
    @BeforeAll static void setup() throws Exception {
        System.setProperty("user.home",home.toString());
        Yaml.install();
        var settings=Yaml.read(Yaml.HOME.resolve("settings.yml"));
        settings.data().put("autoUpdateLanguageServers",false);
        settings.data().put("autoUpdateExtensions",false);
        Files.writeString(Yaml.HOME.resolve("settings.yml"),settings.dump());
    }

    @Test void markerAndTemplateContracts(@TempDir Path root)throws Exception{
        var type=new ProjectRunner.ProjectType("dotnet","C# project",List.of("*.csproj"));
        assertFalse(ProjectRunners.matchesProject(root,type));
        Files.writeString(root.resolve("Sample.csproj"),"<Project/>");
        assertTrue(ProjectRunners.matchesProject(root,type));
        assertThrows(IllegalArgumentException.class,()->new ProjectRunner.ProjectType("bad","Bad",List.of("../outside")));
        var args=new ArrayList<>(List.of("hello"));
        var t=new ProjectRunner.ConfigTemplate("test","Test","target",args,Map.of("A","1"),".");
        args.clear();assertEquals(List.of("hello"),t.arguments());
        assertThrows(IllegalArgumentException.class,()->new ProjectRunner.Descriptor(List.of(type,type),List.of()));
        assertThrows(IllegalArgumentException.class,()->new ProjectRunner.Diagnostic(Path.of("file"),0,1,ProjectRunner.Severity.ERROR,"bad"));
        ProjectRunner old=(request,tools)->new ProjectRunner.Plan(List.of(new ProjectRunner.Command(root,List.of("test"),Map.of())));
        assertEquals(ProjectRunner.Descriptor.empty(),old.descriptor());
        var r=new ProjectRunner.Request(ProjectRunner.Mode.RUN,root,root.resolve("file"),"test","",List.of(),Map.of(),null);
        assertTrue(old.onEvent(new ProjectRunner.Event(r,ProjectRunner.Phase.PREPARING,"",null)).isEmpty());
    }

    @Test void workerHooksOrderedAndBounded(@TempDir Path root)throws Exception{
        List<ProjectRunner.Phase> list=Collections.synchronizedList(new ArrayList<>());
        var done=new CountDownLatch(1);
        var runner=new ProjectRunner(){
            public Plan prepare(Request r,Tools t){throw new AssertionError();}
            public List<Diagnostic> onEvent(Event e){
                assertFalse(SwingUtilities.isEventDispatchThread());list.add(e.phase());
                if(e.phase()==Phase.OUTPUT)assertEquals("hello",e.text());
                if(e.phase()==Phase.FINISHED){assertEquals(0,e.exitCode());done.countDown();}
                return List.of();
            }
        };
        var req=new ProjectRunner.Request(ProjectRunner.Mode.RUN,root,root.resolve("file"),"test","",List.of(),Map.of(),null);
        var events=new RunnerEvents(runner,req,ignored->{});
        events.started();events.output("hel".toCharArray(),0,3);events.output("lo\r\n".toCharArray(),0,4);events.exited(0);events.readerEnded();
        assertTrue(done.await(5,TimeUnit.SECONDS));
        assertEquals(List.of(ProjectRunner.Phase.PREPARING,ProjectRunner.Phase.STARTED,ProjectRunner.Phase.OUTPUT,ProjectRunner.Phase.FINISHED),list);
    }

    @Test void disablingRunnerInterruptsCooperativeEventCallback(@TempDir Path root)throws Exception{
        var entered=new CountDownLatch(1);
        var release=new CountDownLatch(1);
        var interrupted=new CountDownLatch(1);
        var callbacks=new java.util.concurrent.atomic.AtomicInteger();
        var diagnostics=new java.util.concurrent.atomic.AtomicInteger();
        var runner=new ProjectRunner(){
            public Plan prepare(Request r,Tools tools){throw new AssertionError();}
            public List<Diagnostic> onEvent(Event event)throws Exception{
                callbacks.incrementAndGet();
                if(event.phase()==Phase.PREPARING){
                    entered.countDown();
                    try{release.await();}
                    catch(InterruptedException ex){interrupted.countDown();throw ex;}
                }
                return List.of(new Diagnostic(Path.of("sample.txt"),1,1,Severity.WARNING,"fixture"));
            }
        };
        var request=new ProjectRunner.Request(ProjectRunner.Mode.RUN,root,root.resolve("sample.txt"),"fixture","",List.of(),Map.of(),null);
        RunnerEvents events=new RunnerEvents(runner,request,values->diagnostics.incrementAndGet());
        try{
            assertTrue(entered.await(5,TimeUnit.SECONDS));
            events.started();
            events.disable();
            assertTrue(interrupted.await(5,TimeUnit.SECONDS),"Cooperative callback must be interrupted on extension disable");
            events.output("later".toCharArray(),0,5);
            events.exited(0);
            assertEquals(1,callbacks.get(),"No subsequent event after disable");
            assertEquals(0,diagnostics.get());
        }finally{
            events.disable();
            release.countDown();
        }
    }

    static <T> T edt(Callable<T> action)throws Exception{var t=new FutureTask<T>(action);SwingUtilities.invokeAndWait(t);return t.get();}
    private static void await(Callable<Boolean> condition)throws Exception{
        long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(35);
        while(System.nanoTime()<deadline){if(condition.call())return;Thread.sleep(75);}
        fail("Timed out waiting for runner");
    }
    private static java.util.stream.Stream<Component> components(Component c){return java.util.stream.Stream.concat(java.util.stream.Stream.of(c),c instanceof Container p?Arrays.stream(p.getComponents()).flatMap(RunnerContributionTest::components):java.util.stream.Stream.empty());}
    private static void writeJar(Path folder,Path jar,String source,String classpath)throws Exception{
        Path javaSource=Files.writeString(folder.resolve("Fixture.java"),source), classes=Files.createDirectories(folder.resolve("classes"));
        assertEquals(0,javax.tools.ToolProvider.getSystemJavaCompiler().run(null,null,null,"-classpath",classpath,"-d",classes.toString(),javaSource.toString()));
        try(var archive=new JarOutputStream(Files.newOutputStream(jar));var files=Files.walk(classes)){
            for(Path f:files.filter(Files::isRegularFile).toList()){archive.putNextEntry(new JarEntry(classes.relativize(f).toString().replace('\\','/')));Files.copy(f,archive);archive.closeEntry();}
            archive.putNextEntry(new JarEntry("META-INF/services/ch.framedev.extensions.FrameExtension"));
            archive.write("fixture.Fixture".getBytes(java.nio.charset.StandardCharsets.UTF_8));archive.closeEntry();
        }
    }

    @Test void actualEditorConfigAndPythonRunnerEvents(@TempDir Path root)throws Exception{
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless());
        Path python;
        try{python=Runners.executable("python");}catch(java.io.IOException e){try{python=Runners.executable("python3");}catch(java.io.IOException e2){Assumptions.abort("Python not installed");return;}}
        Path source=Files.writeString(root.resolve("main.py"),"import os,sys,time\nopen('marker.txt','w').write(os.getenv('FRAME_RUNNER_TEST','')+':'+sys.argv[1])\nprint('diagnostic-example',flush=True)\n");
        Files.writeString(root.resolve("pyproject.toml"),"[project]\nname='fixture'\nversion='0.0.1'\n");
        Path extensions=Files.createDirectories(Yaml.HOME.resolve("extensions"));
        Path jar=extensions.resolve("runner-fixture.jar");
        Path build=Files.createDirectories(root.resolve("fixture-build"));
        String exe=python.toString().replace("\\","\\\\").replace("\"","\\\"");
        writeJar(build,jar,"""
            package fixture;
            import ch.framedev.extensions.*;
            import java.nio.file.*;
            import java.util.*;
            public class Fixture implements FrameExtension{
                public String id(){return "fixture.runner";}
                public String name(){return "Runner fixture";}
                public void activate(ExtensionContext ctx){
                    ctx.registerProjectRunner("python","Fixture",EnumSet.of(ProjectRunner.Mode.RUN),new ProjectRunner(){
                        public Descriptor descriptor(){return new Descriptor(List.of(new ProjectType("python","Python project",List.of("pyproject.toml"))),List.of(new ConfigTemplate("sample","Sample Python","",List.of("fixture"),Map.of("FRAME_RUNNER_TEST","template"),".")));}
                        public Plan prepare(Request r,Tools t){var command=new ArrayList<String>();command.add("%s");command.add(r.source().toString());command.addAll(r.arguments());return new Plan(List.of(new Command(r.runDirectory(r.projectDirectory()),command,r.environment())));}
                        public List<Diagnostic> onEvent(Event e)throws Exception{
                            Files.writeString(e.request().projectDirectory().resolve("events.txt"),e.phase()+" "+e.text()+"\\n",StandardOpenOption.CREATE,StandardOpenOption.APPEND);
                            return e.phase()==Phase.OUTPUT&&e.text().contains("diagnostic-example")?List.of(new Diagnostic(Path.of("main.py"),1,1,Severity.WARNING,"Fixture diagnostic")):List.of();
                        }
                    });
                }
            }
            """.formatted(exe),System.getProperty("java.class.path"));
        ExtensionProfiles.open(extensions).enable(jar.getFileName().toString(),ExtensionHost.digest(jar));
        Editor editor=edt(()->{var e=new Editor(new String[0]);e.folder(root);e.open(source);e.setVisible(true);return e;});
        try{
            edt(()->{
                assertEquals(1,editor.extensionRunners("python").size());
                var failure=new java.util.concurrent.atomic.AtomicReference<Throwable>();
                var timer=new javax.swing.Timer(400,event->{
                    try{
                        var dialog=Arrays.stream(editor.getOwnedWindows()).filter(w->w instanceof JDialog d&&d.isVisible()&&d.getTitle().equals("Extension runner configuration")).findFirst().orElseThrow();
                        var items=components(dialog).toList();
                        assertTrue(items.stream().anyMatch(c->c instanceof JLabel l&&l.getText().equals("Python project")));
                        JButton use=(JButton)items.stream().filter(c->c instanceof JButton b&&b.getText().equals("Use template")).findFirst().orElseThrow();use.doClick(0);
                        JButton save=(JButton)items.stream().filter(c->c instanceof JButton b&&b.getText().equals("Save runner config")).findFirst().orElseThrow();save.doClick(0);
                    }catch(Throwable t){failure.set(t);for(var w:editor.getOwnedWindows())if(w instanceof JDialog d)d.dispose();}
                });timer.setRepeats(false);timer.start();
                editor.actions.get("runConfig").actionPerformed(null);
                if(failure.get()!=null)throw new AssertionError(failure.get());
                assertTrue(editor.projectRunners.hasProjectSelection());
                editor.actions.get("run").actionPerformed(null);return null;
            });
            await(()->Files.isRegularFile(root.resolve("marker.txt"))&&Files.isRegularFile(root.resolve("events.txt"))&&Files.readString(root.resolve("events.txt")).contains("FINISHED"));
            assertEquals("template:fixture",Files.readString(root.resolve("marker.txt")));
            String events=Files.readString(root.resolve("events.txt"));assertTrue(events.contains("PREPARING"));assertTrue(events.contains("STARTED"));assertTrue(events.contains("diagnostic-example"));
            edt(()->{var field=ProjectRunners.class.getDeclaredField("diagnostics");field.setAccessible(true);var model=(DefaultListModel<?>)field.get(editor.projectRunners);assertEquals(1,model.size());return null;});
            // Exercise user-facing Stop on an actual long-running child in its own PTY.
            Files.delete(root.resolve("events.txt"));
            edt(()->{editor.current().area.setText("import time\nprint('waiting-for-stop',flush=True)\ntime.sleep(60)\nopen('unexpected.txt','w').write('bad')\n");editor.actions.get("run").actionPerformed(null);return null;});
            await(()->Files.exists(root.resolve("events.txt"))&&Files.readString(root.resolve("events.txt")).contains("waiting-for-stop"));
            edt(()->{editor.actions.get("stopRun").actionPerformed(null);return null;});
            await(()->Files.readString(root.resolve("events.txt")).contains("CANCELLED")&&!edt(()->editor.terminals.automaticRunBusy()));
            assertTrue(Files.readString(root.resolve("events.txt")).contains("STOP_REQUESTED"));assertFalse(Files.exists(root.resolve("unexpected.txt")));
            // A profile/extension removal must stop the launcher it owns, not a different terminal.
            Files.delete(root.resolve("events.txt"));
            edt(()->{editor.actions.get("run").actionPerformed(null);return null;});
            await(()->Files.exists(root.resolve("events.txt"))&&Files.readString(root.resolve("events.txt")).contains("waiting-for-stop"));
            edt(()->{var hostField=Editor.class.getDeclaredField("extensions");hostField.setAccessible(true);((ExtensionHost)hostField.get(editor)).disableExtension(jar.getFileName().toString());assertTrue(editor.extensionRunners("python").isEmpty());return null;});
            await(()->!edt(()->editor.terminals.automaticRunBusy()));
            assertFalse(Files.exists(root.resolve("unexpected.txt")));
        }finally{edt(()->{editor.dispose();return null;});}
    }

    @Test @org.junit.jupiter.api.condition.EnabledIfSystemProperty(named="frame.runner.oldApi",matches=".+")
    void compiledAgainst102StillLoads(@TempDir Path root)throws Exception{
        Path old=Path.of(System.getProperty("frame.runner.oldApi"));
        Path jar=root.resolve("legacy.jar");
        writeJar(root,jar,"""
            package fixture;
            import ch.framedev.extensions.*;
            import java.util.*;
            public class Fixture implements FrameExtension {
                public String id(){return "legacy.runner";}
                public String name(){return "Legacy";}
                public void activate(ExtensionContext c){c.registerProjectRunner("python","Legacy",EnumSet.of(ProjectRunner.Mode.RUN),(r,t)->new ProjectRunner.Plan(List.of(new ProjectRunner.Command(r.projectDirectory(),List.of("python",r.source().toString()),Map.of()))));}
            }
            """,old.toString());
        try(var loader=new java.net.URLClassLoader(new java.net.URL[]{jar.toUri().toURL()},ch.framedev.extensions.FrameExtension.class.getClassLoader())){
            var provider=ServiceLoader.load(ch.framedev.extensions.FrameExtension.class,loader).stream().filter(p->p.type().getClassLoader()==loader).findFirst().orElseThrow().get();
            var context=(ch.framedev.extensions.ExtensionContext)java.lang.reflect.Proxy.newProxyInstance(getClass().getClassLoader(),new Class<?>[]{ch.framedev.extensions.ExtensionContext.class},(p,m,a)->{
                if(m.getName().equals("registerProjectRunner")){var runner=(ProjectRunner)a[3];assertEquals(ProjectRunner.Descriptor.empty(),runner.descriptor());return null;}throw new UnsupportedOperationException();
            });
            provider.activate(context);
        }
    }
}
