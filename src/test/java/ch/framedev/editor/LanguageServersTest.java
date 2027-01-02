package ch.framedev.editor;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import org.eclipse.lsp4j.Position;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;

import javax.swing.SwingUtilities;

class LanguageServersTest {
    private static void requireServer(boolean available, String message) {
        if ("true".equalsIgnoreCase(System.getenv("FRAME_REQUIRE_LSP_TESTS")))
            assertTrue(available, message);
        else assumeTrue(available, message);
    }

    private static void requireExecutable(String name) {
        try {
            ch.framedev.config.Runners.executable(name);
        } catch (java.io.IOException missing) {
            requireServer(false, "Install " + name + ": " + missing.getMessage());
        }
    }

    @Test
    void jdtOpensLibraryMethodSource(@TempDir Path root) throws Exception {
        requireServer(BundledJdt.available() || LanguageServers.findJdtHome().isPresent(), "JDT LS required");
        String source = "class Main { void run() { javax.swing.JOptionPane.showMessageDialog(null, \"hello\"); } }";
        Path file = Files.writeString(root.resolve("Main.java"), source);
        try (var servers = new LanguageServers(); var doc = servers.connect(file,root,"java",Map.of("java",List.of("jdtls")))) {
            org.eclipse.lsp4j.Location target = null;
            for (int i=0; i<8 && target==null; i++) {
                var result=doc.query(source,(service,id)->service.definition(new org.eclipse.lsp4j.DefinitionParams(id,
                        new Position(0,source.indexOf("showMessageDialog")+3)))).get(48,TimeUnit.SECONDS);
                if(result!=null && result.isLeft())
                    target=result.getLeft().stream().filter(l->l.getUri().startsWith("jdt:")).findFirst().orElse(null);
                else if(result!=null && result.isRight())
                    target=result.getRight().stream().filter(l->l.getTargetUri().startsWith("jdt:"))
                            .map(l->new org.eclipse.lsp4j.Location(l.getTargetUri(),l.getTargetSelectionRange())).findFirst().orElse(null);
                if(target==null) Thread.sleep(700);
            }
            assertNotNull(target,"JDT definition must point to the library class");
            String contents = doc.classFileContents(target.getUri()).get(40,TimeUnit.SECONDS);
            assertTrue(contents.contains("showMessageDialog"),"Actual class contents should expose the requested method: " + target.getUri() + " / " + contents.substring(0,Math.min(contents.length(),300)));
            System.out.println("JDT LIBRARY METHOD SOURCE VERIFIED");
        }
    }
    private static Path localAnnotationProcessor(Path root)throws Exception{
        // Compile a tiny local, trusted, deterministic processor; never download an executable processor for this test.
        Path processorSrc=Files.createDirectories(root.resolve("processor-src/fixture")),classes=Files.createDirectory(root.resolve("classes"));
        Path processor=Files.writeString(processorSrc.resolve("Generate.java"),"""
                package fixture;
                import java.util.Set;
                import javax.annotation.processing.*;
                import javax.lang.model.*;
                import javax.lang.model.element.*;
                @SupportedAnnotationTypes("*")
                @SupportedSourceVersion(SourceVersion.RELEASE_8)
                public class Generate extends AbstractProcessor {
                    private boolean done;
                    public boolean process(Set<? extends TypeElement> annotations, RoundEnvironment round) {
                        if (!done && !round.processingOver()) {
                            done=true;
                            try (java.io.Writer w=processingEnv.getFiler().createSourceFile("demo.Generated").openWriter()) {
                                w.write("package demo; public class Generated { public static String value() { return \\\"ok\\\"; } }");
                            } catch(java.io.IOException err){throw new RuntimeException(err);}
                        }
                        return false;
                    }
                }
                """);
        assertEquals(0,javax.tools.ToolProvider.getSystemJavaCompiler().run(null,null,null,"--release","8","-d",classes.toString(),processor.toString()));
        Path repo=Files.createDirectories(root.resolve("repo/fixture/apt-demo/1.0"));
        Path jar=repo.resolve("apt-demo-1.0.jar");
        try(var out=new java.util.jar.JarOutputStream(Files.newOutputStream(jar))){
            out.putNextEntry(new java.util.jar.JarEntry("fixture/Generate.class"));Files.copy(classes.resolve("fixture/Generate.class"),out);out.closeEntry();
            out.putNextEntry(new java.util.jar.JarEntry("META-INF/services/javax.annotation.processing.Processor"));out.write("fixture.Generate".getBytes(java.nio.charset.StandardCharsets.UTF_8));out.closeEntry();
        }
        Files.writeString(repo.resolve("apt-demo-1.0.pom"),"<project><modelVersion>4.0.0</modelVersion><groupId>fixture</groupId><artifactId>apt-demo</artifactId><version>1.0</version></project>");
        return jar;
    }
    @Test
    void realJdtMavenAnnotationProcessing(@TempDir Path root)throws Exception{
        requireServer(BundledJdt.available()||LanguageServers.findJdtHome().isPresent(),"JDT LS required");
        localAnnotationProcessor(root);
        Path project=Files.createDirectory(root.resolve("project")),src=Files.createDirectories(project.resolve("src/main/java/demo"));
        String pom="""
            <project xmlns="http://maven.apache.org/POM/4.0.0"><modelVersion>4.0.0</modelVersion>
            <groupId>fixture</groupId><artifactId>consumer</artifactId><version>1.0</version>
            <properties><maven.compiler.source>17</maven.compiler.source><maven.compiler.target>17</maven.compiler.target></properties>
            <repositories><repository><id>frame-local-test</id><url>%s</url></repository></repositories>
            <build><plugins><plugin><groupId>org.apache.maven.plugins</groupId><artifactId>maven-compiler-plugin</artifactId><version>3.14.1</version>
            <configuration><annotationProcessorPaths><path><groupId>fixture</groupId><artifactId>apt-demo</artifactId><version>1.0</version></path></annotationProcessorPaths>
            <annotationProcessors><annotationProcessor>fixture.Generate</annotationProcessor></annotationProcessors></configuration>
            </plugin></plugins></build></project>
            """.formatted(root.resolve("repo").toUri());
        Files.writeString(project.resolve("pom.xml"),pom);
        String source="package demo; class Main { String text=Generated.value(); }";
        Path file=Files.writeString(src.resolve("Main.java"),source);
        verifyAutomaticAnnotationProcessing(file,project,source);
    }

