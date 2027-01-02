package ch.framedev.ui;

import ch.framedev.config.*;
import ch.framedev.editor.LanguageServers;
import ch.framedev.extensions.ProjectRunner;
import org.eclipse.lsp4j.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import static org.junit.jupiter.api.Assertions.*;

class CompiledProjectIntegrationTest {
    @TempDir static Path home;
    @BeforeAll static void setup()throws Exception{
        System.setProperty("user.home",home.toString());assertTrue(Yaml.HOME.startsWith(home));Yaml.install();
        Path settings=Yaml.HOME.resolve("settings.yml");var cfg=Yaml.read(settings);cfg.data().put("autoUpdateExtensions",false);cfg.data().put("autoUpdateLanguageServers",false);Files.writeString(settings,cfg.dump());
    }
    private static ProjectRunner.Tools tools(){return new ProjectRunner.Tools(){
        public Path executable(String name)throws java.io.IOException{return Runners.executable(name);}
        public Path pythonInterpreter(Path project,Path source)throws java.io.IOException{throw new java.io.IOException("Not Python");}
        public boolean cancelled(){return false;}
    };}
    private static ProjectRunner.Request request(Path workspace,Path source,String language){
        return new ProjectRunner.Request(ProjectRunner.Mode.RUN,workspace,source,language,"",List.of(),Map.of(),null);
    }
    private static Editor editor(Path fixture,String module)throws Exception{
        var compiler=new OfficialLanguageProvisioningTest();compiler.fixture=Files.createDirectory(fixture.resolve("extension-build"));
        Path stage=compiler.compileOfficial(module);
        Path directory=Files.createDirectories(Yaml.HOME.resolve("extensions"));
        Path jar=Files.copy(stage,directory.resolve(ExtensionMetadata.read(stage).id()+".jar"),StandardCopyOption.REPLACE_EXISTING);
        return OfficialLanguageProvisioningTest.edt(()->{var e=new Editor(new String[0]);var h=OfficialLanguageProvisioningTest.host(e);h.enableReviewedExtension(jar.getFileName().toString(),ExtensionHost.digest(jar),h.activeProfile());return e;});
    }
    @Test void officialProjectTestPlansAndNoTestProjectRejection(@TempDir Path fixture)throws Exception{
        Path cmake=Files.createDirectory(fixture.resolve("cmake"));Files.writeString(cmake.resolve("CMakeLists.txt"),"project(Demo)");
        Path source=Files.writeString(cmake.resolve("main.cpp"),"int main(){}");
        Editor cpp=editor(Files.createDirectory(fixture.resolve("cpp-extension")),"cpp");
        try{
            var runner=OfficialLanguageProvisioningTest.edt(()->cpp.extensionTestRunners("cpp").getFirst().runner());
            ProjectRunner.Tools pretend=new ProjectRunner.Tools(){
                public Path executable(String name){return fixture.resolve(name);}
                public Path pythonInterpreter(Path p,Path s){throw new AssertionError();}
                public boolean cancelled(){return false;}
            };
            var plan=runner.prepare(request(fixture,source,"cpp"),pretend);
            assertEquals(3,plan.commands().size());
            assertTrue(plan.commands().getFirst().arguments().contains("-DCMAKE_EXPORT_COMPILE_COMMANDS=ON"));
            assertTrue(plan.commands().getLast().arguments().contains("--no-tests=error"));
            assertEquals(cmake,plan.commands().getLast().directory());
            Path standalone=Files.writeString(fixture.resolve("standalone.cpp"),"int main(){}");
            assertThrows(java.io.IOException.class,()->runner.prepare(request(fixture,standalone,"cpp"),pretend));
        }finally{OfficialLanguageProvisioningTest.edt(()->{cpp.dispose();return null;});}
        Path cs=Files.createDirectory(fixture.resolve("dotnet"));Path project=Files.writeString(cs.resolve("Demo.csproj"),"<Project/>");Path csource=Files.writeString(cs.resolve("Demo.cs"),"class Demo {}");
        Editor csharp=editor(Files.createDirectory(fixture.resolve("cs-extension")),"csharp");
        try{
            var runner=OfficialLanguageProvisioningTest.edt(()->csharp.extensionTestRunners("csharp").getFirst().runner());
            assertThrows(java.io.IOException.class,()->runner.prepare(request(fixture,csource,"csharp"),tools()));
            Files.writeString(project,"<Project><PropertyGroup><IsTestProject>true</IsTestProject></PropertyGroup></Project>");
            ProjectRunner.Tools pretend=new ProjectRunner.Tools(){
                public Path executable(String name){return fixture.resolve(name);}
                public Path pythonInterpreter(Path p,Path s){throw new AssertionError();}
                public boolean cancelled(){return false;}
            };
            var plan=runner.prepare(request(fixture,csource,"csharp"),pretend);assertEquals(List.of(fixture.resolve("dotnet").toString(),"test",project.toString()),plan.commands().getFirst().arguments());
            assertEquals(cs,plan.commands().getFirst().directory());
        }finally{OfficialLanguageProvisioningTest.edt(()->{csharp.dispose();return null;});}
    }
    private static boolean sameFile(String uri,Path expected){try{return Files.isSameFile(Path.of(java.net.URI.create(uri)),expected);}catch(Exception ex){return false;}}
    @Test @EnabledIfEnvironmentVariable(named="FRAME_AUDIT_CLANGD",matches=".+")
    void realClangdUsesNestedCompilationDatabaseForNavigation(@TempDir Path fixture)throws Exception{
        Path root=Files.createDirectory(fixture.resolve("native project"));
        Path headers=Files.createDirectory(root.resolve("private includes"));
        Path header=Files.writeString(headers.resolve("fixture.hpp"),"struct Fixture { int actual_member; };\n");
        String text="#include <fixture.hpp>\nint main() { Fixture item; return item.actual_member; }\n";
        Path source=Files.writeString(Files.createDirectory(root.resolve("src")).resolve("main.cpp"),text);
        Path db=Files.createDirectories(root.resolve("build/frame-editor"));
        String executable=System.getenv("FRAME_AUDIT_CLANGD");
        if(executable.equals("managed")){
            try{executable=Runners.executable("clangd").toString();}
            catch(java.io.IOException missing){
                assertTrue(ManagedLanguageServers.update("cpp",List.of("clangd"),List.of(),List.of()));
                executable=ManagedLanguageServers.command("cpp",List.of("clangd")).getFirst();
                assertTrue(Path.of(executable).toRealPath().startsWith(ManagedToolDownloads.toolsRoot().toRealPath()));
            }
        }
        var args=List.of("clang++","-I",headers.toString(),"-std=c++17","-c",source.toString());
        Files.writeString(db.resolve("compile_commands.json"),new com.google.gson.Gson().toJson(List.of(Map.of("directory",root.toString(),"file",source.toString(),"arguments",args))));
        try(var host=new LanguageServers();var document=host.connect(source,fixture,"cpp",Map.of("cpp",List.of(executable)))){
            assertEquals(root,document.workspaceRoot());
            long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(40);
            boolean found=false;
            do{
                var response=document.query(text,(service,id)->service.definition(new DefinitionParams(id,new Position(1,text.split("\n")[1].indexOf("actual_member")+2)))).get(20,TimeUnit.SECONDS);
                if(response!=null){
                    if(response.isLeft())found=response.getLeft().stream().anyMatch(location->sameFile(location.getUri(),header));
                    else found=response.getRight().stream().anyMatch(location->sameFile(location.getTargetUri(),header));
                }
                if(!found)Thread.sleep(150);
            }while(!found&&System.nanoTime()<deadline);
            assertTrue(found,"Real clangd failed to resolve header-defined member through nested compilation database");
            System.out.println("REAL CLANGD PROJECT NAVIGATION verified");
        }finally{LanguageServers.awaitShutdowns();}
    }
    @Test @EnabledIfEnvironmentVariable(named="FRAME_AUDIT_CMAKE",matches="true")
    void realCMakeBuildAndCTestRunFromOfficialExtension(@TempDir Path fixture)throws Exception{
        Path root=Files.createDirectory(fixture.resolve("native"));
        Files.writeString(root.resolve("CMakeLists.txt"),"cmake_minimum_required(VERSION 3.15)\nproject(Fixture LANGUAGES CXX)\nenable_testing()\nadd_executable(probe main.cpp)\nadd_test(NAME probe COMMAND probe)\n");
        Path source=Files.writeString(root.resolve("main.cpp"),"int main() { return 0; }\n");
        Editor editor=editor(fixture,"cpp");
        try{
            var runner=OfficialLanguageProvisioningTest.edt(()->editor.extensionTestRunners("cpp").getFirst().runner());
            var plan=runner.prepare(request(fixture,source,"cpp"),tools());
            assertEquals(0,RunnerProcess.execute(plan));
            assertTrue(Files.isRegularFile(root.resolve("build/frame-editor/compile_commands.json")));
            // Make generators using integer-second mtimes observe an unambiguous subsequent edit.
            Thread.sleep(1200);
            Files.writeString(source,"int main() { return 7; }\n");
            assertNotEquals(0,RunnerProcess.execute(plan),"CTest must propagate failure");
            System.out.println("REAL CMAKE CTEST pass and failure verified");
        }finally{OfficialLanguageProvisioningTest.edt(()->{editor.dispose();return null;});}
    }
    @Test @EnabledIfEnvironmentVariable(named="FRAME_AUDIT_DOTNET",matches="true")
    void realDotnetTestRunnerProducesActualPassAndFailure(@TempDir Path fixture)throws Exception{
        // SDK's own template supplies matching test framework dependencies; no normal package cache/profile.
        Path root=Files.createDirectory(fixture.resolve("dotnet-test"));
        Path exe=tools().executable("dotnet");
        Map<String,String> environment=Map.of("DOTNET_CLI_HOME",fixture.resolve("dotnet-home").toString(),"NUGET_PACKAGES",fixture.resolve("nuget").toString(),"DOTNET_CLI_TELEMETRY_OPTOUT","1","DOTNET_SKIP_FIRST_TIME_EXPERIENCE","1","DOTNET_NOLOGO","1");
        var template=new ProjectRunner.Plan(List.of(new ProjectRunner.Command(root,List.of(exe.toString(),"new","xunit","--no-restore","--name","Probe","--output",root.toString()),environment)));
        assertEquals(0,RunnerProcess.execute(template));
        Path source;try(var files=Files.list(root)){source=files.filter(p->p.getFileName().toString().endsWith(".cs")).findFirst().orElseThrow(()->new java.io.IOException("SDK template has no C# source"));}
        assertTrue(Files.isRegularFile(source),"SDK template changed; inspect actual fixture");
        Files.writeString(source,"using Xunit; public class UnitTest1 { [Fact] public void Pass() { Assert.Equal(2, 1+1); } }");
        Editor editor=editor(fixture,"csharp");
        try{
            var runner=OfficialLanguageProvisioningTest.edt(()->editor.extensionTestRunners("csharp").getFirst().runner());
            var req=new ProjectRunner.Request(ProjectRunner.Mode.RUN,fixture,source,"csharp","",List.of(),environment,null);
            var plan=runner.prepare(req,tools());
            assertEquals(0,RunnerProcess.execute(plan));
            Files.writeString(source,"using Xunit; public class UnitTest1 { [Fact] public void Fail() { Assert.Equal(3, 1+1); } }");
            assertNotEquals(0,RunnerProcess.execute(plan),"Real failing .NET test must propagate failure");
            System.out.println("REAL DOTNET TEST pass and failure verified");
        }finally{OfficialLanguageProvisioningTest.edt(()->{editor.dispose();return null;});}
    }
}