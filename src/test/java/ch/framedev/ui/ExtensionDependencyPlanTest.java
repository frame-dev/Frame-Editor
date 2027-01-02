package ch.framedev.ui;

import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import javax.swing.*;
import javax.tools.ToolProvider;
import java.awt.*;
import java.net.URI;
import java.nio.file.*;
import java.util.*;
import java.util.List;
import java.util.concurrent.*;
import java.util.jar.*;
import ch.framedev.config.Yaml;
import static org.junit.jupiter.api.Assertions.*;

class ExtensionDependencyPlanTest {
    @TempDir static Path home;
    @BeforeAll static void setup()throws Exception{
        System.setProperty("user.home",home.toString());assertTrue(Yaml.HOME.startsWith(home));Yaml.install();
        Path settings=Yaml.HOME.resolve("settings.yml");var yaml=Yaml.read(settings);yaml.data().put("autoUpdateExtensions",false);yaml.data().put("autoUpdateLanguageServers",false);Files.writeString(settings,yaml.dump());
    }
    static ExtensionMetadata metadata(String id,String version,String required,String optional){
        var p=new Properties();p.setProperty("id",id);p.setProperty("version",version);p.setProperty("author","Fixture");p.setProperty("minFrameVersion","1.0.0");p.setProperty("maxFrameVersion","2.0.0");p.setProperty("minApiVersion","1");p.setProperty("maxApiVersion","2");p.setProperty("dependencies",required);p.setProperty("optionalDependencies",optional);return ExtensionMetadata.parse(p);
    }
    static OfficialExtensionUpdates.Indexed entry(String id,String version,String required,String optional){
        return new OfficialExtensionUpdates.Indexed(metadata(id,version,required,optional),new OfficialExtensionUpdates.Asset(id+".jar","a".repeat(64),URI.create("https://example.invalid/"+id)));
    }
    static ExtensionDependencyPlan.Plan plan(ExtensionMetadata root,boolean optional,List<OfficialExtensionUpdates.Indexed> entries,Map<String,List<OfficialExtensionBrowser.Local>> local){return ExtensionDependencyPlan.build(root,"Default",optional,entries,local,name->"Disabled");}
    @Test void topologicalSelectionAndOptionalOptIn(){
        var root=metadata("frame-csharp-lsp","1.0.0","frame-python-lsp:1.0.0:2.0.0","frame-rust-lsp:1.0.0:2.0.0");
        var python=entry("frame-python-lsp","1.1.0","frame-go-lsp:1.0.0:2.0.0","");var go=entry("frame-go-lsp","1.0.0","","");var rust=entry("frame-rust-lsp","1.0.0","","");
        var p=plan(root,false,List.of(python,go,rust),Map.of());assertTrue(p.applicable(),p.report());assertEquals(List.of("frame-go-lsp","frame-python-lsp"),p.steps().stream().map(ExtensionDependencyPlan.Step::id).toList());assertEquals(1,p.omittedOptional().size());assertTrue(p.report().contains("Dependencies for frame-csharp-lsp 1.0.0"));assertTrue(p.report().contains("Required by frame-python-lsp 1.1.0: frame-go-lsp 1.0.0 to < 2.0.0"));
        var optional=plan(root,true,List.of(python,go,rust),Map.of());assertTrue(optional.applicable(),optional.report());assertEquals(List.of("frame-go-lsp","frame-python-lsp","frame-rust-lsp"),optional.steps().stream().map(ExtensionDependencyPlan.Step::id).toList());assertTrue(optional.omittedOptional().isEmpty());
        assertFalse(plan(root,true,List.of(python,go),Map.of()).applicable());
    }
    @Test void transitiveConflictCycleAndCustomProtection(){
        var root=metadata("frame-csharp-lsp","1.0.0","frame-python-lsp:1.0.0:2.0.0;frame-rust-lsp:1.0.0:2.0.0","");
        var python=entry("frame-python-lsp","1.0.0","frame-go-lsp:1.0.0:2.0.0","");var rust=entry("frame-rust-lsp","1.0.0","frame-go-lsp:2.0.0:3.0.0","");var go=entry("frame-go-lsp","1.0.0","","");
        var conflict=plan(root,false,List.of(python,rust,go),Map.of());assertFalse(conflict.applicable());assertTrue(conflict.report().contains("frame-go-lsp"));assertTrue(conflict.report().contains("2.0.0"));
        var cycle=plan(root,false,List.of(entry("frame-python-lsp","1.0.0","frame-csharp-lsp:1.0.0:2.0.0",""),entry("frame-rust-lsp","1.0.0","","")),Map.of());assertFalse(cycle.applicable());assertTrue(cycle.report().contains("Dependency cycle"),cycle.report());
        var current=new OfficialExtensionBrowser.Local("custom.jar",metadata("frame-python-lsp","0.1.0","",""),null,false,false,"b".repeat(64));
        var custom=plan(root,false,List.of(python,rust,go),Map.of("frame-python-lsp",List.of(current)));assertFalse(custom.applicable());assertTrue(custom.report().contains("no automatic downgrade or custom replacement"));
        var installed=new OfficialExtensionBrowser.Local("frame-python-lsp.jar",metadata("frame-python-lsp","0.1.0","",""),null,true,false,"b".repeat(64));
        var upgrade=plan(metadata("frame-csharp-lsp","1.0.0","frame-python-lsp:1.0.0:2.0.0",""),false,List.of(entry("frame-python-lsp","1.1.0","","")),Map.of("frame-python-lsp",List.of(installed)));
        assertEquals(ExtensionDependencyPlan.Action.UPDATE,upgrade.steps().getFirst().action());assertEquals("b".repeat(64),upgrade.steps().getFirst().installed().digest());
    }
    @Test void compatibleUpdateCanResolveLaterSharedConstraint(){
        var root=metadata("frame-csharp-lsp","1.0.0","frame-go-lsp:1.0.0:3.0.0;frame-rust-lsp:1.0.0:2.0.0","");
        var current=new OfficialExtensionBrowser.Local("frame-go-lsp.jar",metadata("frame-go-lsp","1.0.0","",""),null,true,false,"b".repeat(64));
        var result=plan(root,false,List.of(entry("frame-go-lsp","2.1.0","",""),entry("frame-rust-lsp","1.0.0","frame-go-lsp:2.0.0:3.0.0","")),Map.of("frame-go-lsp",List.of(current)));
        assertTrue(result.applicable(),result.report());assertEquals(List.of(ExtensionDependencyPlan.Action.UPDATE,ExtensionDependencyPlan.Action.INSTALL),result.steps().stream().map(ExtensionDependencyPlan.Step::action).toList());
    }
    @Test void updateCannotBreakOtherInstalledDependentsEvenIfDisabled(){
        var root=metadata("frame-csharp-lsp","1.0.0","frame-python-lsp:2.0.0:3.0.0","");
        var current=new OfficialExtensionBrowser.Local("frame-python-lsp.jar",metadata("frame-python-lsp","1.0.0","",""),null,true,false,"b".repeat(64));
        var other=new OfficialExtensionBrowser.Local("frame-rust-lsp.jar",metadata("frame-rust-lsp","1.0.0","frame-python-lsp:1.0.0:2.0.0",""),null,true,false,"c".repeat(64));
        var result=plan(root,false,List.of(entry("frame-python-lsp","2.1.0","","")),Map.of("frame-python-lsp",List.of(current),"frame-rust-lsp",List.of(other)));
        assertFalse(result.applicable());assertTrue(result.report().contains("would break that installed extension"),result.report());assertTrue(result.report().contains("frame-rust-lsp"));
        assertFalse(OfficialExtensionUpdates.automaticDependencySafe(metadata("frame-python-lsp","2.1.0","",""),List.of(other.metadata())));
        assertFalse(OfficialExtensionUpdates.automaticDependencySafe(root,List.of()));
        assertTrue(OfficialExtensionUpdates.automaticDependencySafe(metadata("frame-python-lsp","1.1.0","",""),List.of(other.metadata())));
    }    static OfficialExtensionUpdates.Indexed fixture(Path root,String id,String version,String required,String optional)throws Exception{
        Path work=Files.createTempDirectory(root,"compile-");Path classes=Files.createDirectory(work.resolve("classes"));
        var source=Files.writeString(work.resolve("Provider.java"),"package fixture; public class Provider implements ch.framedev.extensions.FrameExtension { public String id(){return \""+id+"\";} public String name(){return \"Dependency fixture\";} public void activate(ch.framedev.extensions.ExtensionContext c){} }");
        assertEquals(0,ToolProvider.getSystemJavaCompiler().run(null,null,null,"--release","25","-cp",System.getProperty("java.class.path"),"-d",classes.toString(),source.toString()));
        Path jar=work.resolve(id+".jar");try(var out=new JarOutputStream(Files.newOutputStream(jar))){
            out.putNextEntry(new JarEntry("fixture/Provider.class"));Files.copy(classes.resolve("fixture/Provider.class"),out);out.closeEntry();
            out.putNextEntry(new JarEntry(ExtensionJarValidator.SERVICE));out.write("fixture.Provider\n".getBytes());out.closeEntry();
            out.putNextEntry(new JarEntry(ExtensionMetadata.RESOURCE));out.write(("id="+id+"\nversion="+version+"\nauthor=Fixture\nminFrameVersion=1.0.0\nmaxFrameVersion=2.0.0\nminApiVersion=1\nmaxApiVersion=2\ndependencies="+required+"\noptionalDependencies="+optional+"\n").getBytes());out.closeEntry();
        }
        return new OfficialExtensionUpdates.Indexed(ExtensionMetadata.read(jar),new OfficialExtensionUpdates.Asset(id+".jar",ExtensionHost.digest(jar),jar.toUri()));
    }
    static Path stageFixture(Path directory,ExtensionDependencyPlan.Step step)throws Exception{Path staged=Files.createTempFile(directory,".official-install-",".tmp");Files.copy(Path.of(step.candidate().asset().url()),staged,StandardCopyOption.REPLACE_EXISTING);return staged;}
    static <T>T edt(Callable<T> task)throws Exception{var future=new FutureTask<>(task);SwingUtilities.invokeAndWait(future);return future.get();}
    @Test void actualNativeBrowserReviewOptionalCancelAndApprovedExecution(@TempDir Path root)throws Exception{
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless());Path directory=Files.createDirectory(root.resolve("extensions"));
        var python=fixture(root,"frame-python-lsp","1.0.0","","");var go=fixture(root,"frame-go-lsp","1.0.0","","");
        var target=entry("frame-csharp-lsp","1.0.0","frame-python-lsp:1.0.0:2.0.0","frame-go-lsp:1.0.0:2.0.0");
        var catalog=List.of(python,go,target);var stagedCount=new java.util.concurrent.atomic.AtomicInteger();
        var task=new FutureTask<Void>(()->{
            var editor=new Editor(new String[0]);try(var host=new ExtensionHost(editor,directory)){host.start();var result=new CompletableFuture<Void>();int[] step={0};
                var timer=new javax.swing.Timer(40,null);timer.addActionListener(e->{
                    var browser=ExtensionSettingsTest.dialog("Official Extension Browser");if(browser==null)return;
                    var review=ExtensionSettingsTest.dialog("Review extension dependency plan");
                    try{
                        if(step[0]==0&&review==null){
                            var status=OfficialExtensionBrowserTest.find(browser,JLabel.class,"officialExtensionStatus");
                            var refresh=OfficialExtensionBrowserTest.find(browser,JButton.class,"officialRefresh");if(!status.getText().startsWith("3 official extensions")||!refresh.isEnabled())return;
                            var search=OfficialExtensionBrowserTest.find(browser,JTextField.class,"officialExtensionSearch");search.setText("csharp");
                            var planButton=OfficialExtensionBrowserTest.find(browser,JButton.class,"officialDependencyPlan");assertTrue(planButton.isEnabled());step[0]=1;SwingUtilities.invokeLater(()->planButton.doClick(0));
                        }else if(step[0]==1&&review!=null){
                            var text=OfficialExtensionBrowserTest.find(review,JTextArea.class,"dependencyPlanReport");var optional=OfficialExtensionBrowserTest.find(review,JCheckBox.class,"dependencyOptional");
                            assertFalse(optional.isSelected());assertTrue(text.getText().contains("INSTALL frame-python-lsp"));assertFalse(text.getText().contains("INSTALL frame-go-lsp"));
                            optional.doClick(0);assertTrue(text.getText().contains("INSTALL frame-go-lsp"));assertEquals(0,stagedCount.get());step[0]=2;
                            OfficialExtensionBrowserTest.find(review,JButton.class,"dependencyCancel").doClick(0);
                        }else if(step[0]==2&&review==null){
                            assertEquals(0,stagedCount.get());assertFalse(Files.exists(directory.resolve("frame-python-lsp.jar")));step[0]=3;
                            SwingUtilities.invokeLater(()->OfficialExtensionBrowserTest.find(browser,JButton.class,"officialDependencyPlan").doClick(0));
                        }else if(step[0]==3&&review!=null){
                            assertFalse(OfficialExtensionBrowserTest.find(review,JCheckBox.class,"dependencyOptional").isSelected());step[0]=4;
                            OfficialExtensionBrowserTest.find(review,JButton.class,"dependencyApply").doClick(0);
                        }else if(step[0]==4&&review==null){
                            var refresh=OfficialExtensionBrowserTest.find(browser,JButton.class,"officialRefresh");if(!refresh.isEnabled())return;
                            var status=OfficialExtensionBrowserTest.find(browser,JLabel.class,"officialExtensionStatus");if(!status.getText().contains("Completed:"))return;
                            assertEquals(1,stagedCount.get());assertEquals("Enabled",host.extensionStatus("frame-python-lsp.jar"));assertFalse(Files.exists(directory.resolve("frame-go-lsp.jar")));
                            assertFalse(Files.exists(directory.resolve("frame-csharp-lsp.jar")));assertTrue(OfficialExtensionBrowserTest.find(browser,JButton.class,"officialInstall").isEnabled());result.complete(null);
                        }
                    }catch(Throwable failure){result.completeExceptionally(failure);}finally{if(result.isDone()){timer.stop();if(review!=null)review.dispose();browser.dispose();}}
                });timer.start();var timeout=new javax.swing.Timer(15000,e->{if(!result.isDone()){result.completeExceptionally(new AssertionError("Dependency review did not finish at step "+step[0]));var d=ExtensionSettingsTest.dialog("Review extension dependency plan");if(d!=null)d.dispose();d=ExtensionSettingsTest.dialog("Official Extension Browser");if(d!=null)d.dispose();}});timeout.setRepeats(false);timeout.start();
                OfficialExtensionBrowser.show(editor,host,directory,()->{},()->catalog,(dir,stepPlan)->{stagedCount.incrementAndGet();return stageFixture(dir,stepPlan);});timer.stop();timeout.stop();result.get(1,TimeUnit.SECONDS);
            }finally{editor.dispose();}return null;
        });SwingUtilities.invokeAndWait(task);task.get();
    }
    @Test void actualVerifiedDependencyUpdateAndStageMismatchStopsWithoutMutation(@TempDir Path root)throws Exception{
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless());Path directory=Files.createDirectory(root.resolve("extensions"));
        var old=fixture(root,"frame-python-lsp","1.0.0","","");var next=fixture(root,"frame-python-lsp","2.0.0","","");
        Path installed=Files.copy(Path.of(old.asset().url()),directory.resolve(old.asset().name()));
        var target=metadata("frame-csharp-lsp","1.0.0","frame-python-lsp:2.0.0:3.0.0","");List<OfficialExtensionUpdates.Indexed> catalog=List.of(next);
        var release=new OfficialExtensionUpdates.Release(java.time.Instant.EPOCH,Map.of(old.asset().name(),old.asset()));
        assertTrue(OfficialExtensionUpdates.knownOfficialDigest(old.metadata().id(),old.asset().hash(),List.of(release)));
        assertFalse(OfficialExtensionUpdates.knownOfficialDigest(old.metadata().id(),"f".repeat(64),List.of(release)));
        var editor=edt(()->{var e=new Editor(new String[0]);e.setVisible(true);return e;});var host=edt(()->{var h=new ExtensionHost(editor,directory);h.start();return h;});
        try{
            edt(()->{host.enableReviewedExtension(installed.getFileName().toString(),old.asset().hash(),host.activeProfile());host.createProfile("Other",false);host.selectProfile("Default");return null;});
            var reviewed=edt(()->ExtensionDependencyPlan.build(target,host.activeProfile(),false,catalog,OfficialExtensionBrowser.installedSnapshot(directory),host::extensionStatus));assertEquals(ExtensionDependencyPlan.Action.UPDATE,reviewed.steps().getFirst().action());
            assertThrows(java.io.IOException.class,()->ExtensionDependencyExecutor.stage(directory,reviewed,(dir,step)->{Path bad=Files.createTempFile(dir,".official-install-",".tmp");Files.copy(installed,bad,StandardCopyOption.REPLACE_EXISTING);return bad;}));
            assertEquals(old.asset().hash(),ExtensionHost.digest(installed));try(var files=Files.list(directory)){assertTrue(files.noneMatch(f->f.getFileName().toString().startsWith(".official-install-")));}
            var hash=ExtensionDependencyExecutor.profileFingerprint(directory);var stages=ExtensionDependencyExecutor.stage(directory,reviewed,ExtensionDependencyPlanTest::stageFixture);
            var result=edt(()->ExtensionDependencyExecutor.apply(host,directory,target,catalog,reviewed,hash,stages));assertNull(result.failure(),result.report());assertEquals(List.of("UPDATE frame-python-lsp 2.0.0"),result.completed());
            assertEquals(next.asset().hash(),ExtensionHost.digest(installed));assertEquals("Enabled",edt(()->host.extensionStatus(installed.getFileName().toString())));assertTrue(ExtensionProfiles.open(directory).enabled("Other").isEmpty());
        }finally{edt(()->{host.close();editor.dispose();return null;});}
    }    @Test void trustedProfileActivationHonorsRequiredOrderAndUnloadsDependents(@TempDir Path root)throws Exception{
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless());Path directory=Files.createDirectory(root.resolve("extensions"));
        var csharp=fixture(root,"frame-csharp-lsp","1.0.0","frame-python-lsp:1.0.0:2.0.0","");
        var python=fixture(root,"frame-python-lsp","1.0.0","frame-go-lsp:1.0.0:2.0.0","");
        var go=fixture(root,"frame-go-lsp","1.0.0","","");
        var rust=fixture(root,"frame-rust-lsp","1.0.0","frame-ruby-lsp:1.0.0:2.0.0","");var ruby=fixture(root,"frame-ruby-lsp","1.0.0","frame-rust-lsp:1.0.0:2.0.0","");
        var profiles=ExtensionProfiles.open(directory);
        for(var entry:List.of(csharp,python,go,rust,ruby)){Files.copy(Path.of(entry.asset().url()),directory.resolve(entry.asset().name()));profiles.enable(entry.asset().name(),entry.asset().hash());}
        var editor=edt(()->{var e=new Editor(new String[0]);e.setVisible(true);return e;});var host=edt(()->{var h=new ExtensionHost(editor,directory);h.start();return h;});
        try{edt(()->{
            for(var entry:List.of(csharp,python,go))assertEquals("Enabled",host.extensionStatus(entry.asset().name()),"Restart topological activation: "+entry.metadata().id());
            for(var entry:List.of(rust,ruby))assertEquals("Needs review",host.extensionStatus(entry.asset().name()),"Cyclic trusted artifacts must not run");
            host.disableExtension(go.asset().name());assertEquals("Disabled",host.extensionStatus(go.asset().name()));assertEquals("Needs review",host.extensionStatus(csharp.asset().name()));assertEquals("Needs review",host.extensionStatus(python.asset().name()));
            host.enableReviewedExtension(go.asset().name(),go.asset().hash(),host.activeProfile());assertEquals("Enabled",host.extensionStatus(csharp.asset().name()));assertEquals("Enabled",host.extensionStatus(python.asset().name()));
            return null;
        });}finally{edt(()->{host.close();editor.dispose();return null;});}
    }    @Test void actualReviewedExecutionInstallsInOrderAndRejectsStaleProfile(@TempDir Path root)throws Exception{
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless());Path directory=Files.createDirectory(root.resolve("extensions"));
        var python=fixture(root,"frame-python-lsp","1.0.0","frame-go-lsp:1.0.0:2.0.0","");var go=fixture(root,"frame-go-lsp","1.0.0","","");
        var target=metadata("frame-csharp-lsp","1.0.0","frame-python-lsp:1.0.0:2.0.0","");var catalog=List.of(python,go);
        var editor=edt(()->{var e=new Editor(new String[0]);e.setVisible(true);return e;});var host=edt(()->{var h=new ExtensionHost(editor,directory);h.start();return h;});
        try{
            var plan=edt(()->ExtensionDependencyPlan.build(target,host.activeProfile(),false,catalog,OfficialExtensionBrowser.installedSnapshot(directory),host::extensionStatus));
            var oldHash=ExtensionDependencyExecutor.profileFingerprint(directory);var files=ExtensionDependencyExecutor.stage(directory,plan,ExtensionDependencyPlanTest::stageFixture);
            edt(()->{host.createProfile("Other",false);host.selectProfile("Other");return null;});
            var refused=edt(()->ExtensionDependencyExecutor.apply(host,directory,target,catalog,plan,oldHash,files));assertNotNull(refused.failure());assertTrue(refused.completed().isEmpty());assertTrue(files.values().stream().noneMatch(Files::exists));
            assertFalse(Files.exists(directory.resolve("frame-python-lsp.jar")));assertFalse(Files.exists(directory.resolve("frame-go-lsp.jar")));
            var beforeRootChange=edt(()->ExtensionDependencyPlan.build(target,host.activeProfile(),false,catalog,OfficialExtensionBrowser.installedSnapshot(directory),host::extensionStatus));
            var beforeRootHash=ExtensionDependencyExecutor.profileFingerprint(directory);var beforeRootStages=ExtensionDependencyExecutor.stage(directory,beforeRootChange,ExtensionDependencyPlanTest::stageFixture);
            var rootCandidate=fixture(root,"frame-csharp-lsp","1.0.0","frame-python-lsp:1.0.0:2.0.0","");Path concurrent=Files.copy(Path.of(rootCandidate.asset().url()),directory.resolve(rootCandidate.asset().name()));
            var rootRefused=edt(()->ExtensionDependencyExecutor.apply(host,directory,target,catalog,beforeRootChange,beforeRootHash,beforeRootStages));assertNotNull(rootRefused.failure());assertTrue(rootRefused.completed().isEmpty());assertFalse(Files.exists(directory.resolve("frame-python-lsp.jar")));assertEquals(rootCandidate.asset().hash(),ExtensionHost.digest(concurrent));Files.delete(concurrent);
            var reviewed=edt(()->ExtensionDependencyPlan.build(target,host.activeProfile(),false,catalog,OfficialExtensionBrowser.installedSnapshot(directory),host::extensionStatus));
            var hash=ExtensionDependencyExecutor.profileFingerprint(directory);var staged=ExtensionDependencyExecutor.stage(directory,reviewed,ExtensionDependencyPlanTest::stageFixture);
            var applied=edt(()->ExtensionDependencyExecutor.apply(host,directory,target,catalog,reviewed,hash,staged));assertNull(applied.failure(),applied.report());assertEquals(List.of("INSTALL frame-go-lsp 1.0.0","INSTALL frame-python-lsp 1.0.0"),applied.completed());
            assertEquals("Enabled",edt(()->host.extensionStatus("frame-python-lsp.jar")));assertEquals("Enabled",edt(()->host.extensionStatus("frame-go-lsp.jar")));
            assertFalse(Files.exists(directory.resolve("frame-csharp-lsp.jar")),"Root release requires separate approval");assertTrue(ExtensionProfiles.open(directory).enabled("Default").isEmpty());
        }finally{edt(()->{host.close();editor.dispose();return null;});}
    }
}
