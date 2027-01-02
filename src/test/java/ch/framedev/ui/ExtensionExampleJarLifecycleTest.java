package ch.framedev.ui;

import ch.framedev.config.Yaml;
import ch.framedev.extensions.ProjectRunner;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import javax.swing.SwingUtilities;
import javax.tools.ToolProvider;
import java.awt.GraphicsEnvironment;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.FutureTask;
import java.util.jar.*;
import static org.junit.jupiter.api.Assertions.*;

/** Compile the actual third-party example source/resources, load ServiceLoader JARs with the real host. */
class ExtensionExampleJarLifecycleTest {
    @TempDir static Path home;
    private static String originalHome;
    @BeforeAll static void configure() throws Exception {
        originalHome=System.getProperty("user.home");
        try{
            System.setProperty("user.home",home.toString());
            assertEquals(home.resolve(".framedev/editor").toAbsolutePath().normalize(),Yaml.HOME.toAbsolutePath().normalize(),
                    "Refuse any editor setup outside the test-owned temporary profile");
            Yaml.install();
            Path settings=Yaml.HOME.resolve("settings.yml");
            Files.writeString(settings,Files.readString(settings)
                    .replace("autoUpdateLanguageServers: true","autoUpdateLanguageServers: false")
                    .replace("languageServers: true","languageServers: false")
                    .replace("autoUpdateExtensions: true","autoUpdateExtensions: false"));
        }catch(Throwable failure){System.setProperty("user.home",originalHome);throw failure;}
    }
    @AfterAll static void restoreHome(){if(originalHome!=null)System.setProperty("user.home",originalHome);}