    @Test
    void realJdtGradleAnnotationProcessing(@TempDir Path root)throws Exception{
        requireServer(BundledJdt.available()||LanguageServers.findJdtHome().isPresent(),"JDT LS required");
        requireExecutable("gradle");
        localAnnotationProcessor(root);
        Path project=Files.createDirectory(root.resolve("project")),src=Files.createDirectories(project.resolve("src/main/java/demo"));
        Files.writeString(project.resolve("settings.gradle"),"rootProject.name = 'frame-apt-fixture'\n");
        Files.writeString(project.resolve("build.gradle"),"plugins { id 'java' }\ndependencies { annotationProcessor files('../repo/fixture/apt-demo/1.0/apt-demo-1.0.jar') }\njava { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }");
        String source="package demo; class Main { String text=Generated.value(); }";
        Path file=Files.writeString(src.resolve("Main.java"),source);
        assertTrue(GradleAnnotationPolicy.enabled(project.toUri().toString()));
        verifyAutomaticAnnotationProcessing(file,project,source);
    }
    private static void verifyAutomaticAnnotationProcessing(Path file,Path project,String source)throws Exception{
        try(var servers=new LanguageServers();var doc=servers.connect(file,project,"java",Map.of("java",List.of("jdtls")))){
            // This first request waits for a cold Maven/Gradle project import and automatic
            // annotation processing, not an interactive hover on an already indexed project.
            // Keep the normal editor timeout intact; use the explicit bounded import budget.
            long started=System.nanoTime();
            doc.query(source,(svc,id)->svc.hover(new org.eclipse.lsp4j.HoverParams(id,new Position(0,source.indexOf("Generated")))),60).get(100,TimeUnit.SECONDS);
            System.out.println("JDT cold annotation-import hover completed in "+TimeUnit.NANOSECONDS.toMillis(System.nanoTime()-started)+" ms");
            long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(20);
            boolean generated=false;
            while(!generated&&System.nanoTime()<deadline){
                try(var paths=Files.walk(project)){generated=paths.anyMatch(path->path.getFileName().toString().equals("Generated.java"));}
                if(!generated)Thread.sleep(200);
            }
            assertTrue(generated,"JDT annotation processing must generate code without explicit build");
            assertEquals(LanguageServers.JavaInspection.SUCCEED,doc.inspectJavaWorkspace(source).get(100,TimeUnit.SECONDS),"Actual generated class must compile");
        }
        LanguageServers.awaitShutdowns();
    }

    @Test
    void realJdtHonorsJava8And27ProjectTargets(@TempDir Path root)throws Exception{
        var runtimes=ch.framedev.config.JdkHomes.projectRuntimes();
        assumeTrue(runtimes.stream().anyMatch(m->"JavaSE-1.8".equals(m.get("name")))&&runtimes.stream().anyMatch(m->"JavaSE-27".equals(m.get("name"))),
                "Real JDK 8 and 27 are needed for this optional cross-version fixture");
        requireServer(BundledJdt.available()||LanguageServers.findJdtHome().isPresent(),"JDT LS required");
        for(int version:new int[]{8,27}){
            Path project=Files.createDirectory(root.resolve("java"+version)), src=Files.createDirectories(project.resolve("src/main/java/demo"));
            Files.writeString(project.resolve("pom.xml"),"<project xmlns=\"http://maven.apache.org/POM/4.0.0\"><modelVersion>4.0.0</modelVersion><groupId>fixture</groupId><artifactId>java"+version+"</artifactId><version>1</version><properties><maven.compiler.release>"+version+"</maven.compiler.release><maven.compiler.source>"+version+"</maven.compiler.source><maven.compiler.target>"+version+"</maven.compiler.target></properties></project>");
            String source="package demo; record Main(java.util.List<String> names) { static Main sample(){ return new Main(java.util.List.of(\"hello\")); } }";
            Path file=Files.writeString(src.resolve("Main.java"),source);
            try(var servers=new LanguageServers();var doc=servers.connect(file,project,"java",Map.of("java",List.of("jdtls")))){
                String expected=version==8?"1.8":"27";String actual="";
                for(int attempt=0;attempt<10&&!expected.equals(actual);attempt++){
                    actual=doc.javaProjectLevel(source).get(30,TimeUnit.SECONDS);
                    if(!expected.equals(actual))Thread.sleep(600);
                }
                assertEquals(expected,actual,"Actual JDT project compiler compliance");
                var state=doc.inspectJavaWorkspace(source).get(100,TimeUnit.SECONDS);
                assertEquals(version==8?LanguageServers.JavaInspection.WITH_ERROR:LanguageServers.JavaInspection.SUCCEED,state,"Actual Java target "+version);
            }
            LanguageServers.awaitShutdowns();
        }
    }

    @Test
    void realJdtRefreshesMavenDependency(@TempDir Path root) throws Exception { refreshDependency(root, false); }

