package ch.framedev.ui;

import ch.framedev.config.*;
import ch.framedev.editor.LanguageServers;
import org.eclipse.lsp4j.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.io.TempDir;
import javax.swing.*;
import java.awt.*;
import java.nio.file.*;
import java.util.List;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.BooleanSupplier;
import static org.junit.jupiter.api.Assertions.*;

class NugetPackagesTest {
    @TempDir static Path home;
    @BeforeAll static void configure()throws Exception{
        System.setProperty("user.home",home.toString());assertTrue(Yaml.HOME.startsWith(home));Yaml.install();
        var settings=Yaml.read(Yaml.HOME.resolve("settings.yml"));settings.data().put("autoUpdateExtensions",false);settings.data().put("autoUpdateLanguageServers",false);Files.writeString(Yaml.HOME.resolve("settings.yml"),settings.dump());
    }
    @Test void explicitSourceProjectAndReviewedMutationBoundaries(@TempDir Path root)throws Exception{
        Path nested=Files.createDirectories(root.resolve("app")),project=Files.writeString(nested.resolve("App.csproj"),"<Project><ItemGroup><PackageReference Include='Example' Version='1.0.0'/></ItemGroup></Project>");
        Files.writeString(Files.createDirectories(root.resolve("obj")).resolve("Hidden.csproj"),"<Project/>");
        assertEquals(List.of(project.toRealPath()),NugetPackages.projects(root));var snapshot=NugetPackages.inspect(root,project);
        assertEquals(List.of(new NugetPackages.Package("Example","1.0.0")),snapshot.references());
        Path dotnet=Path.of("dotnet");
        assertEquals(List.of("dotnet","add",snapshot.path().toString(),"package","Example","--version","1.1.0","--no-restore"),NugetPackages.editCommand(dotnet,snapshot,NugetPackages.Operation.UPDATE,"Example","1.1.0"));
        assertThrows(java.io.IOException.class,()->NugetPackages.editCommand(dotnet,snapshot,NugetPackages.Operation.ADD,"Example","1.1.0"));
        assertThrows(java.io.IOException.class,()->NugetPackages.editCommand(dotnet,snapshot,NugetPackages.Operation.UPDATE,"Other","1.1.0"));
        assertThrows(java.io.IOException.class,()->NugetPackages.editCommand(dotnet,snapshot,NugetPackages.Operation.ADD,"--source","1.1.0"));
        assertThrows(java.io.IOException.class,()->NugetPackages.editCommand(dotnet,snapshot,NugetPackages.Operation.ADD,"Other","*"));
        assertThrows(java.io.IOException.class,()->NugetPackages.source("https://user:secret@example.org/v3/index.json"));
        assertThrows(java.io.IOException.class,()->NugetPackages.source("https://example.org/?token=secret"));
        assertThrows(java.io.IOException.class,()->NugetPackages.restoreCommand(dotnet,snapshot,NugetPackages.PUBLIC_SOURCE,true));
        assertTrue(NugetPackages.restoreCommand(dotnet,snapshot,root.toString(),true).contains("-p:NuGetAudit=false"));
        Files.writeString(project,"<Project/>");assertThrows(java.io.IOException.class,()->NugetPackages.verify(root,snapshot));
        Files.writeString(root.resolve("Directory.Packages.props"),"<Project/>");var centrally=NugetPackages.inspect(root,project);
        assertTrue(centrally.central());assertThrows(java.io.IOException.class,()->NugetPackages.editCommand(dotnet,centrally,NugetPackages.Operation.ADD,"Example","1.1.0"));
        Files.writeString(project,"<!DOCTYPE Project [<!ENTITY bad SYSTEM 'file:///never-read'>]><Project>&bad;</Project>");
        assertThrows(Exception.class,()->NugetPackages.inspect(root,project));
    }
    @Test void actualSearchFormatRequiresVersionAndRejectsErrors()throws Exception{
        assertEquals(List.of(new NugetPackages.Package("Demo","2.0.1"),new NugetPackages.Package("Demo","1.0.0")),
                NugetPackages.parseSearch("{\"version\":2,\"problems\":[],\"searchResult\":[{\"sourceName\":\"fixture\",\"packages\":[{\"id\":\"Demo\",\"version\":\"1.0.0\"},{\"id\":\"Demo\",\"version\":\"2.0.1\"}]}]}"));
        assertThrows(java.io.IOException.class,()->NugetPackages.parseSearch("{\"problems\":[{}],\"searchResult\":[]}"));
        assertEquals(List.of(new NugetPackages.Package("Best","2.1.0"),new NugetPackages.Package("Other","3.0.0")),
                NugetPackages.parseSearch("{\"version\":2,\"problems\":[],\"searchResult\":[{\"packages\":[{\"id\":\"Best\",\"latestVersion\":\"2.1.0\"},{\"id\":\"Other\",\"latestVersion\":\"3.0.0\"}]}]}"));
        assertThrows(java.io.IOException.class,()->NugetPackages.parseSearch("not JSON"));
    }
    private static <T>T edt(Callable<T> action)throws Exception{return OfficialLanguageProvisioningTest.edt(action);}
    private static void waitFor(Callable<Boolean> condition)throws Exception{
        long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(45);while(!condition.call()&&System.nanoTime()<deadline)Thread.sleep(80);assertTrue(condition.call(),"Native UI did not reach expected state");
    }
    private static Editor editor(Path fixture,Path project)throws Exception{
        var compiler=new OfficialLanguageProvisioningTest();compiler.fixture=Files.createDirectory(fixture.resolve("extension-build"));
        Path stage=compiler.compileOfficial("csharp"),dir=Files.createDirectories(Yaml.HOME.resolve("extensions"));
        Path jar=Files.copy(stage,dir.resolve("frame-csharp-lsp.jar"),StandardCopyOption.REPLACE_EXISTING);
        return edt(()->{var e=new Editor(new String[0]);var host=OfficialLanguageProvisioningTest.host(e);host.enableReviewedExtension(jar.getFileName().toString(),ExtensionHost.digest(jar),host.activeProfile());e.folder(project);return e;});
    }
    @Test void officialCsharpCommandAndDialogDirtyDescriptorProtection(@TempDir Path fixture)throws Exception{
        Path root=Files.createDirectory(fixture.resolve("project")).toRealPath(),file=Files.writeString(root.resolve("Demo.csproj"),"<Project/>");
        Editor editor=editor(fixture,root);NugetManager manager=edt(()->{
            assertTrue(ExtensionHostCapabilities.CURRENT.supports("languages.project-packages",1));
            assertTrue(new CommandPalette(editor).commands().stream().anyMatch(c->c.name().contains("NuGet")));
            editor.open(file);editor.current().area.append("\n<!-- dirty -->");
            var m=new NugetManager(editor,root,()->true);
            m.dialog().setAutoRequestFocus(false);m.dialog().setFocusableWindowState(false);m.dialog().addNotify();m.dialog().validate();return m;
        });
        try{
            waitFor(()->edt(()->label(manager.dialog()).getText().startsWith("Project selected")));
            edt(()->{button(manager.dialog(),"Add + restore").doClick();assertTrue(label(manager.dialog()).getText().contains("dirty"));return null;});
            assertEquals("<Project/>",Files.readString(file));assertTrue(edt(()->editor.current().dirty));
        }finally{edt(()->{manager.dialog().dispose();editor.dispose();return null;});LanguageServers.awaitShutdowns();}
    }
    private static JLabel label(JDialog d){return OfficialExtensionBrowserTest.find(d,JLabel.class,"nugetStatus");}
    private static JButton button(Container root,String text){
        for(Component c:root.getComponents()){if(c instanceof JButton b&&text.equals(b.getText()))return b;if(c instanceof Container child){var b=button(child,text);if(b!=null)return b;}}return null;
    }
    private static final BooleanSupplier NO_CANCEL=()->false;
    private static Map<String,String> environment(Path fixture){
        return Map.of("DOTNET_CLI_HOME",fixture.resolve("cli-home").toString(),"NUGET_PACKAGES",fixture.resolve("packages").toString(),"DOTNET_SKIP_FIRST_TIME_EXPERIENCE","1");
    }
    @Test @EnabledIfEnvironmentVariable(named="FRAME_NUGET_REAL",matches="true")
    void realSdkSearchAddUpdateRestoreBuildAndRemove(@TempDir Path fixture)throws Exception{
        Path dotnet=NugetPackages.sdk(),root=Files.createDirectory(fixture.resolve("app")).toRealPath(),local=Files.createDirectory(fixture.resolve("feed")).toRealPath();
        Map<String,String> env=environment(fixture);
        var search=NugetPackages.parseSearch(NugetPackages.run(root,NugetPackages.searchCommand(dotnet,"Newtonsoft.Json",NugetPackages.PUBLIC_SOURCE,true),env,NO_CANCEL));
        assertTrue(search.contains(new NugetPackages.Package("Newtonsoft.Json","13.0.3")));
        String sdk=NugetPackages.run(root,List.of(dotnet.toString(),"--version"),env,NO_CANCEL).strip();
        String major=sdk.split("\\.")[0];assertTrue(major.matches("[0-9]+"),sdk);
        Path project=Files.writeString(root.resolve("Demo.csproj"),"<Project Sdk=\"Microsoft.NET.Sdk\"><PropertyGroup><OutputType>Exe</OutputType><TargetFramework>net"+major+".0</TargetFramework></PropertyGroup></Project>");
        Path source=Files.writeString(root.resolve("Program.cs"),"using Newtonsoft.Json; System.Console.WriteLine(JsonConvert.SerializeObject(new { Value = 42 }));");
        var snapshot=NugetPackages.inspect(root,project);
        NugetPackages.run(root,NugetPackages.editCommand(dotnet,snapshot,NugetPackages.Operation.ADD,"Newtonsoft.Json","13.0.3"),env,NO_CANCEL);
        var added=NugetPackages.inspect(root,project);assertTrue(added.references().contains(new NugetPackages.Package("Newtonsoft.Json","13.0.3")));
        NugetPackages.run(root,NugetPackages.restoreCommand(dotnet,added,NugetPackages.PUBLIC_SOURCE,false),env,NO_CANCEL);
        String output=NugetPackages.run(root,List.of(dotnet.toString(),"run","--project",project.toString(),"--no-restore"),env,NO_CANCEL);
        assertTrue(output.contains("{\"Value\":42}"),output);
        // Cache-only restore: explicit local source, no external source and package already present.
        NugetPackages.run(root,NugetPackages.restoreCommand(dotnet,added,local.toString(),true),env,NO_CANCEL);
        NugetPackages.run(root,NugetPackages.editCommand(dotnet,added,NugetPackages.Operation.UPDATE,"Newtonsoft.Json","13.0.4"),env,NO_CANCEL);
        var updated=NugetPackages.inspect(root,project);assertTrue(updated.references().contains(new NugetPackages.Package("Newtonsoft.Json","13.0.4")));
        NugetPackages.run(root,NugetPackages.restoreCommand(dotnet,updated,NugetPackages.PUBLIC_SOURCE,false),env,NO_CANCEL);
        assertTrue(NugetPackages.run(root,List.of(dotnet.toString(),"run","--project",project.toString(),"--no-restore"),env,NO_CANCEL).contains("{\"Value\":42}"));
        NugetPackages.run(root,NugetPackages.editCommand(dotnet,updated,NugetPackages.Operation.REMOVE,"Newtonsoft.Json",""),env,NO_CANCEL);
        var removed=NugetPackages.inspect(root,project);assertTrue(removed.references().isEmpty());
        NugetPackages.run(root,NugetPackages.restoreCommand(dotnet,removed,local.toString(),true),env,NO_CANCEL);
        assertThrows(java.io.IOException.class,()->NugetPackages.run(root,List.of(dotnet.toString(),"build",project.toString(),"--no-restore"),env,NO_CANCEL),"Removed namespace must no longer compile");
        Files.writeString(source,"System.Console.WriteLine(42);");assertTrue(NugetPackages.run(root,List.of(dotnet.toString(),"run","--project",project.toString(),"--no-restore"),env,NO_CANCEL).contains("42"));
        System.out.println("REAL NUGET search add restore import/build cached local-source restore update remove verified");
    }
    @Test void cancellationStopsOnlyOwnedProcess(@TempDir Path fixture)throws Exception{
        Path started=fixture.resolve("started"),finished=fixture.resolve("finished");
        Path javaFile=Files.writeString(fixture.resolve("Slow.java"),"class Slow { public static void main(String[] x)throws Exception { java.nio.file.Files.writeString(java.nio.file.Path.of(x[0]),\"started\"); Thread.sleep(15000); java.nio.file.Files.writeString(java.nio.file.Path.of(x[1]),\"finished\"); }}");
        var cancel=new java.util.concurrent.atomic.AtomicBoolean();
        var job=CompletableFuture.runAsync(()->{
            try{NugetPackages.run(fixture,List.of(JdkHomes.javaExecutable(Path.of(System.getProperty("java.home"))).toString(),javaFile.toString(),started.toString(),finished.toString()),Map.of(),cancel::get);throw new AssertionError("Cancellation did not interrupt operation");}
            catch(InterruptedException expected){}catch(Exception ex){throw new CompletionException(ex);}
        });
        waitFor(()->Files.exists(started));cancel.set(true);job.get(10,TimeUnit.SECONDS);assertFalse(Files.exists(finished));
    }
    @Test @EnabledIfEnvironmentVariable(named="FRAME_NUGET_LSP",matches="true")
    void realReviewedDialogRestoresAndReindexesCsharpWithoutLosingDirtyBuffer(@TempDir Path fixture)throws Exception{
        Path dotnet=NugetPackages.sdk();Map<String,String> env=environment(fixture);
        Path root=Files.createDirectory(fixture.resolve("app")).toRealPath();
        String sdk=NugetPackages.run(root,List.of(dotnet.toString(),"--version"),env,NO_CANCEL).strip(),major=sdk.split("\\.")[0];
        Path project=Files.writeString(root.resolve("Demo.csproj"),"<Project Sdk=\"Microsoft.NET.Sdk\"><PropertyGroup><OutputType>Exe</OutputType><TargetFramework>net"+major+".0</TargetFramework></PropertyGroup></Project>");
        NugetPackages.run(root,NugetPackages.restoreCommand(dotnet,NugetPackages.inspect(root,project),NugetPackages.PUBLIC_SOURCE,false),env,NO_CANCEL);
        String code="using Newtonsoft.Json;\nclass Program { static void Main() { var result = JsonConvert.SerializeObject(42); } }\n";
        Path source=Files.writeString(root.resolve("Program.cs"),code);
        List<String> command;
        try{command=List.of(Runners.executable("csharp-ls").toString());}
        catch(java.io.IOException missing){
            assertTrue(ManagedLanguageServers.update("csharp",List.of("csharp-ls"),List.of(),List.of()));
            command=ManagedLanguageServers.command("csharp",List.of("csharp-ls"));assertNotEquals(List.of("csharp-ls"),command);
        }
        Path serverConfig=Yaml.HOME.resolve("servers.yml");var settings=Yaml.read(serverConfig);settings.data().put("csharp",command);Files.writeString(serverConfig,settings.dump());
        Editor editor=editor(fixture,root);NugetManager manager=null;
        try{
            var doc=edt(()->{editor.open(source);editor.current().area.append("// unsaved source buffer\n");return editor.current();});
            String dirty=edt(()->doc.area.getText());assertTrue(doc.dirty);var old=doc.server;assertNotNull(old);
            old.query(dirty,(service,document)->CompletableFuture.completedFuture(Boolean.TRUE)).get(60,TimeUnit.SECONDS);assertTrue(old.connectionGeneration()>0);
            manager=edt(()->{var m=new NugetManager(editor,root,()->true,env);m.dialog().setAutoRequestFocus(false);m.dialog().setFocusableWindowState(false);m.dialog().addNotify();m.dialog().validate();return m;});
            var dialog=manager.dialog();waitFor(()->edt(()->label(dialog).getText().startsWith("Project selected")));
            edt(()->{
                OfficialExtensionBrowserTest.find(dialog,JTextField.class,"nugetQuery").setText("Newtonsoft.Json");
                button(dialog,"Search").doClick(0);return null;
            });
            waitFor(()->edt(()->!label(dialog).getText().startsWith("Searching explicit NuGet source")));
            assertTrue(edt(()->label(dialog).getText().contains("package/version results")),edt(()->label(dialog).getText()));
            edt(()->{
                // Exact version selection uses the real package search list; manual older versions remain allowed.
                var results=OfficialExtensionBrowserTest.find(dialog,JList.class,"nugetResults");
                assertTrue(results.getModel().getSize()>0);
                int index=-1;for(int i=0;i<results.getModel().getSize();i++)if(results.getModel().getElementAt(i) instanceof NugetPackages.Package p&&p.id().equalsIgnoreCase("Newtonsoft.Json")){index=i;break;}
                assertTrue(index>=0);results.setSelectedIndex(index);
                OfficialExtensionBrowserTest.find(dialog,JTextField.class,"nugetPackageVersion").setText("13.0.3");
                approve(dialog,"Add + restore",JOptionPane.CANCEL_OPTION);return null;
            });
            assertTrue(NugetPackages.inspect(root,project).references().isEmpty(),"Cancelled review must not modify the project");
            edt(()->{approve(dialog,"Add + restore");return null;});
            waitFor(()->edt(()->label(dialog).getText().startsWith("Restore succeeded")));
            assertTrue(NugetPackages.inspect(root,project).references().contains(new NugetPackages.Package("Newtonsoft.Json","13.0.3")));
            var fresh=edt(()->doc.server);assertNotNull(fresh);assertNotSame(old,fresh);assertEquals(dirty,edt(()->doc.area.getText()));assertTrue(doc.dirty);
            long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(65);boolean completion=false;
            Position pos=new Position(1,code.split("\n")[1].indexOf("SerializeObject"));
            do{
                var result=fresh.query(dirty,(service,document)->service.completion(new CompletionParams(document,pos))).get(20,TimeUnit.SECONDS);
                if(result!=null){var items=result.isLeft()?result.getLeft():result.getRight().getItems();completion=items!=null&&items.stream().anyMatch(item->item.getLabel().contains("SerializeObject"));}
                if(!completion)Thread.sleep(200);
            }while(!completion&&System.nanoTime()<deadline);
            assertTrue(completion,"Restored real Newtonsoft.Json namespace and method completion unavailable");
            waitFor(()->fresh.diagnosticsObserved(dirty));
            System.out.println("REAL FRAME CSHARP completion and current-version push diagnostics after NuGet restore");
            edt(()->{approve(dialog,"Remove + restore");return null;});waitFor(()->edt(()->label(dialog).getText().startsWith("Restore succeeded")));
            assertTrue(NugetPackages.inspect(root,project).references().isEmpty());assertNotSame(fresh,edt(()->doc.server));assertEquals(dirty,edt(()->doc.area.getText()));assertTrue(doc.dirty);
            var afterRemoval=edt(()->doc.server);afterRemoval.query(dirty,(service,document)->CompletableFuture.completedFuture(Boolean.TRUE)).get(60,TimeUnit.SECONDS);
            waitFor(()->afterRemoval.diagnosticsObserved(dirty));
            System.out.println("REAL FRAME CSHARP current-version diagnostic receipt after removal and reindex");
        }finally{var closing=manager;edt(()->{if(closing!=null)closing.dialog().dispose();editor.dispose();return null;});LanguageServers.awaitShutdowns();}
    }
    private static void approve(JDialog owner,String action){approve(owner,action,JOptionPane.OK_OPTION);}
    private static void approve(JDialog owner,String action,int decision){
        var timer=new javax.swing.Timer(150,null);
        timer.addActionListener(event->{for(Window window:owner.getOwnedWindows())if(window instanceof JDialog d&&d.isVisible()&&d.getTitle().equals("Review NuGet operation")){
            var pane=findOption(d);if(pane!=null)pane.setValue(decision);timer.stop();return;}});
        timer.start();button(owner,action).doClick(0);timer.stop();
    }
    private static JOptionPane findOption(Container root){for(Component c:root.getComponents()){if(c instanceof JOptionPane pane)return pane;if(c instanceof Container nested){var found=findOption(nested);if(found!=null)return found;}}return null;}
    @Test void stdoutJsonRemainsSeparateFromSdkWarning(@TempDir Path fixture)throws Exception{
        Path javaFile=Files.writeString(fixture.resolve("Streams.java"),"class Streams {public static void main(String[] x){System.err.println(\"SDK workload warning\");System.out.println(\"{\\\"version\\\":2,\\\"problems\\\":[],\\\"searchResult\\\":[]}\");}}");
        String stdout=NugetPackages.run(fixture,List.of(JdkHomes.javaExecutable(Path.of(System.getProperty("java.home"))).toString(),javaFile.toString()),Map.of(),NO_CANCEL);
        assertTrue(NugetPackages.parseSearch(stdout).isEmpty());assertFalse(stdout.contains("warning"));
    }
}