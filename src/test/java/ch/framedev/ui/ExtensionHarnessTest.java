package ch.framedev.ui;

import ch.framedev.config.Yaml;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import javax.swing.*;
import javax.tools.ToolProvider;
import java.awt.GraphicsEnvironment;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.jar.*;
import static org.junit.jupiter.api.Assertions.*;

/** Real native editor lifecycle harness; no normal profile or project is reused. */
class ExtensionHarnessTest {
    @TempDir static Path home;
    private static String prior;
    private static final String ACT="frame.harness.activation", CLOSE="frame.harness.close",EVENT="frame.harness.workspace";
    @BeforeAll static void isolate()throws Exception {
        prior=System.getProperty("user.home");System.setProperty("user.home",home.toString());
        assertEquals(home.resolve(".framedev/editor").toAbsolutePath().normalize(),Yaml.HOME.toAbsolutePath().normalize());
        Yaml.install();Path settings=Yaml.HOME.resolve("settings.yml");Files.writeString(settings,Files.readString(settings)
                .replace("autoUpdateExtensions: true","autoUpdateExtensions: false")
                .replace("languageServers: true","languageServers: false")
                .replace("autoUpdateLanguageServers: true","autoUpdateLanguageServers: false"));
    }
    @AfterAll static void restore(){System.setProperty("user.home",prior);for(String key:List.of(ACT,CLOSE,EVENT))System.clearProperty(key);}
    private static void nativeRequired(){if(Boolean.parseBoolean(System.getenv("FRAME_HARNESS_REQUIRED")))assertFalse(GraphicsEnvironment.isHeadless(),"Native display is required for the development harness");else Assumptions.assumeFalse(GraphicsEnvironment.isHeadless());}
    private static <T>T edt(Callable<T> task)throws Exception {var future=new FutureTask<>(task);SwingUtilities.invokeAndWait(future);return future.get();}
    private static ExtensionHost host(Editor e)throws Exception {var field=Editor.class.getDeclaredField("extensions");field.setAccessible(true);return (ExtensionHost)field.get(e);}
    private static Path fixture(Path dir, boolean fail)throws Exception {
        Path source=Files.writeString(dir.resolve("Probe.java"),"""
                package harness;
                import ch.framedev.extensions.*;
                public class Probe implements FrameExtension {
                    public String id(){return "harness.probe";} public String name(){return "Harness lifecycle probe";}
                    static void bump(String key){System.setProperty(key, Integer.toString(Integer.parseInt(System.getProperty(key,"0"))+1));}
                    public void activate(ExtensionContext c){
                        bump("frame.harness.activation");
                        c.registerCommand("probe","Harness probe",()->c.status("probe invoked"));
                        c.onWorkspaceEvent(event->bump("frame.harness.workspace"));
                        FAILURE
                    }
                    public void close(){bump("frame.harness.close");}
                }
                """.replace("FAILURE",fail?"throw new IllegalStateException(\"synthetic activation failure\");":""));
        Path classes=Files.createDirectory(dir.resolve("classes"));
        assertEquals(0,ToolProvider.getSystemJavaCompiler().run(null,null,null,"--release","25","-cp",System.getProperty("java.class.path"),"-d",classes.toString(),source.toString()));
        Path jar=dir.resolve("candidate.jar");
        try(var out=new JarOutputStream(Files.newOutputStream(jar))) {
            out.putNextEntry(new JarEntry("harness/Probe.class"));Files.copy(classes.resolve("harness/Probe.class"),out);out.closeEntry();
            out.putNextEntry(new JarEntry(ExtensionJarValidator.SERVICE));out.write("harness.Probe\n".getBytes(java.nio.charset.StandardCharsets.UTF_8));out.closeEntry();
        }
        return jar;
    }
    private static Path project(Path root)throws Exception {
        Path dir=Files.createDirectories(root.resolve("synthetic-workspace/src/main/java/example"));
        Files.writeString(dir.resolve("Hello.java"),"package example; public class Hello { public static void main(String[] args) {} }\n");
        Path project=root.resolve("synthetic-workspace");
        Files.writeString(project.resolve("README.txt"),"synthetic immutable fixture\n");
        return project;
    }
    @Test void deterministicActivationReloadFailureAndUninstall(@TempDir Path root)throws Exception {
        nativeRequired();for(String key:List.of(ACT,CLOSE,EVENT))System.clearProperty(key);
        Path project=project(root), other=project(root.resolve("second")), file=project.resolve("README.txt");
        Path good=fixture(Files.createDirectory(root.resolve("good")),false),bad=fixture(Files.createDirectory(root.resolve("bad")),true);
        Path directory=Files.createDirectories(Yaml.HOME.resolve("extensions"));Path accepted=directory.resolve("harness-good.jar"),rejected=directory.resolve("harness-bad.jar");
        ExtensionJarValidator.install(good,accepted);ExtensionJarValidator.install(bad,rejected);
        Editor editor=edt(()->{var e=new Editor(new String[0]);e.setVisible(true);e.folder(project);e.open(file);e.current().area.setText("unsaved fixture");return e;});
        String command="extension.harness.probe.probe";
        try{
            for(int i=1;i<=2;i++){
                final int iteration=i;
                int before=edt(()->{
                    var host=host(editor);host.enableReviewedExtension(accepted.getFileName().toString(),ExtensionHost.digest(accepted),host.activeProfile());
                    assertEquals("Enabled",host.extensionStatus(accepted.getFileName().toString()));assertEquals(Integer.toString(iteration),System.getProperty(ACT));
                    var action=editor.actions.get(command);assertNotNull(action);action.actionPerformed(null);assertEquals("probe invoked",editor.status.getText());
                    int count=Integer.parseInt(System.getProperty(EVENT,"0"));editor.folder(other);return count;
                });
                int observed=edt(()->{int count=Integer.parseInt(System.getProperty(EVENT,"0"));assertTrue(count>before,"Active listener observed a real project change");
                    var host=host(editor);host.disableExtension(accepted.getFileName().toString());assertFalse(editor.actions.containsKey(command));assertEquals(Integer.toString(iteration),System.getProperty(CLOSE));
                    editor.folder(project);return count;});
                edt(()->{assertEquals(observed,Integer.parseInt(System.getProperty(EVENT,"0")),"Unloaded listener must not receive a real workspace event");
                    assertEquals("unsaved fixture",editor.current().area.getText());assertTrue(editor.current().dirty);return null;});
            }
            edt(()->{var host=host(editor);
            host.enableReviewedExtension(rejected.getFileName().toString(),ExtensionHost.digest(rejected),host.activeProfile());
            assertNotEquals("Enabled",host.extensionStatus(rejected.getFileName().toString()));assertFalse(editor.actions.containsKey(command));assertEquals("3",System.getProperty(ACT));
            host.uninstallExtension(rejected.getFileName().toString());host.uninstallExtension(accepted.getFileName().toString());
            assertFalse(Files.exists(accepted));assertFalse(Files.exists(rejected));assertEquals("synthetic immutable fixture\n",Files.readString(file));return null;
        });}finally{edt(()->{editor.dispose();return null;});}
    }
    @Test void optionalExplicitlyFingerprintedDeveloperArtifact(@TempDir Path root)throws Exception {
        String supplied=System.getenv("FRAME_HARNESS_JAR");
        nativeRequired();Path source;String expected;
        if(supplied==null||supplied.isBlank()){source=fixture(Files.createDirectory(root.resolve("built-in-artifact")),false);expected=ExtensionHost.digest(source);}
        else {source=Path.of(supplied);expected=System.getenv("FRAME_HARNESS_SHA256");}
        assertNotNull(expected,"Explicit artifact SHA-256 is required before running developer code");assertEquals(expected.toLowerCase(Locale.ROOT),ExtensionHost.digest(source));
        Path project=project(root), file=project.resolve("README.txt"),target=Files.createDirectories(Yaml.HOME.resolve("extensions")).resolve("harness-reviewed.jar");
        ExtensionJarValidator.install(source,target);assertEquals(expected.toLowerCase(Locale.ROOT),ExtensionHost.digest(target),"Artifact changed during staging");
        Editor editor=edt(()->{var e=new Editor(new String[0]);e.setVisible(true);e.folder(project);e.open(file);return e;});
        try{edt(()->{var host=host(editor);Set<String> before=new HashSet<>(editor.actions.keySet());
            for(int i=0;i<2;i++){
                host.enableReviewedExtension(target.getFileName().toString(),expected.toLowerCase(Locale.ROOT),host.activeProfile());assertEquals("Enabled",host.extensionStatus(target.getFileName().toString()));
                host.disableExtension(target.getFileName().toString());assertEquals("Disabled",host.extensionStatus(target.getFileName().toString()));assertEquals(before,new HashSet<>(editor.actions.keySet()),"Commands must be released on unload");
            }
            host.uninstallExtension(target.getFileName().toString());assertFalse(Files.exists(target));return null;
        });}finally{edt(()->{editor.dispose();return null;});}
    }
}