    @Test
    void realJdtRefreshesGradleDependency(@TempDir Path root) throws Exception {
        requireExecutable("gradle");
        refreshDependency(root, true);
    }

    private static void refreshDependency(Path root, boolean gradle) throws Exception {
        requireServer(BundledJdt.available() || LanguageServers.findJdtHome().isPresent(), "No JDT LS");
        var src = Files.createDirectories(root.resolve("src/main/java/demo"));
        String pom = "<project xmlns=\"http://maven.apache.org/POM/4.0.0\"><modelVersion>4.0.0</modelVersion>"
                + "<groupId>demo</groupId><artifactId>indexing</artifactId><version>1.0</version>"
                + "<properties><maven.compiler.source>17</maven.compiler.source><maven.compiler.target>17</maven.compiler.target></properties>%s</project>";
        Path config = gradle ? Files.writeString(root.resolve("build.gradle"), "plugins { id 'java' }\n")
                : Files.writeString(root.resolve("pom.xml"), pom.formatted(""));
        if (gradle) Files.writeString(root.resolve("settings.gradle"), "rootProject.name = 'indexing'\n");
        String text = "package demo; class Main { void run() { new lib.Indexed().refreshedM; } }";
        Path source = Files.writeString(src.resolve("Main.java"), text);
        Path compiled = Files.createDirectory(root.resolve("target"));
        Path lib = Files.writeString(compiled.resolve("Indexed.java"),
                "package lib; public class Indexed { public String refreshedMethod(){return \"ok\";} }");
        assertEquals(0, javax.tools.ToolProvider.getSystemJavaCompiler().run(null, null, null,
                "--release", "17", "-d", compiled.toString(), lib.toString()));
        Path jar = root.resolve("test-dependency.jar");
        try (var out = new java.util.jar.JarOutputStream(Files.newOutputStream(jar))) {
            out.putNextEntry(new java.util.jar.JarEntry("lib/Indexed.class"));
            Files.copy(compiled.resolve("lib/Indexed.class"), out);
            out.closeEntry();
        }
        try (var servers = new LanguageServers();
                var doc = servers.connect(source, root, "java", Map.of("java", List.of("jdtls")))) {
            assertNotNull(doc);
            long beforeDeadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(120);
            Boolean before = null;
            while (before == null && System.nanoTime() < beforeDeadline) {
                before = refreshedMethod(doc,text);
                if (before == null) Thread.sleep(500);
            }
            assertNotNull(before, "JDT did not finish initial Gradle/Maven workspace import");
            assertFalse(before, "Unexpected dependency before refresh");
            String path = jar.toString().replace(java.io.File.separatorChar, '/').replace("&", "&amp;").replace("<", "&lt;");
            String dep = "<dependencies><dependency><groupId>demo</groupId><artifactId>test-dependency</artifactId>"
                    + "<version>1.0</version><scope>system</scope><systemPath>" + path + "</systemPath></dependency></dependencies>";
            Files.writeString(config, gradle ? "plugins { id 'java' }\ndependencies { implementation files('test-dependency.jar') }\n" : pom.formatted(dep));
            servers.fileSaved(config);
            boolean found = false;
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(180);
            while (!found && System.nanoTime() < deadline) {
                found = Boolean.TRUE.equals(refreshedMethod(doc,text));
                if (!found) Thread.sleep(1000);
            }
            assertTrue(found, "JDT must discover the dependency without restarting the workspace");
            String chained=text.replace("refreshedM","refreshedMethod().subs");
            int chainedCaret=chained.indexOf("subs")+4;
            boolean chainFound=false;
            for(int attempt=0;attempt<6&&!chainFound;attempt++){
                var result=doc.query(chained,(svc,id)->svc.completion(new org.eclipse.lsp4j.CompletionParams(id,new Position(0,chainedCaret)))).get(48,TimeUnit.SECONDS);
                var choices=result==null?List.<org.eclipse.lsp4j.CompletionItem>of():result.isLeft()?result.getLeft():result.getRight().getItems();
                chainFound=choices!=null && choices.stream().anyMatch(item->item.getLabel().contains("substring"));
                if(!chainFound)Thread.sleep(500);
            }
            assertTrue(chainFound,"Reloaded dependency method must preserve its return type for chained completion");
            System.out.println((gradle ? "GRADLE" : "MAVEN") + " DEPENDENCY LIVE REINDEX VERIFIED");
        }
    }

    private static Boolean refreshedMethod(LanguageServers.Document doc, String text) throws Exception {
        int caret = text.indexOf("refreshedM") + "refreshedM".length();
        org.eclipse.lsp4j.jsonrpc.messages.Either<List<org.eclipse.lsp4j.CompletionItem>, org.eclipse.lsp4j.CompletionList> reply;
        try {
            reply = doc.query(text, (svc,id)->svc.completion(
                    new org.eclipse.lsp4j.CompletionParams(id,new Position(0,caret)))).get(48,TimeUnit.SECONDS);
        } catch (ExecutionException ex) {
            if (ex.getCause() instanceof TimeoutException) return null; // Buildship may still be importing.
            throw ex;
        } catch (TimeoutException ex) { return null; }
        if (reply == null) return false;
        var choices = reply.isLeft() ? reply.getLeft() : reply.getRight().getItems();
        return choices != null && choices.stream().anyMatch(item -> item.getLabel().contains("refreshedMethod"));
    }
    @Test
    void javaPackageInitialization(@TempDir Path project) throws Exception {
        Path folder = Files.createDirectories(project.resolve("src/main/java/ch/framedev"));
        Path file =
                Files.writeString(
                        folder.resolve("Main.java"), "package ch.framedev; public class Main {}");
        assertEquals(project, LanguageServers.javaWorkspace(file, folder));
        assertEquals(project, LanguageServers.javaWorkspace(file, project));
        String root = project.toUri().toString();
        String uri = file.toUri().toString();
        var options = LanguageServers.javaOptions(root, uri);
        assertEquals(List.of(root), options.get("workspaceFolders"));
        assertEquals(List.of(uri), options.get("triggerFiles"));
    }