    @Test void actualHelloAndLuaExampleJarsEnableDisableAndSwitchProfile(@TempDir Path work)throws Exception{
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless());
        Assumptions.assumeTrue(ToolProvider.getSystemJavaCompiler()!=null);
        Path directory=Files.createDirectories(Yaml.HOME.resolve("extensions"));
        Path hello=compileExample(work,"hello-extension",directory.resolve("example-hello.jar"));
        Path runner=compileExample(work,"runner-extension",directory.resolve("example-runner.jar"));
        Path python=compileModule(work,"official-python",Path.of("extensions","python","src/main"),directory.resolve("frame-python-lsp.jar"));
        Path file=Files.writeString(work.resolve("example.hello"),"greet");
        FutureTask<Void> task=new FutureTask<>(()->{
            var editor=new Editor(new String[0]);
            try{
                var field=Editor.class.getDeclaredField("extensions");field.setAccessible(true);var host=(ExtensionHost)field.get(editor);
                editor.open(file);String baseline=editor.current().language;
                host.enableExtension(hello.getFileName().toString());host.enableExtension(runner.getFileName().toString());host.enableExtension(python.getFileName().toString());
                assertEquals("Enabled",host.extensionStatus(python.getFileName().toString()));
                assertFalse(editor.extensionRunners("python").isEmpty());
                assertEquals("Enabled",host.extensionStatus(hello.getFileName().toString()));
                assertEquals("Enabled",host.extensionStatus(runner.getFileName().toString()));
                assertEquals("HelloScript",editor.current().language);
                var lua=editor.extensionRunners("lua");
                assertEquals(1,lua.size());assertEquals("Sample Lua Runner",lua.getFirst().title());
                assertEquals(Set.of(ProjectRunner.Mode.RUN,ProjectRunner.Mode.BUILD),lua.getFirst().modes());
                assertEquals("lua-project",lua.getFirst().runner().descriptor().projectTypes().getFirst().id());
                String action="extension.demo.hello.hello";
                editor.current().area.setCaretPosition(editor.current().area.getText().length());
                editor.actions.get(action).actionPerformed(null);
                assertTrue(editor.current().area.getText().contains("Hello from a Frame extension!"));
                editor.actions.get("extension.demo.hello.panel").actionPerformed(null);
                editor.actions.get("extension.demo.hello.console").actionPerformed(null);
                String dirty=editor.current().area.getText();
                host.createProfile("No example JARs",false);
                assertFalse(editor.actions.containsKey(action));assertTrue(editor.extensionRunners("lua").isEmpty());
                assertTrue(editor.extensionRunners("python").isEmpty());
                assertEquals(baseline,editor.current().language);assertEquals(dirty,editor.current().area.getText());
                assertTrue(editor.current().dirty);
                host.selectProfile("Default");
                assertEquals("HelloScript",editor.current().language);assertTrue(editor.actions.containsKey(action));
                assertEquals(1,editor.extensionRunners("lua").size());
                assertFalse(editor.extensionRunners("python").isEmpty());
                host.disableExtension(hello.getFileName().toString());host.disableExtension(runner.getFileName().toString());
                assertFalse(editor.actions.containsKey(action));assertTrue(editor.extensionRunners("lua").isEmpty());
                assertEquals(baseline,editor.current().language);assertEquals(dirty,editor.current().area.getText());
                assertFalse(editor.extensionRunners("python").isEmpty(),"Removing custom examples must not unload an official adapter");
                host.disableExtension(python.getFileName().toString());assertTrue(editor.extensionRunners("python").isEmpty());
                host.enableExtension(hello.getFileName().toString());
                assertTrue(editor.actions.containsKey(action));assertEquals("HelloScript",editor.current().language);
                host.uninstallExtension(hello.getFileName().toString());host.uninstallExtension(runner.getFileName().toString());host.uninstallExtension(python.getFileName().toString());
                assertFalse(Files.exists(hello));assertFalse(Files.exists(runner));assertFalse(Files.exists(python));
                assertFalse(editor.actions.containsKey(action));assertTrue(editor.extensionRunners("lua").isEmpty());
                assertEquals(dirty,editor.current().area.getText());
            }finally{editor.dispose();}
            return null;
        });
        SwingUtilities.invokeAndWait(task);task.get();
    }
    @Test void providerCompiledAgainstLegacyApiSubsetLinksToCurrentHost(@TempDir Path work)throws Exception{
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless());
        Assumptions.assumeTrue(ToolProvider.getSystemJavaCompiler()!=null);
        Path source=Files.createDirectories(work.resolve("legacy")),classes=Files.createDirectory(work.resolve("classes"));
        Path context=Files.writeString(source.resolve("ExtensionContext.java"),"""
                package ch.framedev.extensions;
                public interface ExtensionContext {
                    void registerCommand(String id,String title,Runnable action);
                    void replaceSelection(String text);
                    void status(String text);
                }
                """);
        Path contract=Files.writeString(source.resolve("FrameExtension.java"),"""
                package ch.framedev.extensions;
                public interface FrameExtension extends AutoCloseable {
                    String id(); String name();
                    default int apiVersion(){return 1;}
                    void activate(ExtensionContext context) throws Exception;
                    default void close() throws Exception {}
                }
                """);
        Path provider=Files.writeString(source.resolve("LegacyProvider.java"),"""
                package legacy;
                import ch.framedev.extensions.*;
                public class LegacyProvider implements FrameExtension {
                    public String id(){return "fixture.legacy-api";}
                    public String name(){return "Legacy API example";}
                    public void activate(ExtensionContext context){
                        context.registerCommand("insert","Insert legacy text",()->context.replaceSelection("legacy binary"));
                    }
                }
                """);
        // Compile against a minimal old API-1 contract, rather than today's SDK.
        assertEquals(0,ToolProvider.getSystemJavaCompiler().run(null,null,null,"--release","25","-classpath",source.toString(),
                "-d",classes.toString(),context.toString(),contract.toString(),provider.toString()));
        Path jar=Files.createDirectories(Yaml.HOME.resolve("extensions")).resolve("legacy-example.jar");
        try(var archive=new JarOutputStream(Files.newOutputStream(jar))){
            // Ship only the provider, never the SDK stubs.
            archive.putNextEntry(new JarEntry("legacy/LegacyProvider.class"));Files.copy(classes.resolve("legacy/LegacyProvider.class"),archive);archive.closeEntry();
            archive.putNextEntry(new JarEntry("META-INF/services/ch.framedev.extensions.FrameExtension"));archive.write("legacy.LegacyProvider".getBytes(java.nio.charset.StandardCharsets.UTF_8));archive.closeEntry();
            archive.putNextEntry(new JarEntry("META-INF/frame-editor/extension.properties"));
            archive.write(("id=fixture.legacy-api\nversion=1.0.0\nauthor=Fixture\nminFrameVersion=1.0.3\nmaxFrameVersion=2.0.0\nminApiVersion=1\nmaxApiVersion=2\n").getBytes(java.nio.charset.StandardCharsets.UTF_8));archive.closeEntry();
        }
        FutureTask<Void> task=new FutureTask<>(()->{
            var editor=new Editor(new String[0]);
            try {
                var field=Editor.class.getDeclaredField("extensions");field.setAccessible(true);var host=(ExtensionHost)field.get(editor);
                editor.open(null);host.enableExtension(jar.getFileName().toString());
                assertEquals("Enabled",host.extensionStatus(jar.getFileName().toString()));
                String action="extension.fixture.legacy-api.insert";editor.actions.get(action).actionPerformed(null);
                assertEquals("legacy binary",editor.current().area.getText());
                host.disableExtension(jar.getFileName().toString());assertFalse(editor.actions.containsKey(action));
                host.uninstallExtension(jar.getFileName().toString());assertFalse(Files.exists(jar));
            }finally{editor.dispose();}
            return null;
        });
        SwingUtilities.invokeAndWait(task);task.get();
    }
    @Test void capabilityAwareThirdPartyJarDiscoversHostContractAndUnloads(@TempDir Path work)throws Exception{
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless());
        assertNotNull(ToolProvider.getSystemJavaCompiler(),"SDK JDK required");
        Path base=work.resolve("provider/src/main");
        Path java=Files.createDirectories(base.resolve("java/fixture"));
        Files.writeString(java.resolve("CapabilityProvider.java"),"""
                package fixture;
                import ch.framedev.extensions.*;
                public class CapabilityProvider implements FrameExtension {
                    public String id(){return "fixture.capability-api";}
                    public String name(){return "Capability fixture";}
                    public void activate(ExtensionContext context){
                        var caps=context.capabilities();
                        if(caps.contractVersion()!=1||caps.apiVersion()!=1
                                ||!caps.supports("documents.edit-revision",1)
                                ||!caps.supports("views.console",1)
                                ||!caps.supports("inline.typing-retry",1)
                                ||caps.supports("documents.edit-revision",2)
                                ||caps.supports("future.feature",1))throw new IllegalStateException("Incorrect host capability contract");
                        context.registerCommand("report","Report capabilities",()->{
                            if(!caps.equals(context.capabilities()))throw new IllegalStateException("Contract changed during activation");
                            context.replaceSelection("capabilities:"+caps.revisions().size());
                        });
                    }
                }
                """);
        Path services=Files.createDirectories(base.resolve("resources/META-INF/services"));
        Files.writeString(services.resolve("ch.framedev.extensions.FrameExtension"),"fixture.CapabilityProvider");
        Path metadata=Files.createDirectories(base.resolve("resources/META-INF/frame-editor"));
        // Fixture compiled against the current development checkout only; published extensions requiring
        // capability negotiation must declare a 1.0.7 minimum once that host is released.
        Files.writeString(metadata.resolve("extension.properties"),"id=fixture.capability-api\nversion=1.0.0\nauthor=Fixture\nminFrameVersion="
                +ExtensionMetadata.frameVersion()+"\nmaxFrameVersion=2.0.0\nminApiVersion=1\nmaxApiVersion=2\n");
        Path jar=compileModule(work,"capability-provider",base,
                Files.createDirectories(Yaml.HOME.resolve("extensions")).resolve("capability-example.jar"));
        var task=new FutureTask<Void>(()->{
            var editor=new Editor(new String[0]);
            try {
                var field=Editor.class.getDeclaredField("extensions");field.setAccessible(true);var host=(ExtensionHost)field.get(editor);
                editor.open(null);
                host.enableExtension(jar.getFileName().toString());
                assertEquals("Enabled",host.extensionStatus(jar.getFileName().toString()));
                String action="extension.fixture.capability-api.report";
                editor.actions.get(action).actionPerformed(null);
                assertEquals("capabilities:"+ExtensionHostCapabilities.CURRENT.revisions().size(),editor.current().area.getText());
                host.disableExtension(jar.getFileName().toString());assertFalse(editor.actions.containsKey(action));
                host.uninstallExtension(jar.getFileName().toString());assertFalse(Files.exists(jar));
            }finally{editor.dispose();}
            return null;
        });
        SwingUtilities.invokeAndWait(task);task.get();
    }
    private static Path compileExample(Path work,String module,Path jar)throws Exception{
        return compileModule(work,module,Path.of("examples",module,"src/main"),jar);
    }
    private static Path compileModule(Path work,String module,Path base,Path jar)throws Exception{
        Path classes=Files.createDirectory(work.resolve(module+"-classes"));
        assertTrue(Files.isDirectory(base.resolve("java")),"Example source must be present");
        var args=new ArrayList<>(List.of("--release","25","-cp",System.getProperty("java.class.path"),"-d",classes.toString()));
        try(var sources=Files.walk(base.resolve("java"))){
            sources.filter(p->p.toString().endsWith(".java")).map(Path::toString).forEach(args::add);
        }
        assertEquals(0,ToolProvider.getSystemJavaCompiler().run(null,null,null,args.toArray(String[]::new)));
        try(var out=new JarOutputStream(Files.newOutputStream(jar))){
            for(Path folder:List.of(classes,base.resolve("resources")))try(var files=Files.walk(folder)){
                for(Path file:files.filter(Files::isRegularFile).toList()){
                    out.putNextEntry(new JarEntry(folder.relativize(file).toString().replace('\\','/')));
                    Files.copy(file,out);out.closeEntry();
                }
            }
        }
        return jar;
    }
}