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
                var pythonMetadata=new CommandPalette(editor).commands().stream()
                        .filter(command->command.id().equals("extension.frame.python.install-python")).findFirst().orElseThrow();
                assertEquals("Extension / Language Support",pythonMetadata.category());
                assertTrue(pythonMetadata.commandAliases().contains("Pyright"));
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
                String originalProfile=host.activeProfile();host.createProfile("No example JARs",false);
                assertFalse(editor.actions.containsKey(action));assertTrue(editor.extensionRunners("lua").isEmpty());
                assertTrue(editor.extensionRunners("python").isEmpty());
                assertEquals(baseline,editor.current().language);assertEquals(dirty,editor.current().area.getText());
                assertTrue(editor.current().dirty);
                host.selectProfile(originalProfile);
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
    @Test void realExtensionScopedWorkAndReviewedEdits(@TempDir Path work)throws Exception{
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless());
        Path base=work.resolve("scoped/src/main");
        Path sources=Files.createDirectories(base.resolve("java/fixture"));
        Files.writeString(sources.resolve("ScopedProvider.java"),"""
                package fixture;
                import ch.framedev.extensions.*;
                import java.util.*;
                public class ScopedProvider implements FrameExtension {
                    public static ExtensionContext context;
                    public static final List<ExtensionContext.DocumentEvent> events=new ArrayList<>();
                    public String id(){return "fixture.scoped";}
                    public String name(){return "Scoped fixture";}
                    public void activate(ExtensionContext c){
                        context=c;
                        c.onDocumentEvent(events::add);
                        c.registerCommand("capture","Capture context",()->c.workspaceSnapshot());
                    }
                }
                """);
        Path services=Files.createDirectories(base.resolve("resources/META-INF/services"));
        Files.writeString(services.resolve("ch.framedev.extensions.FrameExtension"),"fixture.ScopedProvider");
        Path jar=compileModule(work,"scoped-provider",base,Files.createDirectories(Yaml.HOME.resolve("extensions")).resolve("scoped-example.jar"));
        Path project=Files.createDirectory(work.resolve("project")),outside=Files.writeString(work.resolve("outside.txt"),"secret");
        Path one=Files.writeString(project.resolve("one.txt"),"one").toRealPath(),two=Files.writeString(project.resolve("two.txt"),"two").toRealPath();
        var editorRef=new java.util.concurrent.atomic.AtomicReference<Editor>();
        var contextRef=new java.util.concurrent.atomic.AtomicReference<ch.framedev.extensions.ExtensionContext>();
        var hostRef=new java.util.concurrent.atomic.AtomicReference<ExtensionHost>();
        var originalProfile=new java.util.concurrent.atomic.AtomicReference<String>();
        var eventsRef=new java.util.concurrent.atomic.AtomicReference<List<?>>();
        var started=new java.util.concurrent.CountDownLatch(1);
        var completed=new java.util.concurrent.CountDownLatch(1);
        var cancelled=new java.util.concurrent.CountDownLatch(1);
        var failed=new java.util.concurrent.CountDownLatch(1);
        var handle=new java.util.concurrent.atomic.AtomicReference<ch.framedev.extensions.ExtensionContext.TaskHandle>();
        var unexpected=new java.util.concurrent.atomic.AtomicBoolean();
        try{
            edt(()->{
                var editor=new Editor(new String[0]);editorRef.set(editor);
                var field=Editor.class.getDeclaredField("extensions");field.setAccessible(true);var host=(ExtensionHost)field.get(editor);hostRef.set(host);
                host.enableExtension(jar.getFileName().toString());
                assertEquals("Enabled",host.extensionStatus(jar.getFileName().toString()));
                var loaded=ExtensionHost.class.getDeclaredField("loaded");loaded.setAccessible(true);
                Object entry=((Map<?,?>)loaded.get(host)).get(jar.getFileName().toString());
                var loader=entry.getClass().getDeclaredMethod("loader");loader.setAccessible(true);
                Class<?> provider=Class.forName("fixture.ScopedProvider",true,(ClassLoader)loader.invoke(entry));
                var context=(ch.framedev.extensions.ExtensionContext)provider.getField("context").get(null);contextRef.set(context);
                eventsRef.set((List<?>)provider.getField("events").get(null));
                editor.folder(project);editor.open(one);editor.open(two);editor.open(outside);
                var snapshot=context.workspaceSnapshot();
                assertEquals(2,snapshot.documents().size());
                assertThrows(UnsupportedOperationException.class,()->snapshot.documents().clear());
                assertTrue(snapshot.documents().stream().noneMatch(d->d.text().contains("secret")));
                // Exceed the document count without reading any closed workspace files.
                var extra=new ArrayList<ch.framedev.editor.DocumentTab>();
                for(int index=0;index<16;index++){
                    editor.open(Files.writeString(project.resolve("extra-"+index+".txt"),"extra"));
                    extra.add(editor.current());
                }
                var bounded=context.workspaceSnapshot();
                assertEquals(16,bounded.documents().size());assertEquals(2,bounded.omitted());
                extra.forEach(editor::removeTab);
                assertEquals(2,context.workspaceSnapshot().documents().size());

                context.submitTask((immutable,token)->{
                    assertFalse(SwingUtilities.isEventDispatchThread());token.checkCancelled();
                    return immutable.documents().size();
                },count->{if(count!=2||!SwingUtilities.isEventDispatchThread())unexpected.set(true);completed.countDown();},
                    failure->{unexpected.set(true);completed.countDown();});
                context.submitTask((immutable,token)->{throw new java.io.IOException("expected fixture");},
                    result->{unexpected.set(true);failed.countDown();},
                    failure->{if(!SwingUtilities.isEventDispatchThread()||!"expected fixture".equals(failure.getMessage()))unexpected.set(true);failed.countDown();});
                return null;
            });
            assertTrue(completed.await(10,java.util.concurrent.TimeUnit.SECONDS));assertTrue(failed.await(10,java.util.concurrent.TimeUnit.SECONDS));assertFalse(unexpected.get());
            edt(()->{
                var editor=editorRef.get();var context=contextRef.get();
                var workspace=context.workspaceSnapshot();
                var edits=workspace.documents().stream().map(d->new ch.framedev.extensions.ExtensionContext.WorkspaceReplacement(d.id(),d.revision(),0,d.text().length(),d.text().toUpperCase())).toList();
                respondToReview(editor,"Cancel",null);
                assertEquals(ch.framedev.extensions.ExtensionContext.WorkspaceEditResult.CANCELLED,context.reviewWorkspaceEdits(workspace,edits));
                assertEquals("one",editor.documents.values().stream().filter(t->one.equals(t.path)).findFirst().orElseThrow().area.getText());
                respondToReview(editor,"Apply",null);
                assertEquals(ch.framedev.extensions.ExtensionContext.WorkspaceEditResult.APPLIED,context.reviewWorkspaceEdits(workspace,edits));
                assertEquals("ONE",editor.documents.values().stream().filter(t->one.equals(t.path)).findFirst().orElseThrow().area.getText());
                assertEquals("TWO",editor.documents.values().stream().filter(t->two.equals(t.path)).findFirst().orElseThrow().area.getText());
                assertEquals("one",Files.readString(one));assertEquals("two",Files.readString(two));
                assertEquals(ch.framedev.extensions.ExtensionContext.WorkspaceEditResult.STALE,context.reviewWorkspaceEdits(workspace,edits));
                var next=context.workspaceSnapshot();
                var nextEdits=next.documents().stream().map(d->new ch.framedev.extensions.ExtensionContext.WorkspaceReplacement(d.id(),d.revision(),0,d.text().length(),"modified")).toList();
                respondToReview(editor,"Apply",()->editor.documents.values().stream().filter(t->one.equals(t.path)).findFirst().orElseThrow().area.append("!"));
                assertEquals(ch.framedev.extensions.ExtensionContext.WorkspaceEditResult.STALE,context.reviewWorkspaceEdits(next,nextEdits));
                assertEquals("TWO",editor.documents.values().stream().filter(t->two.equals(t.path)).findFirst().orElseThrow().area.getText());
                handle.set(context.submitTask((immutable,token)->{
                    started.countDown();
                    try{Thread.sleep(60_000);return 1;}finally{cancelled.countDown();}
                },result->unexpected.set(true),error->unexpected.set(true)));
                return null;
            });
            assertTrue(started.await(10,java.util.concurrent.TimeUnit.SECONDS));
            edt(()->{
                assertTrue(eventsRef.get().stream().anyMatch(event->event instanceof ch.framedev.extensions.ExtensionContext.DocumentEvent d
                        &&d.type()==ch.framedev.extensions.ExtensionContext.DocumentEventType.CHANGED));
                originalProfile.set(hostRef.get().activeProfile());hostRef.get().createProfile("Scoped copy",true);
                assertEquals("Enabled",hostRef.get().extensionStatus(jar.getFileName().toString()));
                assertTrue(handle.get().isCancelled());
                return null;
            });
            assertTrue(cancelled.await(10,java.util.concurrent.TimeUnit.SECONDS));
            edt(()->{assertFalse(unexpected.get());
                int eventCount=eventsRef.get().size();
                hostRef.get().disableExtension(jar.getFileName().toString());
                editorRef.get().current().area.append("disabled");
                assertEquals(eventCount,eventsRef.get().size());
                assertThrows(IllegalStateException.class,()->contextRef.get().workspaceSnapshot());
                hostRef.get().uninstallExtension(jar.getFileName().toString());hostRef.get().selectProfile(originalProfile.get());return null;});
        }finally{if(editorRef.get()!=null)edt(()->{editorRef.get().dispose();return null;});}
    }
    @Test void realContributionJarUsesExistingEditorAndProfileWorkflows(@TempDir Path work)throws Exception{
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless());
        Path base=work.resolve("contributions/src/main"),sources=Files.createDirectories(base.resolve("java/fixture"));
        Files.writeString(sources.resolve("Contributions.java"),"""
                package fixture;
                import ch.framedev.extensions.*;
                import java.util.*;
                import java.util.concurrent.CountDownLatch;
                public class Contributions implements FrameExtension {
                    public static final CountDownLatch started=new CountDownLatch(1),cancelled=new CountDownLatch(1);
                    public String id(){return "fixture.contributions";}
                    public String name(){return "Contribution fixture";}
                    public void activate(ExtensionContext c){
                        c.registerSnippet(new ExtensionContext.SnippetContribution("sample","Sample snippet","java","zzfrag",
                                "int ${1:name} = 1;$0",ExtensionContext.SnippetStyle.PLACEHOLDERS,true,"ctrl alt shift J"));
                        c.registerSnippet(new ExtensionContext.SnippetContribution("shadow","Shadow snippet","java","sout",
                                "must not shadow",ExtensionContext.SnippetStyle.LITERAL,false,null));
                        c.registerTemplate(new ExtensionContext.TemplateContribution("sample","Sample template","java","class Sample {}\\n",true,null));
                        c.registerContextAction("selection","Selection action",
                                new ExtensionContext.ActionContext(Set.of("java"),true,true,true,true),
                                Set.of(ExtensionContext.ActionPlacement.MENU,ExtensionContext.ActionPlacement.EDITOR_CONTEXT),null,
                                ()->c.replaceSelection("changed"));
                        c.registerProjectTask("sample","Sample task",null,(snapshot,token)->{
                            if(javax.swing.SwingUtilities.isEventDispatchThread()||snapshot.project()==null)throw new IllegalStateException("missing project context");
                            started.countDown();try{Thread.sleep(60_000);return "finished";}finally{cancelled.countDown();}
                        });
                    }
                }
                """);
        Files.writeString(Files.createDirectories(base.resolve("resources/META-INF/services")).resolve("ch.framedev.extensions.FrameExtension"),"fixture.Contributions");
        Path jar=compileModule(work,"contribution-provider",base,Files.createDirectories(Yaml.HOME.resolve("extensions")).resolve("contribution-example.jar"));
        Path project=Files.createDirectory(work.resolve("project")),source=Files.writeString(project.resolve("Sample.java"),"zzfrag");
        Path other=Files.writeString(work.resolve("Outside.java"),"outside");
        var editorRef=new java.util.concurrent.atomic.AtomicReference<Editor>();
        var hostRef=new java.util.concurrent.atomic.AtomicReference<ExtensionHost>();
        var startedRef=new java.util.concurrent.atomic.AtomicReference<java.util.concurrent.CountDownLatch>();
        var cancelledRef=new java.util.concurrent.atomic.AtomicReference<java.util.concurrent.CountDownLatch>();
        var prefix="extension.fixture.contributions.";
        try{
            edt(()->{
                var editor=new Editor(new String[0]);editorRef.set(editor);
                var field=Editor.class.getDeclaredField("extensions");field.setAccessible(true);var host=(ExtensionHost)field.get(editor);hostRef.set(host);
                host.enableExtension(jar.getFileName().toString());assertEquals("Enabled",host.extensionStatus(jar.getFileName().toString()));
                assertFalse(editor.actions.get(prefix+"task.sample").isEnabled());assertFalse(editor.actions.get(prefix+"template.sample").isEnabled());
                editor.folder(project);editor.open(source);
                var d=editor.current();d.area.setCaretPosition(d.area.getText().length());
                var palette=new CommandPalette(editor);
                assertTrue(palette.commands().stream().anyMatch(command->command.id().equals(prefix+"snippet.sample")&&!command.shortcut().isBlank()));
                assertTrue(Boolean.TRUE.equals(editor.actions.get(prefix+"snippet.sample").getValue(Workspace.EXTENSION_MENU)));
                assertTrue(Boolean.TRUE.equals(editor.actions.get(prefix+"snippet.sample").getValue(Workspace.EXTENSION_CONTEXT)));
                var proposal=d.completion.getCompletionProvider().getCompletions(d.area).stream().filter(c->c.getReplacementText().contains("int name = 1;")).findFirst().orElseThrow();
                var accept=ch.framedev.editor.CodeCompletion.class.getDeclaredMethod("insertCompletion",org.fife.ui.autocomplete.Completion.class,boolean.class);
                accept.setAccessible(true);accept.invoke(d.completion,proposal,false);
                assertEquals("int name = 1;",d.area.getText());assertEquals("name",d.area.getSelectedText());
                d.area.undoLastAction();assertEquals("zzfrag",d.area.getText());
                var vocab=host.snippetVocabulary(d,editor.config.completions.get(d.language));
                assertEquals("System.out.println(|);",vocab.snippets().get("sout"));
                d.area.select(0,d.area.getText().length());
                editor.actions.get(prefix+"snippet.sample").actionPerformed(null);
                assertEquals("int name = 1;",d.area.getText());assertEquals("name",d.area.getSelectedText());
                assertTrue(editor.actions.get(prefix+"selection").isEnabled());
                editor.actions.get(prefix+"selection").actionPerformed(null);assertEquals("int changed = 1;",d.area.getText());
                d.area.setCaretPosition(0);
                assertFalse(editor.actions.get(prefix+"selection").isEnabled());
                editor.open(other);editor.current().area.selectAll();
                assertFalse(editor.actions.get(prefix+"selection").isEnabled());
                editor.actions.get(prefix+"selection").actionPerformed(null);assertEquals("outside",editor.current().area.getText());
                editor.actions.get(prefix+"template.sample").actionPerformed(null);
                var template=editor.current();assertNull(template.path);assertEquals("JAVA",template.language);
                assertTrue(template.dirty);assertEquals("class Sample {}\n",template.area.getText());
                assertEquals("zzfrag",Files.readString(source));try(var files=Files.list(project)){assertEquals(1,files.count());}
                var loaded=ExtensionHost.class.getDeclaredField("loaded");loaded.setAccessible(true);
                Object entry=((Map<?,?>)loaded.get(host)).get(jar.getFileName().toString());
                var loader=entry.getClass().getDeclaredMethod("loader");loader.setAccessible(true);
                Class<?> provider=Class.forName("fixture.Contributions",true,(ClassLoader)loader.invoke(entry));
                startedRef.set((java.util.concurrent.CountDownLatch)provider.getField("started").get(null));
                cancelledRef.set((java.util.concurrent.CountDownLatch)provider.getField("cancelled").get(null));
                editor.actions.get(prefix+"task.sample").actionPerformed(null);
                assertTrue(editor.actions.get(prefix+"task.sample.cancel").isEnabled());
                assertFalse(editor.actions.get(prefix+"task.sample").isEnabled());
                return null;
            });
            assertTrue(startedRef.get().await(10,java.util.concurrent.TimeUnit.SECONDS));
            edt(()->{
                var editor=editorRef.get();var host=hostRef.get();
                editor.actions.get(prefix+"task.sample.cancel").actionPerformed(null);
                assertFalse(editor.actions.get(prefix+"task.sample.cancel").isEnabled());
                editor.open(source);String dirty=editor.current().area.getText();
                String originalProfile=host.activeProfile();host.createProfile("No contributions",false);
                assertFalse(editor.actions.containsKey(prefix+"snippet.sample"));
                assertFalse(host.snippetVocabulary(editor.current(),editor.config.completions.get("java")).snippets().containsKey("zzfrag"));
                assertEquals(dirty,editor.current().area.getText());
                host.selectProfile(originalProfile);
                assertTrue(editor.actions.containsKey(prefix+"snippet.sample"));
                host.uninstallExtension(jar.getFileName().toString());
                assertFalse(editor.actions.containsKey(prefix+"template.sample"));
                return null;
            });
            assertTrue(cancelledRef.get().await(10,java.util.concurrent.TimeUnit.SECONDS));
        }finally{if(editorRef.get()!=null)edt(()->{editorRef.get().dispose();return null;});}
    }
    @Test void realMetadataCommandsUsePaletteContextCollisionAndProfileLifecycle(@TempDir Path work)throws Exception{
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless());
        Path base=work.resolve("metadata/src/main"),sources=Files.createDirectories(base.resolve("java/fixture"));
        Files.writeString(sources.resolve("MetadataProvider.java"),"""
                package fixture;
                import ch.framedev.extensions.*;
                import java.util.*;
                public class MetadataProvider implements FrameExtension {
                    public String id(){return "fixture.metadata";}
                    public String name(){return "Metadata fixture";}
                    public void activate(ExtensionContext c){
                        c.registerCommand(new ExtensionContext.CommandContribution("replace","Replace selection",
                            "Replace selected source with the fixture value","Refactoring",List.of("unique fixture alias","replace text"),
                            new ExtensionContext.ActionContext(Set.of("java"),true,true,true,true),
                            Set.of(ExtensionContext.ActionPlacement.MENU,ExtensionContext.ActionPlacement.EDITOR_CONTEXT),
                            "ctrl S"),()->c.replaceSelection("metadata"));
                        c.registerCommand(new ExtensionContext.CommandContribution("free","Free command",
                            "A second command","Refactoring",List.of("unique free alias"),null,Set.of(),"ctrl alt shift J"),
                            ()->c.replaceSelection("free"));
                        c.registerCommand(new ExtensionContext.CommandContribution("failure","Failure command"),()->{throw new IllegalStateException("fixture failure");});
                        c.registerCommand("legacy","Legacy command",()->c.replaceSelection("legacy"));
                    }
                }
                """);
        Files.writeString(Files.createDirectories(base.resolve("resources/META-INF/services")).resolve("ch.framedev.extensions.FrameExtension"),"fixture.MetadataProvider");
        Path dir=Files.createDirectories(Yaml.HOME.resolve("extensions"));
        Path jar=compileModule(work,"metadata-provider",base,dir.resolve("metadata-example.jar"));
        Path duplicate=work.resolve("duplicate/src/main"),duplicateSources=Files.createDirectories(duplicate.resolve("java/fixture"));
        Files.writeString(duplicateSources.resolve("DuplicateProvider.java"),"""
                package fixture;
                import ch.framedev.extensions.*;
                public class DuplicateProvider implements FrameExtension {
                    public String id(){return "fixture.metadata";}
                    public String name(){return "Duplicate fixture";}
                    public void activate(ExtensionContext c){
                        c.registerCommand(new ExtensionContext.CommandContribution("replace","Duplicate command"),()->c.replaceSelection("DUPLICATE"));
                    }
                }
                """);
        Files.writeString(Files.createDirectories(duplicate.resolve("resources/META-INF/services")).resolve("ch.framedev.extensions.FrameExtension"),"fixture.DuplicateProvider");
        Path duplicateJar=compileModule(work,"metadata-duplicate",duplicate,dir.resolve("metadata-duplicate.jar"));
        Path project=Files.createDirectory(work.resolve("project")),source=Files.writeString(project.resolve("Source.java"),"source");
        var editorRef=new java.util.concurrent.atomic.AtomicReference<Editor>();
        var hostRef=new java.util.concurrent.atomic.AtomicReference<ExtensionHost>();
        var oldAction=new java.util.concurrent.atomic.AtomicReference<javax.swing.Action>();
        var failure=new java.util.concurrent.atomic.AtomicReference<Throwable>();
        String id="extension.fixture.metadata.replace",prefix="extension.fixture.metadata.";
        try{
            edt(()->{
                var editor=new Editor(new String[0]);editorRef.set(editor);editor.setVisible(true);
                var field=Editor.class.getDeclaredField("extensions");field.setAccessible(true);var host=(ExtensionHost)field.get(editor);hostRef.set(host);
                host.enableExtension(jar.getFileName().toString());
                assertEquals("Enabled",host.extensionStatus(jar.getFileName().toString()));
                var palette=new CommandPalette(editor);
                assertFalse(palette.commands().stream().anyMatch(c->c.id().equals(id)));
                editor.folder(project);editor.open(source);editor.current().area.selectAll();
                var command=palette.commands().stream().filter(c->c.id().equals(id)).findFirst().orElseThrow(()->new AssertionError("Context unavailable: "+editor.current().language+" / "+editor.current().area.getSelectedText()+" / "+editor.actions.get(id).isEnabled()));
                oldAction.set(command.action());
                assertEquals("Extension / Refactoring",command.category());
                assertTrue(command.description().contains("fixture value"));
                assertEquals(command,CommandPalette.filter(palette.commands(),"unique fixture alias",List.of()).getFirst());
                assertTrue(command.shortcut().isEmpty(),"Built-in Save shortcut must not be overridden");
                assertTrue(command.displayDescription().contains("already assigned"));
                assertSame(editor.actions.get("save"),editor.getRootPane().getActionMap().get("save"));
                assertFalse(palette.commands().stream().filter(c->c.id().equals(prefix+"free")).findFirst().orElseThrow().shortcut().isBlank());
                assertTrue(command.action().isEnabled());
                host.enableExtension(duplicateJar.getFileName().toString());
                assertNotEquals("Enabled",host.extensionStatus(duplicateJar.getFileName().toString()));
                assertSame(command.action(),editor.actions.get(id));
                var timer=new javax.swing.Timer(120,e->{
                    ((javax.swing.Timer)e.getSource()).stop();
                    try{
                        var dialog=Arrays.stream(editor.getOwnedWindows()).filter(w->w instanceof javax.swing.JDialog d&&d.isShowing()&&d.getTitle().equals("Command Palette"))
                                .map(javax.swing.JDialog.class::cast).findFirst().orElseThrow();
                        var fieldSearch=(javax.swing.JTextField)((java.awt.BorderLayout)dialog.getContentPane().getLayout()).getLayoutComponent(java.awt.BorderLayout.NORTH);
                        fieldSearch.setText("unique fixture alias");
                        fieldSearch.postActionEvent();
                    }catch(Throwable ex){failure.set(ex);for(var window:editor.getOwnedWindows())if(window instanceof javax.swing.JDialog)window.dispose();}
                });timer.setRepeats(false);timer.start();editor.actions.get("palette").actionPerformed(null);timer.stop();
                return null;
            });
            edt(()->{
                if(failure.get()!=null)throw new AssertionError(failure.get());
                var editor=editorRef.get();var host=hostRef.get();var palette=new CommandPalette(editor);
                assertEquals("metadata",editor.current().area.getText());
                editor.current().area.setCaretPosition(0);
                oldAction.get().actionPerformed(null);assertEquals("metadata",editor.current().area.getText());
                assertFalse(palette.commands().stream().anyMatch(c->c.id().equals(id)));
                editor.actions.get(prefix+"failure").actionPerformed(null);
                editor.actions.get(prefix+"legacy").actionPerformed(null);
                assertEquals("legacymetadata",editor.current().area.getText());
                String originalProfile=host.activeProfile();host.createProfile("No metadata commands",false);
                assertFalse(editor.actions.containsKey(id));assertFalse(palette.commands().stream().anyMatch(c->c.id().startsWith(prefix)));
                editor.current().area.selectAll();oldAction.get().actionPerformed(null);assertEquals("legacymetadata",editor.current().area.getText());
                host.selectProfile(originalProfile);
                assertTrue(palette.commands().stream().anyMatch(c->c.id().equals(id)));
                assertNotSame(oldAction.get(),editor.actions.get(id));
                oldAction.get().actionPerformed(null);assertEquals("legacymetadata",editor.current().area.getText());
                host.uninstallExtension(duplicateJar.getFileName().toString());
                host.uninstallExtension(jar.getFileName().toString());
                assertFalse(palette.commands().stream().anyMatch(c->c.id().startsWith(prefix)));
                assertFalse(Files.exists(jar));
                return null;
            });
        }finally{if(editorRef.get()!=null)edt(()->{editorRef.get().dispose();return null;});}
    }
    @Test void realPresentationJarOwnsTreesStatusAndRevisionMarkers(@TempDir Path work)throws Exception{
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless());
        Path base=work.resolve("presentation/src/main"),sources=Files.createDirectories(base.resolve("java/fixture"));
        Files.writeString(sources.resolve("PresentationProvider.java"),"""
                package fixture;
                import ch.framedev.extensions.*;
                import java.util.*;
                public class PresentationProvider implements FrameExtension {
                    public static ExtensionContext context;
                    public static int invoked;
                    public String id(){return "fixture.presentation";}
                    public String name(){return "Presentation fixture";}
                    public void activate(ExtensionContext c){
                        context=c;
                        c.registerCommand("select","Select tree or status node",()->invoked++);
                        c.registerTreeView("project","Project summary");
                        c.registerStatusItem("state","Analysis","select");
                        c.registerMarkerProvider("analysis","Analysis results");
                    }
                }
                """);
        Files.writeString(Files.createDirectories(base.resolve("resources/META-INF/services")).resolve("ch.framedev.extensions.FrameExtension"),"fixture.PresentationProvider");
        Path jar=compileModule(work,"presentation-provider",base,Files.createDirectories(Yaml.HOME.resolve("extensions")).resolve("presentation-example.jar"));
        Path project=Files.createDirectory(work.resolve("project")),source=Files.writeString(project.resolve("Source.java"),"source text");
        Path other=Files.createDirectory(work.resolve("other"));
        var editorRef=new java.util.concurrent.atomic.AtomicReference<Editor>();
        var contextRef=new java.util.concurrent.atomic.AtomicReference<ch.framedev.extensions.ExtensionContext>();
        var oldScope=new java.util.concurrent.atomic.AtomicReference<ch.framedev.extensions.ExtensionContext.WorkspaceSnapshot>();
        var oldDocument=new java.util.concurrent.atomic.AtomicReference<ch.framedev.extensions.ExtensionContext.DocumentSnapshot>();
        var providerRef=new java.util.concurrent.atomic.AtomicReference<Class<?>>();
        var hostRef=new java.util.concurrent.atomic.AtomicReference<ExtensionHost>();
        var treeRef=new java.util.concurrent.atomic.AtomicReference<javax.swing.JTree>();
        var listRef=new java.util.concurrent.atomic.AtomicReference<javax.swing.JList<?>>();
        try{
            edt(()->{
                var editor=new Editor(new String[0]);editorRef.set(editor);editor.setVisible(true);
                var field=Editor.class.getDeclaredField("extensions");field.setAccessible(true);var host=(ExtensionHost)field.get(editor);hostRef.set(host);
                host.enableExtension(jar.getFileName().toString());assertEquals("Enabled",host.extensionStatus(jar.getFileName().toString()));
                var loaded=ExtensionHost.class.getDeclaredField("loaded");loaded.setAccessible(true);
                Object entry=((Map<?,?>)loaded.get(host)).get(jar.getFileName().toString());
                var loader=entry.getClass().getDeclaredMethod("loader");loader.setAccessible(true);
                Class<?> provider=Class.forName("fixture.PresentationProvider",true,(ClassLoader)loader.invoke(entry));providerRef.set(provider);
                var c=(ch.framedev.extensions.ExtensionContext)provider.getField("context").get(null);contextRef.set(c);
                assertFalse(editor.actions.get("extension.fixture.presentation.tree.project").isEnabled());
                editor.folder(project);editor.open(source);var d=editor.current();
                var scope=c.workspaceSnapshot();var doc=c.activeDocument().orElseThrow();oldScope.set(scope);oldDocument.set(doc);
                var child=new ch.framedev.extensions.ExtensionContext.TreeNode("child","Explicit tree action","select");
                var parent=new ch.framedev.extensions.ExtensionContext.TreeNode("root","Read-only summary",null,List.of(child));
                assertTrue(c.publishTree("project",scope,List.of(parent)));
                assertFalse(c.publishTree("project",scope,List.of(parent,parent)),"Duplicate node IDs must not replace the tree");
                assertTrue(c.publishStatus("state",scope,"Ready"));
                assertTrue(c.publishMarkers("analysis",scope,doc,List.of(
                        new ch.framedev.extensions.ExtensionContext.EditorMarker(ch.framedev.extensions.ExtensionContext.MarkerKind.DECORATION,ch.framedev.extensions.ExtensionContext.MarkerSeverity.HINT,0,2,"Decoration"),
                        new ch.framedev.extensions.ExtensionContext.EditorMarker(ch.framedev.extensions.ExtensionContext.MarkerKind.DIAGNOSTIC,ch.framedev.extensions.ExtensionContext.MarkerSeverity.WARNING,3,6,"Fixture diagnostic"))));
                assertFalse(c.publishMarkers("analysis",scope,doc,List.of(
                        new ch.framedev.extensions.ExtensionContext.EditorMarker(ch.framedev.extensions.ExtensionContext.MarkerKind.DIAGNOSTIC,ch.framedev.extensions.ExtensionContext.MarkerSeverity.ERROR,0,500,"Invalid range"))));
                assertEquals(2,d.area.getHighlighter().getHighlights().length);
                Object unrelated=d.area.getHighlighter().addHighlight(6,7,new javax.swing.text.DefaultHighlighter.DefaultHighlightPainter(java.awt.Color.BLUE));
                assertEquals(3,d.area.getHighlighter().getHighlights().length);
                assertEquals("source text",d.area.getText());assertFalse(d.dirty);
                editor.actions.get("extension.fixture.presentation.tree.project").actionPerformed(null);
                var tree=findPresentation(editor,javax.swing.JTree.class,"extensionTree.fixture.presentation.project");assertNotNull(tree);
                treeRef.set(tree);tree.expandRow(0);tree.setSelectionRow(1);
                tree.getActionMap().get("activateExtensionNode").actionPerformed(null);
                assertEquals(1,provider.getField("invoked").getInt(null));
                var button=findPresentation(editor,javax.swing.JButton.class,"extensionStatusItems");assertNotNull(button);assertTrue(button.isVisible());
                button.doClick();
                var selection=javax.swing.MenuSelectionManager.defaultManager().getSelectedPath();
                var menu=Arrays.stream(selection).filter(javax.swing.JPopupMenu.class::isInstance).map(javax.swing.JPopupMenu.class::cast).findFirst().orElseThrow();
                ((javax.swing.JMenuItem)menu.getComponent(0)).doClick();
                assertEquals(2,provider.getField("invoked").getInt(null));
                editor.actions.get("extension.fixture.presentation.markers.analysis").actionPerformed(null);
                var diagnostics=findPresentation(editor,javax.swing.JList.class,"extensionDiagnostics.fixture.presentation.analysis");assertNotNull(diagnostics);
                listRef.set(diagnostics);assertEquals(1,diagnostics.getModel().getSize());diagnostics.setSelectedIndex(0);
                diagnostics.getActionMap().get("gotoExtensionDiagnostic").actionPerformed(null);
                assertEquals(3,d.area.getCaretPosition());assertEquals("source text",d.area.getText());
                d.area.append("!");
                assertEquals(1,d.area.getHighlighter().getHighlights().length,"Only extension-owned highlights may be removed");
                d.area.getHighlighter().removeHighlight(unrelated);
                assertEquals(0,diagnostics.getModel().getSize());
                assertFalse(c.publishMarkers("analysis",scope,doc,List.of()));
                editor.folder(other);
                assertEquals(0,tree.getRowCount());assertFalse(button.isVisible());
                assertFalse(c.publishTree("project",scope,List.of(parent)));
                assertFalse(c.publishStatus("state",scope,"Stale"));
                assertFalse(c.publishMarkers("analysis",scope,doc,List.of()));
                String originalProfile=host.activeProfile();host.createProfile("No presentation",false);
                assertFalse(editor.actions.containsKey("extension.fixture.presentation.tree.project"));
                assertThrows(IllegalStateException.class,()->c.publishStatus("state",scope,"Disabled"));
                host.selectProfile(originalProfile);assertTrue(editor.actions.containsKey("extension.fixture.presentation.tree.project"));
                host.uninstallExtension(jar.getFileName().toString());assertFalse(Files.exists(jar));
                assertFalse(editor.actions.containsKey("extension.fixture.presentation.markers.analysis"));
                return null;
            });
        }finally{if(editorRef.get()!=null)edt(()->{editorRef.get().dispose();return null;});}
    }
    private static <T extends java.awt.Component>T findPresentation(java.awt.Component root,Class<T> type,String name){
        if(type.isInstance(root)&&name.equals(root.getName()))return type.cast(root);
        if(root instanceof java.awt.Container parent)for(var child:parent.getComponents()){
            T match=findPresentation(child,type,name);if(match!=null)return match;
        }
        return null;
    }
    @Test void realLanguageContributionReportsServerCapabilitiesAndRunsOwnedTests(@TempDir Path work)throws Exception{
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless());
        Path python;
        try{python=ch.framedev.config.Runners.executable("python3");}
        catch(java.io.IOException ex){python=ch.framedev.config.Runners.executable("python");}
        Path server=Files.writeString(work.resolve("fixture-lsp.py"),"""
                import sys,json,pathlib
                def send(value):
                    data=json.dumps(value).encode()
                    sys.stdout.buffer.write(b'Content-Length: '+str(len(data)).encode()+b'\\r\\n\\r\\n'+data)
                    sys.stdout.buffer.flush()
                text=''
                while True:
                    header=sys.stdin.buffer.readline()
                    if not header:break
                    size=int(header.split(b':')[1])
                    while sys.stdin.buffer.readline().strip():pass
                    req=json.loads(sys.stdin.buffer.read(size))
                    method=req['method']
                    with pathlib.Path(__file__).with_suffix('.rpc.log').open('a') as log:log.write(method+'\\n')
                    params=req.get('params',{})
                    result=None
                    if method=='initialize':
                        result={'capabilities':{'textDocumentSync':1,'completionProvider':{},'definitionProvider':True,'referencesProvider':True,'documentSymbolProvider':True,'workspaceSymbolProvider':True,'documentFormattingProvider':True,'codeActionProvider':False}}
                    elif method in ('textDocument/didOpen','textDocument/didChange'):
                        doc=params['textDocument']
                        text=doc.get('text',params.get('contentChanges',[{}])[0].get('text',''))
                        send({'jsonrpc':'2.0','method':'textDocument/publishDiagnostics','params':{'uri':doc['uri'],'version':doc['version'],'diagnostics':[{'range':{'start':{'line':0,'character':0},'end':{'line':0,'character':1}},'message':'fixture observed','severity':2}]}})
                    elif method=='textDocument/formatting':
                        result=[{'range':{'start':{'line':0,'character':0},'end':{'line':0,'character':len(text)}},'newText':'formatted'}]
                    elif method=='textDocument/completion':
                        result=[{'label':'fixtureCompletion'}]
                    elif method in ('textDocument/definition','textDocument/references','textDocument/documentSymbol','workspace/symbol'):result=[]
                    elif method=='exit':break
                    if 'id' in req:send({'jsonrpc':'2.0','id':req['id'],'result':result})
                """);
        Path base=work.resolve("language/src/main"),sources=Files.createDirectories(base.resolve("java/fixture"));
        Files.writeString(sources.resolve("LanguageProvider.java"),"""
                package fixture;
                import ch.framedev.extensions.*;
                import java.util.*;
                public class LanguageProvider implements FrameExtension {
                    public static ExtensionContext context;
                    public String id(){return "fixture.language";}
                    public String name(){return "Language fixture";}
                    public void activate(ExtensionContext c){
                        context=c;
                        c.registerSyntax("name: FixtureLang\\nextensions: [fxlang]\\nkeywords: [seed]\\n");
                        c.registerLanguageServer("fixturelang",List.of(System.getProperty("frame.fixture.python"),System.getProperty("frame.fixture.server")));
                        c.registerFormatter("fixturelang","Fixture formatter",(source,width)->source.toUpperCase());
                        c.registerProjectTestRunner("fixture","fixturelang","Fixture tests",(request,tools)->
                            new ProjectRunner.Plan(List.of(new ProjectRunner.Command(request.projectDirectory(),List.of(System.getProperty("frame.fixture.python"),"-c","from pathlib import Path; Path('test-ran.txt').write_text('executed')"),Map.of()))));
                    }
                }
                """);
        Files.writeString(Files.createDirectories(base.resolve("resources/META-INF/services")).resolve("ch.framedev.extensions.FrameExtension"),"fixture.LanguageProvider");
        Path jar=compileModule(work,"language-provider",base,Files.createDirectories(Yaml.HOME.resolve("extensions")).resolve("language-example.jar"));
        Path project=Files.createDirectory(work.resolve("project")),source=Files.writeString(project.resolve("source.fxlang"),"seed");
        Path receipt=project.resolve("test-ran.txt");
        var editorRef=new java.util.concurrent.atomic.AtomicReference<Editor>();
        var cRef=new java.util.concurrent.atomic.AtomicReference<ch.framedev.extensions.ExtensionContext>();
        var oldPython=System.getProperty("frame.fixture.python");var oldServer=System.getProperty("frame.fixture.server");
        Path settings=Yaml.HOME.resolve("settings.yml");String originalSettings=Files.readString(settings);
        try{
            System.setProperty("frame.fixture.python",python.toString());System.setProperty("frame.fixture.server",server.toString());
            Files.writeString(settings,originalSettings.replace("languageServers: false","languageServers: true"));
            edt(()->{
                var editor=new Editor(new String[0]);editorRef.set(editor);editor.setVisible(true);
                var field=Editor.class.getDeclaredField("extensions");field.setAccessible(true);var host=(ExtensionHost)field.get(editor);
                host.enableExtension(jar.getFileName().toString());assertEquals("Enabled",host.extensionStatus(jar.getFileName().toString()));
                var loaded=ExtensionHost.class.getDeclaredField("loaded");loaded.setAccessible(true);
                Object entry=((Map<?,?>)loaded.get(host)).get(jar.getFileName().toString());
                var loader=entry.getClass().getDeclaredMethod("loader");loader.setAccessible(true);
                var provider=Class.forName("fixture.LanguageProvider",true,(ClassLoader)loader.invoke(entry));
                cRef.set((ch.framedev.extensions.ExtensionContext)provider.getField("context").get(null));
                editor.folder(project);editor.open(source);
                assertNotNull(editor.current().server);
                editor.current().server.sync("seed");return null;
            });
            var deadline=System.nanoTime()+java.util.concurrent.TimeUnit.SECONDS.toNanos(30);
            while(!edt(()->{var c=cRef.get();var info=c.languageSupport(c.workspaceSnapshot(),c.activeDocument().orElseThrow()).orElseThrow();return info.serverReady()&&info.diagnosticsObserved();})
                    &&System.nanoTime()<deadline)Thread.sleep(100);
            edt(()->{
                var c=cRef.get();var editor=editorRef.get();var scope=c.workspaceSnapshot();var doc=c.activeDocument().orElseThrow();
                var info=c.languageSupport(scope,doc).orElseThrow();assertTrue(info.serverReady());assertTrue(info.diagnosticsObserved());
                assertEquals(Set.of(ch.framedev.extensions.ExtensionContext.LanguageFeature.COMPLETION,ch.framedev.extensions.ExtensionContext.LanguageFeature.DEFINITION,
                        ch.framedev.extensions.ExtensionContext.LanguageFeature.REFERENCES,ch.framedev.extensions.ExtensionContext.LanguageFeature.DOCUMENT_SYMBOLS,
                        ch.framedev.extensions.ExtensionContext.LanguageFeature.WORKSPACE_SYMBOLS,ch.framedev.extensions.ExtensionContext.LanguageFeature.FORMATTING),info.advertised());
                assertTrue(info.contributed().contains(ch.framedev.extensions.ExtensionContext.LanguageFeature.TEST_RUN));
                assertTrue(info.contributed().contains(ch.framedev.extensions.ExtensionContext.LanguageFeature.FORMATTING));
                assertFalse(info.contributed().contains(ch.framedev.extensions.ExtensionContext.LanguageFeature.RUN));
                assertFalse(info.contributed().contains(ch.framedev.extensions.ExtensionContext.LanguageFeature.DEBUG));
                assertFalse(c.invokeLanguageFeature(scope,doc,ch.framedev.extensions.ExtensionContext.LanguageFeature.CODE_ACTIONS));
                assertFalse(c.invokeLanguageFeature(scope,doc,ch.framedev.extensions.ExtensionContext.LanguageFeature.DECLARATION));
                assertTrue(c.invokeLanguageFeature(scope,doc,ch.framedev.extensions.ExtensionContext.LanguageFeature.COMPLETION));
                assertTrue(c.invokeLanguageFeature(scope,doc,ch.framedev.extensions.ExtensionContext.LanguageFeature.DEFINITION));
                assertTrue(c.invokeLanguageFeature(scope,doc,ch.framedev.extensions.ExtensionContext.LanguageFeature.REFERENCES));
                assertTrue(c.invokeLanguageFeature(scope,doc,ch.framedev.extensions.ExtensionContext.LanguageFeature.DOCUMENT_SYMBOLS));
                assertTrue(c.invokeLanguageFeature(scope,doc,ch.framedev.extensions.ExtensionContext.LanguageFeature.DIAGNOSTICS));
                assertTrue(c.invokeLanguageFeature(scope,doc,ch.framedev.extensions.ExtensionContext.LanguageFeature.FORMATTING));return null;
            });
            deadline=System.nanoTime()+java.util.concurrent.TimeUnit.SECONDS.toNanos(20);
            while(!edt(()->"formatted".equals(editorRef.get().current().area.getText()))&&System.nanoTime()<deadline)Thread.sleep(50);
            edt(()->{
                var editor=editorRef.get();var c=cRef.get();
                assertEquals("formatted",editor.current().area.getText());assertTrue(editor.current().dirty);
                assertEquals("seed",Files.readString(source));
                assertTrue(c.invokeLanguageFeature(c.workspaceSnapshot(),c.activeDocument().orElseThrow(),ch.framedev.extensions.ExtensionContext.LanguageFeature.TEST_RUN));
                assertFalse(Files.exists(receipt),"Dirty buffers must not be implicitly saved or tests launched");
                assertTrue(editor.save(editor.current(),false));
                assertTrue(c.invokeLanguageFeature(c.workspaceSnapshot(),c.activeDocument().orElseThrow(),ch.framedev.extensions.ExtensionContext.LanguageFeature.TEST_RUN));
                return null;
            });
            deadline=System.nanoTime()+java.util.concurrent.TimeUnit.SECONDS.toNanos(30);
            while(!Files.isRegularFile(receipt)&&System.nanoTime()<deadline)Thread.sleep(100);
            assertEquals("executed",Files.readString(receipt));
            String requests=Files.readString(work.resolve("fixture-lsp.rpc.log"));
            for(String method:List.of("textDocument/completion","textDocument/definition","textDocument/references","textDocument/documentSymbol","textDocument/formatting"))assertTrue(requests.contains(method),method);
            assertFalse(requests.contains("textDocument/codeAction"));assertFalse(requests.contains("textDocument/declaration"));
            edt(()->{
                var editor=editorRef.get();var c=cRef.get();var scope=c.workspaceSnapshot();var doc=c.activeDocument().orElseThrow();editor.current().area.append("!");
                assertTrue(c.languageSupport(scope,doc).isEmpty());assertFalse(c.invokeLanguageFeature(scope,doc,ch.framedev.extensions.ExtensionContext.LanguageFeature.FORMATTING));
                var field=Editor.class.getDeclaredField("extensions");field.setAccessible(true);var host=(ExtensionHost)field.get(editor);
                host.uninstallExtension(jar.getFileName().toString());
                assertFalse(editor.actions.containsKey("extension.fixture.language.test.fixture"));return null;
            });
        }finally{
            if(editorRef.get()!=null)edt(()->{editorRef.get().dispose();return null;});
            Files.writeString(settings,originalSettings);
            if(oldPython==null)System.clearProperty("frame.fixture.python");else System.setProperty("frame.fixture.python",oldPython);
            if(oldServer==null)System.clearProperty("frame.fixture.server");else System.setProperty("frame.fixture.server",oldServer);
            ch.framedev.editor.LanguageServers.awaitShutdowns();
        }
    }
    private static <T> T edt(java.util.concurrent.Callable<T> action)throws Exception{
        var task=new FutureTask<>(action);SwingUtilities.invokeAndWait(task);return task.get();
    }
    private static void respondToReview(Editor editor,String choice,Runnable change){
        var timer=new javax.swing.Timer(30,null);
        timer.addActionListener(e->{
            for(var window:editor.getOwnedWindows())if(window instanceof javax.swing.JDialog dialog&&dialog.isShowing()
                    &&dialog.getTitle().contains("Review workspace changes")){
                var pane=dialog.getContentPane().getComponent(0);
                if(pane instanceof javax.swing.JOptionPane options){
                    timer.stop();if(change!=null)change.run();options.setValue(choice);
                }
            }
        });timer.start();
    }

    @Test void actualApiTourSampleContributionsAndMigration(@TempDir Path work)throws Exception{
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless());
        String id="example.frame.tour",prefix="extension."+id+".";
        Path directory=Files.createDirectories(Yaml.HOME.resolve("extensions")),jar=directory.resolve("api-tour-example.jar");
        String artifact=System.getenv("FRAME_TOUR_JAR");
        Path candidate=artifact==null?compileExample(work,"api-tour-extension",work.resolve("tour.jar")):Path.of(artifact);
        ExtensionJarValidator.install(candidate,jar);
        var old=ch.framedev.extensions.ExtensionSetting.string("oldLabel","Old label","Default");
        var current=ch.framedev.extensions.ExtensionSetting.string("label","Tour label","Local API tour");
        ExtensionSettings.save(new ExtensionSettings.Owner(id,"Legacy",List.of(old)),Map.of("oldLabel","Preserved label"));
        Path project=Files.createDirectory(work.resolve("synthetic-project")),source=Files.writeString(project.resolve("Tour.java"),"class Tour {}\n");
        var editorRef=new java.util.concurrent.atomic.AtomicReference<Editor>();
        try{
            edt(()->{
                var editor=new Editor(new String[0]);editorRef.set(editor);editor.setVisible(true);editor.folder(project);editor.open(source);
                var field=Editor.class.getDeclaredField("extensions");field.setAccessible(true);var host=(ExtensionHost)field.get(editor);
                host.enableReviewedExtension(jar.getFileName().toString(),ExtensionHost.digest(jar),host.activeProfile());
                assertEquals("Enabled",host.extensionStatus(jar.getFileName().toString()));
                assertEquals("Preserved label",ExtensionSettings.read(id,current,1));
                assertTrue(editor.actions.get(prefix+"inspect").isEnabled());editor.actions.get(prefix+"inspect").actionPerformed(null);
                assertEquals("Tour inspected active document",editor.status.getText());
                assertTrue(editor.current().area.getHighlighter().getHighlights().length>=1);
                editor.actions.get(prefix+"tree.outline").actionPerformed(null);
                assertNotNull(findPresentation(editor,javax.swing.JTree.class,"extensionTree."+id+".outline"));
                editor.current().area.setCaretPosition(editor.current().area.getText().length());
                editor.actions.get(prefix+"snippet.note").actionPerformed(null);
                assertTrue(editor.current().area.getText().contains("// API tour note"));assertTrue(editor.current().dirty);
                assertEquals("class Tour {}\n",Files.readString(source));
                editor.actions.get(prefix+"template.note").actionPerformed(null);
                assertNull(editor.current().path);assertEquals("Tour note\n",editor.current().area.getText());assertTrue(editor.current().dirty);
                host.disableExtension(jar.getFileName().toString());assertFalse(editor.actions.containsKey(prefix+"inspect"));
                assertEquals("Tour note\n",editor.current().area.getText());assertTrue(editor.current().dirty);
                host.uninstallExtension(jar.getFileName().toString());assertFalse(Files.exists(jar));return null;
            });
        }finally{if(editorRef.get()!=null)edt(()->{editorRef.get().dispose();return null;});}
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