    @Test
    void bundledJdtUsesNativePlatformConfig(@TempDir Path home) throws Exception {
        Path plugins = Files.createDirectory(home.resolve("plugins"));
        Path launcher = Files.writeString(plugins.resolve("org.eclipse.equinox.launcher_1.8.jar"), "");
        for (String os : List.of("Windows 11", "Mac OS X", "Linux")) {
            String name = os.startsWith("Windows") ? "config_win" : os.startsWith("Mac") ? "config_mac" : "config_linux";
            Path configuration = Files.createDirectory(home.resolve(name));
            Path cache = home.resolve("workspace");
            var cmd = LanguageServers.bundledJdtCommand(home, cache, os);
            assertEquals("java", cmd.getFirst());
            assertEquals(launcher.toString(), cmd.get(cmd.indexOf("-jar") + 1));
            assertTrue(cmd.contains("-Dosgi.sharedConfiguration.area=" + configuration));
            assertEquals(cache.resolve("configuration").toString(), cmd.get(cmd.indexOf("-configuration") + 1));
            assertEquals(cache.resolve("workspace").toString(), cmd.getLast());
        }
    }

    @Test
    void realJdtSuggestsProjectAndLibraryMethods(@TempDir Path root) throws Exception {
        requireServer(BundledJdt.available() || LanguageServers.findJdtHome().isPresent(), "No installed JDT LS");
        var src = Files.createDirectories(root.resolve("src/demo"));
        Files.writeString(src.resolve("Helper.java"),
                "package demo; public class Helper { public String customProjectMethod() { return \"ok\"; } }");
        String text = "package demo; class Main { void ownMethod() {} void run() { new Helper().customPro } }";
        Path file = Files.writeString(src.resolve("Main.java"), text);
        try (var servers = new LanguageServers(); var doc = servers.connect(file, root, "Java", Map.of("java", List.of("jdtls")))) {
            assertNotNull(doc);
            for (String[] scenario : new String[][] {
                    {text, "customPro", "customProjectMethod"},
                    {"package demo; class Main { void ownMethod() {} void run() { this.ownM } }", "ownM", "ownMethod"},
                    {"package demo; class Main { void run() { String value = \"abc\"; value.subs } }", "subs", "substring"}}) {
                int caret = scenario[0].lastIndexOf(scenario[1]) + scenario[1].length();
                boolean found = false;
                for (int attempt = 0; attempt < 8 && !found; attempt++) {
                    var response = doc.query(scenario[0], (service, id) -> service.completion(
                            new org.eclipse.lsp4j.CompletionParams(id, new Position(0, caret))))
                            .get(55, TimeUnit.SECONDS);
                    var items = response == null ? List.<org.eclipse.lsp4j.CompletionItem>of()
                            : response.isLeft() ? response.getLeft() : response.getRight().getItems();
                    found = items.stream().anyMatch(item -> item.getLabel().contains(scenario[2]));
                    if (!found) Thread.sleep(1000);
                }
                assertTrue(found, "Real JDT LS did not suggest " + scenario[2]);
                assertTrue(doc.supports(LanguageServers.SemanticOperation.COMPLETION),"Real JDT LS must advertise completion");
                var guarded=new LinkedBlockingQueue<List<org.eclipse.lsp4j.CompletionItem>>();
                doc.request(scenario[0],new Position(0,caret),guarded::add);
                var guardedItems=guarded.poll(20,TimeUnit.SECONDS);
                assertNotNull(guardedItems,"The real capability-guarded completion request must return");
                assertTrue(guardedItems.stream().anyMatch(item->item.getLabel().contains(scenario[2])),
                        "Capability guard must retain real JDT suggestion "+scenario[2]);
            }
        }
    }

