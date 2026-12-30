package ch.framedev.ui;

import ch.framedev.config.*;
import ch.framedev.editor.LanguageServers;
import org.eclipse.lsp4j.CompletionParams;
import org.eclipse.lsp4j.Position;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.io.TempDir;

import javax.swing.*;
import javax.tools.ToolProvider;
import java.awt.GraphicsEnvironment;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.List;
import java.util.concurrent.*;
import java.util.jar.*;

import static org.junit.jupiter.api.Assertions.*;

/** Opt-in network smoke: install the actual Python extension and complete a project symbol in an already open editor. */
@EnabledIfSystemProperty(named="frame.live.extension.activation",matches="true")
class ExtensionActivationSmokeTest {
    @TempDir static Path home;

    private static <T> T edt(Callable<T> callback) throws Exception {
        FutureTask<T> task=new FutureTask<>(callback);
        SwingUtilities.invokeAndWait(task);
        return task.get();
    }

    private static void checkProvisioningError(Editor editor,String language) throws Exception {
        String failure=edt(()->editor.notifications.history().stream().filter(n->n.error() && n.title().equals("Language server update failed: "+language)).map(Notifications.Notice::text).findFirst().orElse(null));
        assertNull(failure,()->"Actual provisioning failure: "+failure);
    }

    @Test void enablingPythonInOpenEditorInstallsAndConnectsRealServer(@TempDir Path project) throws Exception {
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless());
        var compiler=ToolProvider.getSystemJavaCompiler();
        Assumptions.assumeTrue(compiler!=null);
        String original=System.getProperty("user.home");
        try {
            System.setProperty("user.home",home.toString());
            Yaml.install();
            Path settings=Yaml.HOME.resolve("settings.yml");
            Files.writeString(settings,Files.readString(settings).replace("autoUpdateLanguageServers: true","autoUpdateLanguageServers: false"));
        } finally { System.setProperty("user.home",original); }
        Path dir=Files.createDirectories(Yaml.HOME.resolve("extensions"));
        Path classes=Files.createDirectory(home.resolve("classes"));
        Path source=Path.of("extensions/python/src/main/java/ch/framedev/extensions/python/LanguageExtension.java");
        assertTrue(Files.isRegularFile(source));
        assertEquals(0,compiler.run(null,null,null,"--release","25","-cp",System.getProperty("java.class.path"),
                "-d",classes.toString(),source.toString()));
        Path installed=dir.resolve("python.jar");
        try (var jar=new JarOutputStream(Files.newOutputStream(installed));var files=Files.walk(classes)) {
            for(Path f:files.filter(Files::isRegularFile).toList()){
                jar.putNextEntry(new JarEntry(classes.relativize(f).toString().replace('\\','/')));
                Files.copy(f,jar);jar.closeEntry();
            }
            jar.putNextEntry(new JarEntry("META-INF/services/ch.framedev.extensions.FrameExtension"));
            jar.write("ch.framedev.extensions.python.LanguageExtension".getBytes(StandardCharsets.UTF_8));jar.closeEntry();
        }
        Path phpClasses=Files.createDirectory(home.resolve("php-classes"));
        Path phpSource=Path.of("extensions/php/src/main/java/ch/framedev/extensions/php/LanguageExtension.java");
        assertEquals(0,compiler.run(null,null,null,"--release","25","-cp",System.getProperty("java.class.path"),
                "-d",phpClasses.toString(),phpSource.toString()));
        try(var jar=new JarOutputStream(Files.newOutputStream(dir.resolve("php.jar")));var files=Files.walk(phpClasses)){
            for(Path f:files.filter(Files::isRegularFile).toList()){
                jar.putNextEntry(new JarEntry(phpClasses.relativize(f).toString().replace('\\','/')));
                Files.copy(f,jar);jar.closeEntry();
            }
            jar.putNextEntry(new JarEntry("META-INF/services/ch.framedev.extensions.FrameExtension"));
            jar.write("ch.framedev.extensions.php.LanguageExtension".getBytes(StandardCharsets.UTF_8));jar.closeEntry();
        }
        var phpCommand=List.of("intelephense","--stdio");
        boolean phpWasInstalled=LanguagePacks.installed(phpCommand);
        String phpText="<?php\nfunction frameEagerPhpFunction(): string { return 'ok'; }\nframeEagerPhpF";
        Path phpFile=Files.writeString(project.resolve("main.php"),phpText);
        var command=List.of("pyright-langserver","--stdio");
        boolean wasInstalled=LanguagePacks.installed(command);
        String text="from helper import Helper\nHelper().extension_activation_";
        Files.writeString(project.resolve("helper.py"),"class Helper:\n    def extension_activation_method(self):\n        return 42\n");
        Path file=Files.writeString(project.resolve("main.py"),text);
        Editor editor=edt(()->{
            var frame=new Editor(new String[]{project.toString()});
            frame.setVisible(true);

            return frame;
        });
        try {
            // The existing editor's host is kept private; the test calls exactly the Enable action's lifecycle.
            var hostField=Editor.class.getDeclaredField("extensions");hostField.setAccessible(true);
            var host=(ExtensionHost)hostField.get(editor);
            assertFalse(edt(()->editor.languageExtensionEnabled("python")));
            assertNull(edt(()->editor.current()));
            long start=System.nanoTime();
            // PHP is prepared before opening any document. Python is deliberately
            // opened immediately after enable to exercise the cold-start race.
            edt(()->{editor.config.settings.data().put("autoUpdateLanguageServers",true);host.enableExtension("php.jar");return null;});
            long phpDeadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(420);
            while(System.nanoTime()<phpDeadline && !LanguagePacks.installed(ManagedLanguageServers.command("php",phpCommand))) {
                checkProvisioningError(editor,"php"); Thread.sleep(200);
            }
            assertTrue(LanguagePacks.installed(ManagedLanguageServers.command("php",phpCommand)),"PHP was not prepared on enable");
            assertNull(edt(()->editor.current()),"PHP provisioning required opening a file");
            edt(()->{
                host.enableExtension("python.jar");
                editor.openPath(file);
                if(!wasInstalled && ManagedLanguageServers.command("python",command).equals(command)) {
                    assertNull(editor.current().server,"Editor must wait for missing Pyright executable");
                    assertTrue(editor.toolSetupStatus.isVisible());
                }
                return null;
            });
            assertTrue(edt(()->editor.languageExtensionEnabled("python")));
            assertEquals(List.of("pyright@1.1.414"),edt(()->editor.languageServerPackages("python")));
            long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(420);
            boolean ready=false;
            while(System.nanoTime()<deadline){
                ready=LanguagePacks.installed(ManagedLanguageServers.command("python",command))&&LanguagePacks.installed(ManagedLanguageServers.command("php",phpCommand));
                if(ready)break;
                checkProvisioningError(editor,"python");
                Thread.sleep(400);
            }
            assertTrue(ready,"Missing Python/PHP servers were not installed/activated");
            if(!phpWasInstalled)assertNotEquals(phpCommand,ManagedLanguageServers.command("php",phpCommand));
            assertTrue(ServerManager.installed("python",command),"Manager does not detect resolved managed server");
            if(!wasInstalled)assertNotEquals(command,ManagedLanguageServers.command("python",command),
                    "Expected isolated managed install rather than changing global tools");
            assertNotNull(edt(()->editor.current()),"Python document must remain open through setup");
            boolean found=false;
            Throwable last=null;
            deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(75);
            while(System.nanoTime()<deadline&&!found){
                var doc=edt(()->editor.current().server);
                if(doc!=null)try {
                    var reply=doc.query(text,(svc,id)->svc.completion(new CompletionParams(id,
                            new Position(1,"Helper().extension_activation_".length())))).get(20,TimeUnit.SECONDS);
                    if(reply!=null) {
                        var choices=reply.isLeft()?reply.getLeft():reply.getRight().getItems();
                        found=choices!=null&&choices.stream().anyMatch(item->item.getLabel().contains("extension_activation_method"));
                    }
                } catch(ExecutionException|TimeoutException e){last=e;}
                if(!found)Thread.sleep(600);
            }
            assertTrue(found,"Completion did not include project method: "+last);
            assertFalse(edt(()->editor.notifications.history().stream().anyMatch(n->n.title().startsWith("Language server:")&&n.message().contains("Executable missing"))),"Cold setup must not report a premature server crash");
            System.out.printf("REAL PROFILE PYTHON ACTIVATION AND COMPLETION VERIFIED (%.1f s, server previously installed=%s)%n",
                    (System.nanoTime()-start)/1e9,wasInstalled);
            edt(()->{editor.openPath(phpFile);return null;});
            boolean phpFound=false;
            deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(75);
            while(System.nanoTime()<deadline&&!phpFound){
                var doc=edt(()->editor.current().server);
                if(doc!=null)try {
                    var result=doc.query(phpText,(svc,id)->svc.completion(new CompletionParams(id,
                            new Position(2,"frameEagerPhpF".length())))).get(20,TimeUnit.SECONDS);
                    if(result!=null){
                        var items=result.isLeft()?result.getLeft():result.getRight().getItems();
                        phpFound=items!=null&&items.stream().anyMatch(item->item.getLabel().contains("frameEagerPhpFunction"));
                    }
                }catch(ExecutionException|TimeoutException error){last=error;}
                if(!phpFound)Thread.sleep(600);
            }
            assertTrue(phpFound,"Real PHP completion not available: "+last);
            System.out.println("EAGER PHP ACTIVATION AND COMPLETION VERIFIED");
            edt(()->{host.disableExtension("php.jar");return null;});
            assertNull(edt(()->editor.current().server));
            edt(()->{editor.openPath(file);return null;});
            edt(()->{host.disableExtension("python.jar");return null;});
            assertNull(edt(()->editor.current().server));
            assertTrue(edt(()->editor.notifications.history().stream().anyMatch(n->n.title().equals("Python language support") && "Extensions".equals(n.actionLabel()))), "Missing actionable extension prompt");
        } finally {
            edt(()->{editor.dispose();return null;});
            LanguageServers.awaitShutdowns();
        }
    }
}
