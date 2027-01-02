package ch.framedev.ui;

import ch.framedev.config.Yaml;
import ch.framedev.extensions.ProjectRunner;
import org.eclipse.lsp4j.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import javax.swing.*;
import java.awt.GraphicsEnvironment;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.jar.JarFile;
import static org.junit.jupiter.api.Assertions.*;

/** Opt-in integration: jars must be built with the standalone SDK, outside the editor tree. */
class ExtensionSdkExamplesTest {
    @TempDir static Path home;
    private static String prior;
    @BeforeAll static void isolated()throws Exception{
        prior=System.getProperty("user.home");System.setProperty("user.home",home.toString());
        assertEquals(home.resolve(".framedev/editor").toAbsolutePath().normalize(),Yaml.HOME.toAbsolutePath().normalize());
        Yaml.install();var settings=Yaml.HOME.resolve("settings.yml");
        Files.writeString(settings,Files.readString(settings).replace("autoUpdateExtensions: true","autoUpdateExtensions: false")
                .replace("autoUpdateLanguageServers: true","autoUpdateLanguageServers: false"));
    }
    @AfterAll static void restore(){System.setProperty("user.home",prior);}
    private static <T>T edt(Callable<T> task)throws Exception{var f=new FutureTask<>(task);SwingUtilities.invokeAndWait(f);return f.get();}
    private static Path artifact(String key){
        String value=System.getenv(key);
        if(Boolean.parseBoolean(System.getenv("FRAME_REQUIRE_SDK_EXAMPLES"))){assertNotNull(value,key);assertTrue(Files.isRegularFile(Path.of(value)),key);}
        Assumptions.assumeTrue(value!=null&&Files.isRegularFile(Path.of(value)),"Build independent Maven example and supply "+key);
        return Path.of(value);
    }
    private static ExtensionHost host(Editor editor)throws Exception{var field=Editor.class.getDeclaredField("extensions");field.setAccessible(true);return (ExtensionHost)field.get(editor);}
    @Test void sdkJarContainsPublicContractOnlyAndExampleJarsDoNotBundleSdk()throws Exception{
        Path sdk=artifact("FRAME_SDK_API_JAR");
        try(var jar=new JarFile(sdk.toFile())){
            var classes=jar.stream().map(java.util.zip.ZipEntry::getName).filter(n->n.endsWith(".class")).toList();
            assertTrue(classes.size()>8);assertTrue(classes.stream().allMatch(n->n.startsWith("ch/framedev/extensions/")));
            assertNotNull(jar.getJarEntry("ch/framedev/extensions/ExtensionSettingsSchema.class"));
            assertNotNull(jar.getJarEntry("META-INF/frame-editor/LICENSE.txt"));
        }
        for(var path:List.of(artifact("FRAME_SDK_STARTER_JAR"),artifact("FRAME_SDK_WORKBENCH_JAR"))){
            try(var jar=new JarFile(path.toFile())){assertTrue(jar.stream().noneMatch(e->e.getName().startsWith("ch/framedev/extensions/")));
                assertNotNull(jar.getJarEntry(ExtensionMetadata.RESOURCE));
                assertNotNull(jar.getJarEntry("META-INF/services/ch.framedev.extensions.FrameExtension"));}
            ExtensionMetadata.requireCompatible(path);
        }
    }
    @Test void actualPackagedStarterAndWorkbenchRunInHost(@TempDir Path project)throws Exception{
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless());
        Path starter=artifact("FRAME_SDK_STARTER_JAR"),workbench=artifact("FRAME_SDK_WORKBENCH_JAR");
        Path source=Files.writeString(project.resolve("demo.sdknotes"),"note hello  \nre");
        Path directory=Files.createDirectories(Yaml.HOME.resolve("extensions"));
        Path startJar=Files.copy(starter,directory.resolve("sdk-starter.jar")),notesJar=Files.copy(workbench,directory.resolve("sdk-workbench.jar"));
        Editor editor=edt(()->{var instance=new Editor(new String[0]);instance.setVisible(true);return instance;});
        try{
            edt(()->{
                var host=host(editor);
                host.enableReviewedExtension(startJar.getFileName().toString(),ExtensionHost.digest(startJar),host.activeProfile());
                host.enableReviewedExtension(notesJar.getFileName().toString(),ExtensionHost.digest(notesJar),host.activeProfile());
                assertEquals("Enabled",host.extensionStatus("sdk-starter.jar"));assertEquals("Enabled",host.extensionStatus("sdk-workbench.jar"));
                assertTrue(new CommandPalette(editor).commands().stream().anyMatch(c->c.id().equals("extension.example.frame.starter.hello")));
                editor.actions.get("extension.example.frame.starter.hello").actionPerformed(null);assertEquals("Hello from the Frame extension starter!",editor.status.getText());
                editor.folder(project);editor.open(source);assertEquals("SDKNotes",editor.current().language);
                assertNotNull(editor.current().server);
                editor.actions.get("extension.example.frame.notes.panel").actionPerformed(null);
                assertNotNull(ExtensionSettingsTest.find(editor,JLabel.class,l->l.getText().startsWith("Workspace events:")));
                editor.actions.get("extension.example.frame.notes.settings").actionPerformed(null);assertEquals("SDK Notes label limit: 80",editor.status.getText());
                assertEquals(1,editor.formatters("sdknotes").size());assertEquals(1,editor.extensionRunners("sdknotes").size());
                return null;
            });
            var completion=edt(()->editor.current().server.query(editor.current().area.getText(),
                    (service,id)->service.completion(new CompletionParams(id,new Position(1,2))))).get(30,TimeUnit.SECONDS);
            assertNotNull(completion);var items=completion.isLeft()?completion.getLeft():completion.getRight().getItems();
            assertEquals(List.of("review"),items.stream().map(CompletionItem::getLabel).toList());
            edt(()->{
                editor.actions.get("extension.example.frame.notes.language").actionPerformed(null);
                assertTrue(editor.status.getText().contains("COMPLETION"),editor.status.getText());
                editor.actions.get("format").actionPerformed(null);return null;
            });
            long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(15);
            while(!edt(()->editor.current().area.getText().equals("note hello\nre"))&&System.nanoTime()<deadline)Thread.sleep(50);
            edt(()->{
                assertEquals("note hello\nre",editor.current().area.getText());assertTrue(editor.current().dirty);
                assertEquals("note hello  \nre",Files.readString(source));
                editor.current().area.setText("note hello\nreview later\n");assertTrue(editor.save(editor.current(),false));
                assertTrue(editor.projectRunners.start(ProjectRunner.Mode.RUN,editor.current()));return null;
            });
            deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(25);
            while(!edt(()->editor.projectRunners.diagnosticState().startsWith("Finished successfully"))&&System.nanoTime()<deadline)Thread.sleep(100);
            edt(()->{
                assertTrue(editor.projectRunners.diagnosticState().startsWith("Finished successfully"),editor.projectRunners.diagnosticState());
                var host=host(editor);host.disableExtension("sdk-workbench.jar");
                assertTrue(editor.formatters("sdknotes").isEmpty());assertTrue(editor.extensionRunners("sdknotes").isEmpty());
                assertFalse(editor.actions.containsKey("extension.example.frame.notes.panel"));assertTrue(editor.actions.containsKey("extension.example.frame.starter.hello"));
                host.uninstallExtension("sdk-workbench.jar");host.uninstallExtension("sdk-starter.jar");return null;
            });
        }finally{edt(()->{editor.dispose();return null;});}
    }
}