    @Test
    void realJdtPublishesCheckedExceptionsThroughFileAliases(@TempDir Path root) throws Exception {
        requireServer(BundledJdt.available() || LanguageServers.findJdtHome().isPresent(), "JDT LS required");
        Path src = Files.createDirectories(root.resolve("src/main/java/demo"));
        Files.createDirectory(src.resolve("alias"));
        Files.writeString(root.resolve("pom.xml"), """
                <project xmlns="http://maven.apache.org/POM/4.0.0">
                  <modelVersion>4.0.0</modelVersion><groupId>demo</groupId>
                  <artifactId>checked-test</artifactId><version>1.0</version>
                  <properties><maven.compiler.release>17</maven.compiler.release></properties>
                </project>
                """);
        String valid = "package demo; import java.nio.file.*; class Main { void read() throws java.io.IOException { Files.readString(Path.of(\"x\")); } }";
        String invalid = valid.replace(" throws java.io.IOException", "");
        Path file = Files.writeString(src.resolve("Main.java"), valid);
        Path alias = src.resolve("alias/../Main.java");
        assertNotEquals(alias.toUri(), file.toUri(), "Fixture must send a distinct spelling of the same URI");
        assertEquals(file.toRealPath(), alias.toRealPath());
        var checked = new CountDownLatch(1);
        var cleared = new CountDownLatch(1);
        var repair = new java.util.concurrent.atomic.AtomicBoolean();
        try (var servers = new LanguageServers(); var doc = servers.connect(alias, root, "java", Map.of("java", List.of("jdtls")))) {
            assertNotNull(doc);
            doc.listen(issues -> {
                boolean exception = issues.stream().anyMatch(issue ->
                        issue.getSeverity() == org.eclipse.lsp4j.DiagnosticSeverity.Error &&
                        issue.getMessage().contains("IOException"));
                if (exception) checked.countDown();
                if (repair.get() && checked.getCount() == 0 && issues.stream().noneMatch(issue ->
                        issue.getSeverity() == org.eclipse.lsp4j.DiagnosticSeverity.Error)) cleared.countDown();
            });
            doc.query(valid, (service,id) -> service.hover(new org.eclipse.lsp4j.HoverParams(id,
                    new Position(0,valid.indexOf("readString")+3)))).get(55,TimeUnit.SECONDS);
            doc.sync(invalid);
            doc.query(invalid, (service,id) -> service.hover(new org.eclipse.lsp4j.HoverParams(id,
                    new Position(0,invalid.indexOf("readString")+3)))).get(55,TimeUnit.SECONDS);
            assertTrue(checked.await(35,TimeUnit.SECONDS), "Real checked-exception diagnostic must reach the edited alias buffer");
            repair.set(true);
            doc.sync(valid);
            doc.query(valid, (service,id) -> service.hover(new org.eclipse.lsp4j.HoverParams(id,
                    new Position(0,valid.indexOf("readString")+3)))).get(55,TimeUnit.SECONDS);
            assertTrue(cleared.await(35,TimeUnit.SECONDS), "Adding throws must clear the actual diagnostic");
            String partial = "package demo; class Main { void run() { String value = \"abc\"; value.subs } }";
            boolean found = false;
            for (int attempt=0;attempt<6 && !found;attempt++) {
                var reply = doc.query(partial, (service,id) -> service.completion(new org.eclipse.lsp4j.CompletionParams(id,
                        new Position(0,partial.indexOf("subs")+4)))).get(30,TimeUnit.SECONDS);
                var items = reply == null ? List.<org.eclipse.lsp4j.CompletionItem>of() :
                        reply.isLeft() ? reply.getLeft() : reply.getRight().getItems();
                found = items != null && items.stream().anyMatch(item -> item.getLabel().contains("substring"));
                if (!found) Thread.sleep(500);
            }
            assertTrue(found, "JDT completion still works through the alias after repairing the checked exception");
            // Explicit completion at an empty member prefix must return the real
            // field and method, even without any identifier typed after the dot.
            String member = "package demo; class Main { int frameField; void frameMethod() {} void run() { this. } }";
            boolean membersFound = false;
            for (int attempt=0; attempt<6 && !membersFound; attempt++) {
                var reply = new CompletableFuture<List<org.eclipse.lsp4j.CompletionItem>>();
                doc.request(member,new Position(0,member.indexOf("this.")+5),true,reply::complete,reply::completeExceptionally);
                var items = reply.get(30,TimeUnit.SECONDS);
                membersFound = items.stream().anyMatch(item -> item.getLabel().contains("frameField") &&
                        item.getKind() == org.eclipse.lsp4j.CompletionItemKind.Field) &&
                    items.stream().anyMatch(item -> item.getLabel().contains("frameMethod") &&
                        item.getKind() == org.eclipse.lsp4j.CompletionItemKind.Method);
                if (!membersFound) Thread.sleep(500);
            }
            assertTrue(membersFound,"Explicit empty-prefix member completion must expose genuine field and method kinds");
            String local = "package demo; class Main { void run() { int frameLocal=1; frameL } }";
            boolean localFound = false;
            for (int attempt=0; attempt<6 && !localFound; attempt++) {
                var reply = new CompletableFuture<List<org.eclipse.lsp4j.CompletionItem>>();
                doc.request(local,new Position(0,local.lastIndexOf("frameL")+6),true,reply::complete,reply::completeExceptionally);
                localFound = reply.get(30,TimeUnit.SECONDS).stream().anyMatch(item -> item.getLabel().contains("frameLocal") &&
                        item.getKind() == org.eclipse.lsp4j.CompletionItemKind.Variable);
                if (!localFound) Thread.sleep(500);
            }
            assertTrue(localFound,"Explicit local-variable completion must expose the actual variable");
            String chain = "package demo; import java.util.*; class Main { static class Test { List<String> strings = new ArrayList<>(); } void run() { var test = new Test(); test.strings. } }";
            int chainCaret=chain.indexOf("test.strings.")+"test.strings.".length();
            for (boolean explicit : List.of(false,true)) {
                boolean methods=false;
                for (int attempt=0;attempt<6 && !methods;attempt++) {
                    var reply=new CompletableFuture<List<org.eclipse.lsp4j.CompletionItem>>();
                    doc.request(chain,new Position(0,chainCaret),explicit,reply::complete,reply::completeExceptionally);
                    var items=reply.get(30,TimeUnit.SECONDS);
                    methods=List.of("add","get","size").stream().allMatch(name->items.stream().anyMatch(item->
                            item.getLabel().startsWith(name) && item.getKind()==org.eclipse.lsp4j.CompletionItemKind.Method));
                    if(!methods)Thread.sleep(500);
                }
                assertTrue(methods,"Nested List<String> field must offer add/get/size after dot, explicit="+explicit);
            }
            String deep="package demo; import java.util.*; class Main { void run() { Map<String,List<String>> data = new HashMap<>(); data.get(\"x\").get(0).subs } }";
            var deepReply=new CompletableFuture<List<org.eclipse.lsp4j.CompletionItem>>();
            doc.request(deep,new Position(0,deep.indexOf("subs")+4),true,deepReply::complete,deepReply::completeExceptionally);
            assertTrue(deepReply.get(30,TimeUnit.SECONDS).stream().anyMatch(item->item.getLabel().contains("substring")),
                    "Generic Map<String,List<String>> -> List<String> -> String member must retain its concrete type");
            assertEquals(valid,Files.readString(file),"Unsaved changes must not modify the real file");
        }
        LanguageServers.awaitShutdowns();
    }

