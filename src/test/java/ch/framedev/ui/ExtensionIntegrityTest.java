package ch.framedev.ui;

import ch.framedev.config.Yaml;
import com.google.gson.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import javax.swing.*;
import javax.tools.ToolProvider;
import java.awt.*;
import java.io.*;
import java.net.URI;
import java.nio.file.*;
import java.time.Instant;
import java.util.*;
import java.util.List;
import java.util.concurrent.*;
import java.util.jar.*;
import static org.junit.jupiter.api.Assertions.*;

class ExtensionIntegrityTest {
    @TempDir static Path home;
    @BeforeAll static void setup()throws Exception{
        System.setProperty("user.home",home.toString());assertTrue(Yaml.HOME.startsWith(home));Yaml.install();
        Path settings=Yaml.HOME.resolve("settings.yml");var cfg=Yaml.read(settings);cfg.data().put("autoUpdateExtensions",false);cfg.data().put("autoUpdateLanguageServers",false);Files.writeString(settings,cfg.dump());
    }
    static Path provider(Path root,String id,String version,String marker,boolean fails,boolean classPath)throws Exception{
        Path work=Files.createTempDirectory(root,"provider-");Path classes=Files.createDirectory(work.resolve("classes"));
        String source="package fixture; public class Plugin implements ch.framedev.extensions.FrameExtension { public String id(){return \""+id+"\";} public String name(){return \"Fixture\";} public void activate(ch.framedev.extensions.ExtensionContext c){System.setProperty(\"fixture."+id+".activated\",\"yes\"); c.registerCommand(\"read\",\"Read resource\",()->{try(var in=getClass().getResourceAsStream(\"/marker.txt\")){System.setProperty(\"fixture."+id+".marker\",new String(in.readAllBytes()));System.setProperty(\"fixture."+id+".runtime\",java.nio.file.Path.of(getClass().getProtectionDomain().getCodeSource().getLocation().toURI()).toString());}catch(Exception e){throw new RuntimeException(e);}});"+(fails?"throw new IllegalStateException(\"fixture activation failure\");":"")+"} }";
        Path java=Files.writeString(work.resolve("Plugin.java"),source);
        assertEquals(0,ToolProvider.getSystemJavaCompiler().run(null,null,null,"--release","25","-cp",System.getProperty("java.class.path"),"-d",classes.toString(),java.toString()));
        Path jar=work.resolve(id+".jar");var manifest=new Manifest();manifest.getMainAttributes().put(Attributes.Name.MANIFEST_VERSION,"1.0");if(classPath)manifest.getMainAttributes().put(Attributes.Name.CLASS_PATH,"other.jar");
        try(var out=new JarOutputStream(Files.newOutputStream(jar),manifest)){
            ExtensionJarValidatorTest.entry(out,"fixture/Plugin.class",Files.readAllBytes(classes.resolve("fixture/Plugin.class")));
            ExtensionJarValidatorTest.entry(out,ExtensionJarValidator.SERVICE,"fixture.Plugin\n".getBytes());
            ExtensionJarValidatorTest.entry(out,ExtensionMetadata.RESOURCE,("id="+id+"\nversion="+version+"\nauthor=Fixture\nminFrameVersion=1.0.0\nmaxFrameVersion=2.0.0\nminApiVersion=1\nmaxApiVersion=2\n").getBytes());
            ExtensionJarValidatorTest.entry(out,"marker.txt",marker.getBytes());
        }return jar;
    }
    static <T>T edt(Callable<T> task)throws Exception{return ExtensionDependencyPlanTest.edt(task);}
    @Test void actualLazyResourcesLoadOnlyFromReviewedRuntimeSnapshot(@TempDir Path root)throws Exception{
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless());String id="fixture.snapshot";Path dir=Files.createDirectory(root.resolve("extensions"));
        Path first=provider(root,id,"1.0.0","old approved bytes",false,false),second=provider(root,id,"2.0.0","new bytes",false,false);
        Path installed=Files.copy(first,dir.resolve(id+".jar"));String old=ExtensionHost.digest(first),next=ExtensionHost.digest(second);
        var editor=edt(()->new Editor(new String[0]));var host=edt(()->{var h=new ExtensionHost(editor,dir);h.start();h.enableReviewedExtension(installed.getFileName().toString(),old,h.activeProfile());return h;});
        try{
            assertEquals("Enabled",edt(()->host.extensionStatus(installed.getFileName().toString())));
            // The class loader must not hold the installed path open, and a lazy resource
            // lookup after its replacement still reads the exact previously approved copy.
            Files.copy(second,installed,StandardCopyOption.REPLACE_EXISTING);
            edt(()->{editor.actions.get("extension."+id+".read").actionPerformed(null);return null;});
            assertEquals("old approved bytes",System.getProperty("fixture."+id+".marker"));
            Path snapshot=Path.of(System.getProperty("fixture."+id+".runtime"));assertNotEquals(installed.toRealPath(),snapshot.toRealPath());assertEquals(old,ExtensionHost.digest(snapshot));
            edt(()->{host.createProfile("Other",false);host.selectProfile("Default");return null;});
            assertFalse(Files.exists(snapshot));assertEquals("Needs review",edt(()->host.extensionStatus(installed.getFileName().toString())));
            edt(()->{host.enableReviewedExtension(installed.getFileName().toString(),next,host.activeProfile());editor.actions.get("extension."+id+".read").actionPerformed(null);return null;});
            assertEquals("new bytes",System.getProperty("fixture."+id+".marker"));
        }finally{edt(()->{host.close();editor.dispose();return null;});}
    }
    @Test void manifestClasspathAndFailedActivationNeverLeakContributions(@TempDir Path root)throws Exception{
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless());Path dir=Files.createDirectory(root.resolve("extensions"));
        String classpath="fixture.classpath",bad="fixture.failed",good="fixture.good";
        Path linked=Files.copy(provider(root,classpath,"1.0.0","bad",false,true),dir.resolve(classpath+".jar"));
        Path failed=Files.copy(provider(root,bad,"1.0.0","bad",true,false),dir.resolve(bad+".jar"));Path valid=Files.copy(provider(root,good,"1.0.0","good",false,false),dir.resolve(good+".jar"));
        assertThrows(IOException.class,()->ExtensionJarValidator.inspect(linked));var profiles=ExtensionProfiles.open(dir);
        for(Path p:List.of(linked,failed,valid))profiles.enable(p.getFileName().toString(),ExtensionHost.digest(p));
        var editor=edt(()->new Editor(new String[0]));var host=edt(()->{var h=new ExtensionHost(editor,dir);h.start();return h;});
        try{edt(()->{
            assertEquals("Needs review",host.extensionStatus(linked.getFileName().toString()));assertNull(System.getProperty("fixture."+classpath+".activated"));
            assertEquals("Needs review",host.extensionStatus(failed.getFileName().toString()));assertNull(editor.actions.get("extension."+bad+".read"));
            assertEquals("Enabled",host.extensionStatus(valid.getFileName().toString()));editor.actions.get("extension."+good+".read").actionPerformed(null);return null;
        });assertEquals("good",System.getProperty("fixture."+good+".marker"));}
        finally{edt(()->{host.close();editor.dispose();return null;});}
    }
    @Test void interruptedStagingAndOldTrustCannotActivateNewInstall(@TempDir Path root)throws Exception{
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless());Path dir=Files.createDirectory(root.resolve("extensions"));
        Path source=provider(root,"frame-python-lsp","1.0.0","new",false,false);String name=source.getFileName().toString(),hash=ExtensionHost.digest(source);
        var candidate=new OfficialExtensionUpdates.Indexed(ExtensionMetadata.read(source),new OfficialExtensionUpdates.Asset(name,hash,URI.create("https://example.invalid/fixture")));
        var profiles=ExtensionProfiles.open(dir);profiles.enable(name,hash);
        assertThrows(IOException.class,()->OfficialExtensionUpdates.stageInstall(dir,candidate,(url,path,limit)->{Files.writeString(path,"partial");throw new InterruptedIOException("interrupted fixture");}));
        try(var files=Files.list(dir)){assertTrue(files.noneMatch(p->p.getFileName().toString().startsWith(".official-install-")));}
        assertEquals(hash,ExtensionProfiles.open(dir).enabled().get(name));assertFalse(Files.exists(dir.resolve(name)));
        var editor=edt(()->new Editor(new String[0]));var host=edt(()->{var h=new ExtensionHost(editor,dir);h.start();return h;});
        try{
            Path staged=OfficialExtensionUpdates.stageInstall(dir,candidate,(url,path,limit)->Files.copy(source,path,StandardCopyOption.REPLACE_EXISTING));
            edt(()->{assertEquals(name,host.installOfficial(candidate,staged));assertEquals("Disabled",host.extensionStatus(name));return null;});
            assertEquals(hash,ExtensionHost.digest(dir.resolve(name)));assertTrue(ExtensionProfiles.open(dir).enabled().isEmpty());
            edt(()->{host.close();return null;});
            var restarted=edt(()->{var h=new ExtensionHost(editor,dir);h.start();return h;});
            try{assertEquals("Disabled",edt(()->restarted.extensionStatus(name)));assertNull(editor.actions.get("extension.frame-python-lsp.read"));}
            finally{edt(()->{restarted.close();return null;});}
        }finally{edt(()->{host.close();editor.dispose();return null;});}
    }
    @Test void duplicateMalformedCatalogAndTruncatedDownloadFailClosed(@TempDir Path dir)throws Exception{
        assertThrows(IOException.class,()->OfficialExtensionUpdates.strictJson("{\"schema\":1,\"schema\":2}"));
        assertThrows(IOException.class,()->OfficialExtensionUpdates.strictJson("{\"schema\":1,}"));
        assertThrows(IOException.class,()->OfficialExtensionUpdates.strictJson("{} {}"));
        var invalid=OfficialExtensionUpdates.strictJson("{\"schema\":\"1\",\"extensions\":[]}").getAsJsonObject();
        assertThrows(IOException.class,()->OfficialExtensionUpdates.parseIndex(invalid,new OfficialExtensionUpdates.Release(Instant.EPOCH,Map.of())));
        assertThrows(IOException.class,()->OfficialExtensionUpdates.copyDownload(new ByteArrayInputStream(new byte[2]),new ByteArrayOutputStream(),10,3));
        assertThrows(IOException.class,()->OfficialExtensionUpdates.copyDownload(new ByteArrayInputStream(new byte[5]),new ByteArrayOutputStream(),4,-1));
        var result=new FutureTask<Boolean>(()->{Thread.currentThread().interrupt();try{OfficialExtensionUpdates.copyDownload(new ByteArrayInputStream(new byte[1]),new ByteArrayOutputStream(),4,1);return false;}catch(InterruptedIOException expected){return true;}finally{Thread.interrupted();}});
        Thread.ofVirtual().start(result);assertTrue(result.get());
        ExtensionProfiles.open(dir);Path profile=dir.resolve("profiles.json");Files.writeString(profile,"{\"schema\":1,\"active\":\"Default\",\"profiles\":{\"Default\":{},\"Default\":{}}}");
        assertThrows(IOException.class,()->ExtensionProfiles.open(dir));
    }
    @Test void linkedReviewedArtifactAndProfileManifestRefused(@TempDir Path root)throws Exception{
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless());Path dir=Files.createDirectory(root.resolve("extensions"));
        Path source=provider(root,"fixture.link","1.0.0","linked",false,false),link=dir.resolve("fixture.link.jar");
        try{Files.createSymbolicLink(link,source);}catch(IOException|UnsupportedOperationException unavailable){Assumptions.assumeTrue(false,"Symbolic links unavailable: "+unavailable.getClass().getSimpleName());}
        String hash=ExtensionHost.digest(source);var profiles=ExtensionProfiles.open(dir);profiles.enable(link.getFileName().toString(),hash);
        var editor=edt(()->new Editor(new String[0]));var host=edt(()->{var h=new ExtensionHost(editor,dir);h.start();return h;});
        try{edt(()->{assertEquals("Needs review",host.extensionStatus(link.getFileName().toString()));assertThrows(IOException.class,()->host.enableReviewedExtension(link.getFileName().toString(),hash,host.activeProfile()));assertNull(System.getProperty("fixture.fixture.link.activated"));return null;});}
        finally{edt(()->{host.close();editor.dispose();return null;});}
        Path manifest=dir.resolve("profiles.json"),outside=Files.move(manifest,root.resolve("outside.json"));Files.createSymbolicLink(manifest,outside);assertThrows(IOException.class,()->ExtensionProfiles.open(dir));assertTrue(Files.isRegularFile(outside));
    }
    @Test void actualManualEnableReviewRejectsChangedBytesDuringModal(@TempDir Path root)throws Exception{
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless());String id="fixture.manual";Path dir=Files.createDirectory(root.resolve("extensions"));
        Path source=provider(root,id,"1.0.0","old",false,false),next=provider(root,id,"2.0.0","new",false,false),installed=Files.copy(source,dir.resolve(id+".jar"));String hash=ExtensionHost.digest(source);
        var work=new FutureTask<Void>(()->{var editor=new Editor(new String[0]);try(var host=new ExtensionHost(editor,dir)){
            host.start();var result=new CompletableFuture<Void>();int[] step={0};
            var timer=new javax.swing.Timer(40,null);timer.addActionListener(e->{var dialog=ExtensionSettingsTest.dialog("Extensions");if(dialog==null)return;
                try{if(step[0]==0){var list=ExtensionSettingsTest.find(dialog,JList.class,l->l.getModel().getSize()>0);if(list==null)return;list.setSelectedIndex(0);step[0]=1;SwingUtilities.invokeLater(()->ExtensionSettingsTest.button(dialog,"Enable").doClick(0));}
                    else if(step[0]==1){var review=ExtensionSettingsTest.dialog("Trust extension");if(review==null)return;var pane=ExtensionSettingsTest.find(review,JOptionPane.class,p->true);assertTrue(pane.getMessage().toString().contains(hash));Files.copy(next,installed,StandardCopyOption.REPLACE_EXISTING);step[0]=2;pane.setValue(JOptionPane.YES_OPTION);}
                    else if(step[0]==2&&ExtensionSettingsTest.dialog("Trust extension")==null){assertEquals("Disabled",host.extensionStatus(installed.getFileName().toString()));assertTrue(ExtensionProfiles.open(dir).enabled().isEmpty());assertNull(editor.actions.get("extension."+id+".read"));result.complete(null);dialog.dispose();}
                }catch(Throwable failure){result.completeExceptionally(failure);dialog.dispose();var review=ExtensionSettingsTest.dialog("Trust extension");if(review!=null)review.dispose();}
            });timer.start();var timeout=new javax.swing.Timer(10000,e->{if(!result.isDone()){result.completeExceptionally(new AssertionError("Manual trust review did not finish at "+step[0]));for(Window w:Window.getWindows())if(w instanceof JDialog d&&Set.of("Extensions","Trust extension").contains(d.getTitle()))d.dispose();}});timeout.setRepeats(false);timeout.start();host.show();timer.stop();timeout.stop();result.get(1,TimeUnit.SECONDS);
        }finally{editor.dispose();}return null;});SwingUtilities.invokeAndWait(work);work.get();
    }
    @Test void staleProfileAndDuplicateTrustedIdentityDoNotActivate(@TempDir Path root)throws Exception{
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless());Path dir=Files.createDirectory(root.resolve("extensions"));String id="fixture.duplicate";
        Path source=provider(root,id,"1.0.0","one",false,false),first=Files.copy(source,dir.resolve("one.jar")),second=Files.copy(source,dir.resolve("two.jar"));
        String hash=ExtensionHost.digest(source);var profiles=ExtensionProfiles.open(dir);profiles.enable("one.jar",hash);profiles.enable("two.jar",hash);
        // An abandoned private install directory is never an ordinary installed JAR.
        Path orphan=Files.createDirectory(dir.resolve(".extension-publish-interrupted"));Files.copy(source,orphan.resolve("abandoned.jar"));
        var editor=edt(()->new Editor(new String[0]));var host=edt(()->{var h=new ExtensionHost(editor,dir);h.start();return h;});
        try{edt(()->{
            assertEquals("Needs review",host.extensionStatus("one.jar"));assertEquals("Needs review",host.extensionStatus("two.jar"));assertNull(editor.actions.get("extension."+id+".read"));
            host.disableExtension("two.jar");assertEquals("Enabled",host.extensionStatus("one.jar"));assertNotNull(editor.actions.get("extension."+id+".read"));return null;
        });
            // An independent window revokes the old trust. A stale host is not allowed
            // to reactivate from its obsolete in-memory profile manifest.
            ExtensionProfiles.open(dir).disable("one.jar");
            edt(()->{assertThrows(IOException.class,()->host.enableReviewedExtension("one.jar",hash,host.activeProfile()));assertNull(editor.actions.get("extension."+id+".read"));assertEquals("Needs review",host.extensionStatus("one.jar"));return null;});
            assertTrue(ExtensionProfiles.open(dir).enabled().isEmpty());assertTrue(Files.isRegularFile(first));assertTrue(Files.isRegularFile(second));assertTrue(Files.isRegularFile(orphan.resolve("abandoned.jar")));
        }finally{edt(()->{host.close();editor.dispose();return null;});}
    }
}
