package ch.framedev.ui;

import ch.framedev.config.Yaml;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import javax.swing.*;
import javax.tools.ToolProvider;
import java.awt.*;
import java.nio.file.*;
import java.util.concurrent.*;
import java.util.jar.*;
import static org.junit.jupiter.api.Assertions.*;

class ExtensionDeveloperModeTest {
    @TempDir static Path home;
    private static String previousHome;
    @BeforeAll static void setup()throws Exception{
        previousHome=System.getProperty("user.home");
        System.setProperty("user.home",home.toString());
        assertEquals(home.resolve(".framedev/editor").toAbsolutePath().normalize(),Yaml.HOME.toAbsolutePath().normalize());
        Yaml.install();
        var settings=Yaml.HOME.resolve("settings.yml");Files.writeString(settings,Files.readString(settings)
                .replace("autoUpdateExtensions: true","autoUpdateExtensions: false")
                .replace("languageServers: true","languageServers: false"));
    }
    @AfterAll static void restore(){System.setProperty("user.home",previousHome);}
    private static <T>T edt(Callable<T> operation)throws Exception{
        var task=new FutureTask<>(operation);SwingUtilities.invokeAndWait(task);return task.get();
    }
    private static ExtensionHost host(Editor editor)throws Exception{
        var field=Editor.class.getDeclaredField("extensions");field.setAccessible(true);return (ExtensionHost)field.get(editor);
    }
    private static void fixture(Path work,Path jar,String id,String version,String value,boolean fails)throws Exception{
        Path dir=Files.createTempDirectory(work,"compile-"),classes=Files.createDirectory(dir.resolve("classes"));
        Path source=Files.writeString(dir.resolve("Plugin.java"),"""
            package fixture;
            import ch.framedev.extensions.*;
            public class Plugin implements FrameExtension {
                public String id(){return "ID";}
                public String name(){return "Developer fixture";}
                public void activate(ExtensionContext context)throws Exception{
                    context.registerCommand("probe","Developer probe",()->context.status("VALUE"));
                    context.writeSetting("probe","VALUE");
                    FAILURE
                }
            }
            """.replace("ID",id).replace("VALUE",value).replace("FAILURE",fails?"throw new IllegalStateException(\"deliberate failure\");":""));
        assertEquals(0,ToolProvider.getSystemJavaCompiler().run(null,null,null,"--release","25","-cp",System.getProperty("java.class.path"),"-d",classes.toString(),source.toString()));
        try(var out=new JarOutputStream(Files.newOutputStream(jar))){
            out.putNextEntry(new JarEntry("fixture/Plugin.class"));Files.copy(classes.resolve("fixture/Plugin.class"),out);out.closeEntry();
            out.putNextEntry(new JarEntry("META-INF/services/ch.framedev.extensions.FrameExtension"));out.write("fixture.Plugin".getBytes());out.closeEntry();
            out.putNextEntry(new JarEntry(ExtensionMetadata.RESOURCE));out.write(("id="+id+"\nversion="+version+"\nauthor=Fixture\nminFrameVersion=1.0.0\nmaxFrameVersion=2.0.0\nminApiVersion=1\nmaxApiVersion=2\n").getBytes());out.closeEntry();
        }
    }
    @Test void actualReviewedSnapshotReloadProtectsDirtyDocumentsAndNormalExtensions(@TempDir Path work)throws Exception{
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless());
        Path source=work.resolve("dev.jar"),next=work.resolve("next.jar"),bad=work.resolve("bad.jar");
        String devId="fixture.dev",ordinaryId="fixture.normal",action="extension."+devId+".probe",ordinary="extension."+ordinaryId+".probe";
        Path normal=Files.createDirectories(Yaml.HOME.resolve("extensions")).resolve("normal-fixture.jar");
        fixture(work,source,devId,"1.0.0","first",false);
        fixture(work,next,devId,"1.0.1","second",false);
        fixture(work,bad,devId,"1.0.2","bad",true);
        fixture(work,normal,ordinaryId,"1.0.0","normal",false);
        var editor=edt(()->new Editor(new String[0]));
        try{edt(()->{
            var host=host(editor);var mode=host.developerMode();
            String original=host.activeProfile();
            assertFalse(mode.enabled());
            assertThrows(java.io.IOException.class,()->mode.inspect(source));
            host.enableExtension(normal.getFileName().toString());assertTrue(editor.actions.containsKey(ordinary));
            editor.open(null);editor.current().area.setText("unsaved contents");assertTrue(editor.current().dirty);
            host.beginDeveloperMode();var reviewed=mode.inspect(source);
            assertFalse(editor.actions.containsKey(action),"Inspection must never execute code");
            host.activateDeveloper(reviewed);
            assertNotNull(mode.active());editor.actions.get(action).actionPerformed(null);assertEquals("first",editor.status.getText());
            var firstAction=editor.actions.get(action);
            Files.copy(next,source,StandardCopyOption.REPLACE_EXISTING);
            assertTrue(mode.status(source).contains("fresh review"));
            assertThrows(java.io.IOException.class,()->host.activateDeveloper(reviewed));
            assertSame(firstAction,editor.actions.get(action),"Stale review must preserve the active snapshot");
            editor.actions.get(action).actionPerformed(null);assertEquals("first",editor.status.getText());
            host.activateDeveloper(mode.inspect(source));assertNotSame(firstAction,editor.actions.get(action));
            editor.actions.get(action).actionPerformed(null);assertEquals("second",editor.status.getText());
            assertTrue(editor.actions.containsKey(ordinary));
            assertEquals("unsaved contents",editor.current().area.getText());assertTrue(editor.current().dirty);
            assertFalse(Files.readString(Yaml.HOME.resolve("extensions/profiles.json")).contains("developer-test-"));
            assertThrows(java.io.IOException.class,()->host.activateDeveloper(mode.inspect(normal)));
            assertTrue(editor.actions.containsKey(ordinary));
            host.createProfile("Developer isolation",false);assertFalse(mode.enabled());assertFalse(editor.actions.containsKey(action));
            assertEquals("unsaved contents",editor.current().area.getText());assertTrue(editor.current().dirty);
            host.selectProfile(original);assertTrue(editor.actions.containsKey(ordinary));assertFalse(editor.actions.containsKey(action));
            host.beginDeveloperMode();
            host.activateDeveloper(mode.inspect(source));
            assertThrows(java.io.IOException.class,()->host.activateDeveloper(mode.inspect(bad)));
            assertFalse(editor.actions.containsKey(action));assertNull(mode.active());assertTrue(mode.logs().contains("Activation failed"));
            assertTrue(editor.actions.containsKey(ordinary));
            host.endDeveloperMode();assertFalse(mode.enabled());
            host.disableExtension(normal.getFileName().toString());host.uninstallExtension(normal.getFileName().toString());
            return null;
        });}finally{edt(()->{editor.dispose();return null;});}
    }
    @Test void explicitMavenBuildReportsRealExitAndNeverLoadsAnArtifact(@TempDir Path work)throws Exception{
        var mode=new ExtensionDeveloperMode();
        Path config=Yaml.HOME.resolve("executables.yml");String previous=Files.readString(config);
        String maven=System.getenv("FRAME_DEV_MAVEN");
        if(maven!=null&&!maven.isBlank())Files.writeString(config,"mvn: '"+maven.replace('\\','/').replace("'","''")+"'\n");
        try{
            Path pom=Files.writeString(work.resolve("pom.xml"),"""
                <project xmlns="http://maven.apache.org/POM/4.0.0">
                  <modelVersion>4.0.0</modelVersion><groupId>fixture</groupId>
                  <artifactId>developer-build</artifactId><version>1.0.0</version><packaging>pom</packaging>
                </project>
                """);
            edt(()->{mode.begin("Fixture");var stale=mode.inspectBuild(pom,true);
                Files.writeString(pom,Files.readString(pom)+"\n");
                assertThrows(java.io.IOException.class,()->mode.build(stale));mode.build(mode.inspectBuild(pom,true));return null;});
            awaitBuild(mode);
            assertTrue(edt(mode::buildStatus).contains("succeeded"),edt(mode::buildStatus));
            assertNull(edt(mode::active));
            Files.writeString(pom,"<not-a-pom>");
            edt(()->{mode.build(mode.inspectBuild(pom,true));return null;});awaitBuild(mode);
            assertTrue(edt(mode::buildStatus).contains("failed"),edt(mode::buildStatus));assertNull(edt(mode::active));
            edt(()->{mode.build(mode.inspectBuild(pom,true));mode.cancelBuild();assertEquals("Build cancelled",mode.buildStatus());return null;});
            assertFalse(edt(mode::building));assertTrue(edt(mode::logs).contains("No JAR loaded automatically."));
        }finally{edt(()->{mode.end();return null;});Files.writeString(config,previous);}
    }
    private static void awaitBuild(ExtensionDeveloperMode mode)throws Exception{
        long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(45);
        while(edt(mode::building)&&System.nanoTime()<deadline)Thread.sleep(100);
        assertFalse(edt(mode::building),"Maven build completion not received");
    }
    @Test void actualPaletteDialogOptInAndUnload(@TempDir Path work)throws Exception{
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless());
        Path jar=work.resolve("dialog.jar");fixture(work,jar,"fixture.dialogdev","1.0.0","dialog",false);
        Editor editor=edt(()->new Editor(new String[0]));
        try{edt(()->{
            var host=host(editor);var mode=host.developerMode();
            host.beginDeveloperMode();host.activateDeveloper(mode.inspect(jar));
            assertTrue(new CommandPalette(editor).commands().stream().anyMatch(c->c.id().equals("extensionDeveloperMode")));
            var failure=new java.util.concurrent.atomic.AtomicReference<Throwable>();
            var timer=new Timer(50,null);timer.addActionListener(e->{
                JDialog dialog=ExtensionSettingsTest.dialog("Extension developer mode");if(dialog==null)return;timer.stop();
                try{
                    var box=ExtensionSettingsTest.find(dialog,JCheckBox.class,c->"developerModeEnabled".equals(c.getName()));assertNotNull(box);assertTrue(box.isSelected());
                    var status=ExtensionSettingsTest.find(dialog,JLabel.class,c->"developerBuildStatus".equals(c.getName()));assertTrue(status.getText().contains("Reviewed artifact active"));
                    ExtensionSettingsTest.button(dialog,"Unload test extension").doClick();
                    assertNull(mode.active());assertFalse(editor.actions.containsKey("extension.fixture.dialogdev.probe"));
                    var log=ExtensionSettingsTest.find(dialog,JTextArea.class,c->"developerLogs".equals(c.getName()));assertTrue(log.getText().contains("Unloaded test extension"));
                    box.doClick();assertFalse(mode.enabled());
                }catch(Throwable ex){failure.set(ex);}finally{dialog.dispose();}
            });timer.start();
            var watchdog=new Timer(8000,e->{failure.set(new AssertionError("Developer dialog timed out"));var d=ExtensionSettingsTest.dialog("Extension developer mode");if(d!=null)d.dispose();});watchdog.setRepeats(false);watchdog.start();
            editor.actions.get("extensionDeveloperMode").actionPerformed(null);
            timer.stop();watchdog.stop();if(failure.get()!=null)throw new AssertionError(failure.get());return null;
        });}finally{edt(()->{editor.dispose();return null;});}
    }
}