    @Test
    void realJdtReportsSemanticErrorsAndOffersImportFixes(@TempDir Path root) throws Exception {
        requireServer(BundledJdt.available() || LanguageServers.findJdtHome().isPresent(), "JDT LS required");
        Path src=Files.createDirectories(root.resolve("src/demo"));
        String good="package demo; class Main { void run() {} }";
        String invalid="package demo; class Main { void run() { ArrayList<String> values; int count = \"text\"; int copy = missingName; } }";
        Path file=Files.writeString(src.resolve("Main.java"),good);
        var diagnostics=new java.util.concurrent.atomic.AtomicReference<List<org.eclipse.lsp4j.Diagnostic>>(List.of());
        var received=new CountDownLatch(1);
        try(var servers=new LanguageServers();var doc=servers.connect(file,root,"java",Map.of("java",List.of("jdtls")))){
            doc.listen(items->{
                var errors=items.stream().filter(item->item.getSeverity()==org.eclipse.lsp4j.DiagnosticSeverity.Error).toList();
                if(errors.stream().anyMatch(item->item.getMessage().contains("ArrayList")) &&
                        errors.stream().anyMatch(item->item.getMessage().contains("missingName")) &&
                        errors.stream().anyMatch(item->item.getMessage().toLowerCase(Locale.ROOT).contains("type mismatch"))){
                    diagnostics.set(errors);received.countDown();
                }
            });
            doc.query(good,(svc,id)->svc.hover(new org.eclipse.lsp4j.HoverParams(id,new Position(0,good.indexOf("run"))))).get(55,TimeUnit.SECONDS);
            doc.sync(invalid);
            doc.query(invalid,(svc,id)->svc.hover(new org.eclipse.lsp4j.HoverParams(id,new Position(0,invalid.indexOf("ArrayList"))))).get(55,TimeUnit.SECONDS);
            assertTrue(received.await(35,TimeUnit.SECONDS),"Missing import, incompatible type and undefined name must all appear as real errors");
            var missing=diagnostics.get().stream().filter(item->item.getMessage().contains("ArrayList")).findFirst().orElseThrow();
            var fixes=doc.query(invalid,(svc,id)->svc.codeAction(new org.eclipse.lsp4j.CodeActionParams(id,missing.getRange(),
                    new org.eclipse.lsp4j.CodeActionContext(List.of(missing))))).get(30,TimeUnit.SECONDS);
            assertNotNull(fixes);
            var selected=fixes.stream().filter(item->item.isRight() && item.getRight().getTitle().contains("ArrayList")
                    && item.getRight().getTitle().contains("java.util")).findFirst().orElseThrow();
            var importAction=selected.getRight();
            if(importAction.getEdit()==null && importAction.getData()!=null){
                assertTrue(doc.supportsCodeActionResolve(),"JDT advertises lazy edit resolution");
                var unresolved=importAction;
                importAction=doc.query(invalid,(svc,id)->svc.resolveCodeAction(unresolved)).get(30,TimeUnit.SECONDS);
            }
            assertNotNull(importAction);
            assertTrue(new com.google.gson.Gson().toJson(importAction).contains("import java.util.ArrayList;"),
                    "JDT must resolve the selected actual import edit");
            String partial="package demo; class Main { void run() { var list = new ArrayLis; } }";
            var reply=new CompletableFuture<List<org.eclipse.lsp4j.CompletionItem>>();
            doc.request(partial,new Position(0,partial.indexOf("ArrayLis")+"ArrayLis".length()),true,reply::complete,reply::completeExceptionally);
            var candidate=reply.get(30,TimeUnit.SECONDS).stream().filter(item->item.getLabel().contains("ArrayList")).findFirst().orElseThrow();
            var resolved=doc.query(partial,(svc,id)->svc.resolveCompletionItem(candidate)).get(30,TimeUnit.SECONDS);
            var json=new com.google.gson.Gson();
            assertTrue((json.toJson(candidate)+json.toJson(resolved)).contains("import java.util.ArrayList;"),
                    "Java type completion must supply or resolve its actual import edit");
        }
        LanguageServers.awaitShutdowns();
    }

    @Test
    void realJdtInspectsUnopenedProjectFiles(@TempDir Path root) throws Exception {
        requireServer(BundledJdt.available() || LanguageServers.findJdtHome().isPresent(), "JDT LS required");
        Files.writeString(root.resolve("pom.xml"),"""
                <project xmlns="http://maven.apache.org/POM/4.0.0">
                  <modelVersion>4.0.0</modelVersion><groupId>demo</groupId><artifactId>project-inspection</artifactId><version>1</version>
                  <properties><maven.compiler.release>17</maven.compiler.release></properties>
                </project>
                """);
        Path src=Files.createDirectories(root.resolve("src/main/java/demo"));
        String folderSource="package demo; class Main { void run() {} }";
        Path open=Files.writeString(src.resolve("Main.java"),folderSource);
        Path broken=Files.writeString(src.resolve("Broken.java"),"package demo; class Broken { int wrong = \"text\"; }");
        try(var servers=new LanguageServers();var doc=servers.connect(open,root,"java",Map.of("java",List.of("jdtls")))){
            var result=doc.inspectJavaWorkspace(folderSource).get(100,TimeUnit.SECONDS);
            assertNotNull(result,"JDT must reply to workspace inspection");
            assertEquals(LanguageServers.JavaInspection.WITH_ERROR,result,"The actual workspace build must report errors");
            long end=System.nanoTime()+TimeUnit.SECONDS.toNanos(30);
            boolean found=false;
            while(!found && System.nanoTime()<end){
                found=doc.workspaceProblems().getOrDefault(broken.toRealPath(),List.of()).stream().anyMatch(d->
                    d.getSeverity()==org.eclipse.lsp4j.DiagnosticSeverity.Error && d.getMessage().toLowerCase(Locale.ROOT).contains("type mismatch"));
                if(!found)Thread.sleep(200);
            }
            assertTrue(found,()->"JDT must report actual errors in unopened Broken.java; build="+result+" problems="+doc.workspaceProblems());
            assertFalse(doc.workspaceProblems().containsKey(open.toRealPath()),"Open diagnostics must not be duplicated");
            Files.writeString(broken,"package demo; class Broken { int wrong = 1; }");
            servers.fileSaved(broken);
            var repaired=doc.inspectJavaWorkspace(folderSource).get(100,TimeUnit.SECONDS);
            assertNotNull(repaired);assertEquals(LanguageServers.JavaInspection.SUCCEED,repaired,"Repaired project must build without errors");
            long clearEnd=System.nanoTime()+TimeUnit.SECONDS.toNanos(15);
            while(doc.workspaceProblems().containsKey(broken.toRealPath()) && System.nanoTime()<clearEnd) Thread.sleep(100);
            assertFalse(doc.workspaceProblems().containsKey(broken.toRealPath()),"Repaired unopened file must clear its stale error");
        }
        LanguageServers.awaitShutdowns();
    }

    @Test
    void realJdtReturnsSignatureAndOrganizeImports(@TempDir Path root) throws Exception {
        requireServer(BundledJdt.available() || LanguageServers.findJdtHome().isPresent(), "JDT LS required");
        Path src=Files.createDirectories(root.resolve("src/demo"));
        String source="package demo; import java.util.Set; import java.util.List; class Main { void run() { List<String> list = List.of(); list.get(0); } }";
        Path file=Files.writeString(src.resolve("Main.java"),source);
        try(var servers=new LanguageServers();var doc=servers.connect(file,root,"java",Map.of("java",List.of("jdtls")))){
            var caret=new Position(0,source.indexOf("get(")+4);
            boolean signatureFound=false;
            for(int attempt=0;attempt<6 && !signatureFound;attempt++){
                var help=doc.query(source,(svc,id)->svc.signatureHelp(new org.eclipse.lsp4j.SignatureHelpParams(id,caret))).get(30,TimeUnit.SECONDS);
                signatureFound=help!=null && help.getSignatures()!=null && help.getSignatures().stream().anyMatch(sig->
                        sig.getLabel().contains("get(") && sig.getLabel().contains("int"));
                if(!signatureFound)Thread.sleep(500);
            }
            assertTrue(signatureFound,"JDT must return its actual List.get(int) signature");
            var context=new org.eclipse.lsp4j.CodeActionContext(List.of());
            context.setOnly(List.of("source.organizeImports"));
            var actions=doc.query(source,(svc,id)->svc.codeAction(new org.eclipse.lsp4j.CodeActionParams(id,
                    new org.eclipse.lsp4j.Range(caret,caret),context))).get(30,TimeUnit.SECONDS);
            assertNotNull(actions);
            var selected=actions.stream().filter(entry->entry.isRight() && entry.getRight().getKind()!=null &&
                    entry.getRight().getKind().startsWith("source.organizeImports")).findFirst().orElseThrow().getRight();
            if(selected.getEdit()==null && selected.getData()!=null){
                assertTrue(doc.supportsCodeActionResolve());
                var unresolved=selected;
                selected=doc.query(source,(svc,id)->svc.resolveCodeAction(unresolved)).get(30,TimeUnit.SECONDS);
            }
            assertNotNull(selected);
            assertTrue(selected.getEdit()!=null || (selected.getCommand()!=null &&
                            "java.apply.workspaceEdit".equals(selected.getCommand().getCommand())),
                    "Expected actual resolved organize-imports edit");
            assertEquals(source,Files.readString(file),"Requests must not silently edit the file");
        }
        LanguageServers.awaitShutdowns();
    }

    @Test
    void realPythonAndJavaScriptMethods(@TempDir Path root) throws Exception {
        for (String[] example : new String[][] {
                {"python", "pyright-langserver", "py", "value = 'abc'" + (char)10 + "value.uppe", "upper"},
                {"javascript", "typescript-language-server", "js", "const value = 'abc'; value.subs", "substring"}}) {
            requireExecutable(example[1]);
            Path project = Files.createDirectories(root.resolve(example[0]));
            String text = example[3];
            Path file = Files.writeString(project.resolve("main." + example[2]),text);
            int line = (int) text.chars().filter(c -> c == 10).count(), character = text.length()-text.lastIndexOf(10)-1;
            try (var servers=new LanguageServers();var doc=servers.connect(file,project,example[0],Map.of(example[0],List.of(example[1],"--stdio")))) {
                boolean found=false;
                for(int attempt=0;attempt<5&&!found;attempt++){
                    var response=doc.query(text,(service,id)->service.completion(new org.eclipse.lsp4j.CompletionParams(id,new Position(line,character))))
                        .get(48,TimeUnit.SECONDS);
                    var items=response==null?List.<org.eclipse.lsp4j.CompletionItem>of():response.isLeft()?response.getLeft():response.getRight().getItems();
                    found=items.stream().anyMatch(item->item.getLabel().contains(example[4]));
                    if(!found)Thread.sleep(900);
                }
                assertTrue(found,"Expected "+example[4]+" from "+example[1]);
            }
        }
    }


    @Test
    void realPythonHtmlCssAndPhpExtensions(@TempDir Path root) throws Exception {
        var cases = List.of(
            new String[]{"python","pyright-langserver","py","from helper import Helper\nHelper().custom_frame_m","custom_frame_method"},
            new String[]{"html","vscode-html-language-server","html","<bu","button"},
            new String[]{"css","vscode-css-language-server","css","body { displ","display"},
            new String[]{"php","intelephense","php","<?php\nfunction customFrameMethod(): string { return 'ok'; }\ncustomFrameM","customFrameMethod"}
        );
        for (String[] example : cases) {
            requireExecutable(example[1]);
            Path project = Files.createDirectories(root.resolve(example[0]));
            if (example[0].equals("python")) Files.writeString(project.resolve("helper.py"),
                "class Helper:\n    def custom_frame_method(self) -> str:\n        return 'ok'\n");
            String text = example[3];
            Path file = Files.writeString(project.resolve("main." + example[2]),text);
            int line = (int) text.chars().filter(c -> c == 10).count(), character = text.length()-text.lastIndexOf(10)-1;
            try (var servers=new LanguageServers();var doc=servers.connect(file,project,example[0],Map.of(example[0],List.of(example[1],"--stdio")))) {
                boolean found=false;
                for(int attempt=0;attempt<6&&!found;attempt++){
                    var response=doc.query(text,(service,id)->service.completion(new org.eclipse.lsp4j.CompletionParams(id,new Position(line,character))))
                        .get(48,TimeUnit.SECONDS);
                    var items=response==null?List.<org.eclipse.lsp4j.CompletionItem>of():response.isLeft()?response.getLeft():response.getRight().getItems();
                    found=items.stream().anyMatch(item->item.getLabel().contains(example[4]));
                    if(!found)Thread.sleep(900);
                }
                assertTrue(found,"Expected "+example[4]+" from "+example[1]);
                System.out.println("LSP VERIFIED: "+example[0]+" -> "+example[4]);
            }
        }
    }


    @Test
    void realPyrightReturnsHierarchicalDocumentSymbols(@TempDir Path root) throws Exception {
        requireExecutable("pyright-langserver");
        String text="class Helper:\n    def custom_method(self) -> str:\n        return 'ok'\n";
        Path file=Files.writeString(root.resolve("main.py"),text);
        try (var servers=new LanguageServers();var doc=servers.connect(file,root,"python",Map.of("python",List.of("pyright-langserver","--stdio")))){
            boolean found=false;
            for(int attempt=0;attempt<5&&!found;attempt++){
                var symbols=doc.query(text,(service,id)->service.documentSymbol(new org.eclipse.lsp4j.DocumentSymbolParams(id))).get(30,TimeUnit.SECONDS);
                if(symbols!=null)for(var symbol:symbols)if(symbol.isRight()&&"Helper".equals(symbol.getRight().getName())){
                    var children=symbol.getRight().getChildren();
                    found=children!=null&&children.stream().anyMatch(child->child.getName().equals("custom_method"));
                }
                if(!found)Thread.sleep(500);
            }
            assertTrue(found,"Pyright should return class with nested method");
        }
    }

    @Test
    void completionUsesCurrentTextAndUtf16Positions(@TempDir Path root) throws Exception {
        Path python;
        try { python = ch.framedev.config.Runners.executable("python3"); }
        catch (java.io.IOException ex) {
            try { python = ch.framedev.config.Runners.executable("python"); }
            catch (java.io.IOException missing) { requireServer(false, "Python not installed"); return; }
        }
        // A small stdio peer makes this test independent of the user's installed servers.
        var script =
                Files.writeString(
                        root.resolve("mock server.py"),
                        """
                        import sys, json
                        stream = sys.stdin.buffer
                        while True:
                            header = stream.readline()
                            if not header:
                                break
                            size = int(header.split(b':')[1])
                            while stream.readline().strip():
                                pass
                            msg = json.loads(stream.read(size))
                            method = msg['method']
                            result = None
                            if method == 'initialize':
                                result = {'capabilities': {'textDocumentSync': 2, 'completionProvider': {}}}
                            elif method == 'textDocument/didOpen':
                                text = msg['params']['textDocument']['text']
                            elif method == 'textDocument/didChange':
                                change = msg['params']['contentChanges'][0]
                                assert change['range']['end'] == {'line': 1, 'character': 3}
                                text = change['text']
                            elif method == 'textDocument/completion':
                                pos = msg['params']['position']
                                result = [{'label': text + str(pos['character'])}]
                            elif method == 'exit':
                                break
                            if 'id' in msg:
                                data = json.dumps({'jsonrpc':'2.0','id':msg['id'],'result':result})
                                sys.stdout.write(f'Content-Length: {len(data)}\\r\\n\\r\\n{data}')
                                sys.stdout.flush()
                        """);
        var commands = Map.of("example", List.of(python.toString(), script.toString()));
        var file = Files.writeString(root.resolve("source.exm"), "saved");
        try (var servers = new LanguageServers();
                var document = servers.connect(file, root, "Example", commands)) {
            var responses = new LinkedBlockingQueue<String>();
            for (String text : List.of("a\n😀.", "b\n😀.")) {
                document.request(
                        text,
                        new Position(1, 3),
                        items -> {
                            if (SwingUtilities.isEventDispatchThread())
                                responses.add(items.getFirst().getLabel());
                        });
                assertEquals(text + "3", responses.poll(6, TimeUnit.SECONDS));
            }
            assertEquals("saved", Files.readString(file));
        }
    }
}
