package ch.framedev.ui;

import ch.framedev.config.Yaml;
import ch.framedev.editor.TextFileIO;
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

class AssistantRefreshGuiTest {
    @TempDir static Path home;
    @BeforeAll static void setup()throws Exception{
        String old=System.getProperty("user.home");
        try{System.setProperty("user.home",home.toString());Yaml.install();}
        finally{System.setProperty("user.home",old);}
    }
    static <T>T edt(Callable<T> work)throws Exception{
        var task=new FutureTask<>(work);SwingUtilities.invokeAndWait(task);return task.get();
    }
    @Test void realExtensionMultiFileApplyReloadsSameOpenTabsAndProtectsConflicts(@TempDir Path project)throws Exception{
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless());
        Path a=Files.writeString(project.resolve("A.java"),"class A {\n  int a=1;\n}\n").toRealPath();
        Path b=Files.writeString(project.resolve("B.java"),"class B {\n  int b=1;\n}\n").toRealPath();
        Path directory=Files.createDirectories(Yaml.HOME.resolve("extensions"));
        Path source=Files.writeString(project.resolve("ApplyPlugin.java"),"""
                package fixture;
                import ch.framedev.extensions.*;
                import ch.framedev.assistant.ProjectEditSession;
                import java.nio.file.*;
                import java.util.*;
                public class ApplyPlugin implements FrameExtension {
                    public String id(){return "assistant-refresh-test";}
                    public String name(){return "Assistant refresh fixture";}
                    public void activate(ExtensionContext c){
                        c.registerCommand("apply","Apply reviewed files",()->{
                            try(var s=ProjectEditSession.create(c.projectFolder(),List.of(Path.of("A.java"),Path.of("B.java")))){
                                s.stageText(Path.of("A.java"),"class A {\\n  int a=42;\\n}\\n");
                                s.stageText(Path.of("B.java"),"class B {\\n  int b=43;\\n}\\n");
                                var review=s.review();var selected=List.of(Path.of("A.java"),Path.of("B.java"));
                                s.applySelected(review,selected,c.dirtyDocumentPaths());
                                var expected=new LinkedHashMap<Path,String>();review.changes().forEach(change->expected.put(change.relativePath(),change.after()));
                                var refresh=c.refreshAppliedFiles(c.projectFolder(),expected);
                                if(refresh.refreshed()!=2||!refresh.skipped().isEmpty())throw new AssertionError("Refresh result "+refresh);
                                c.writeSetting("result","success");
                            }catch(Exception ex){throw new RuntimeException(ex);}
                        });
                    }
                }
                """);
        Path classes=Files.createDirectory(project.resolve("classes"));
        assertEquals(0,ToolProvider.getSystemJavaCompiler().run(null,null,null,"--release","25","-cp",System.getProperty("java.class.path"),"-d",classes.toString(),source.toString()));
        Path jar=directory.resolve("assistant-refresh-fixture.jar");
        try(var zip=new JarOutputStream(Files.newOutputStream(jar))){
            zip.putNextEntry(new JarEntry("fixture/ApplyPlugin.class"));Files.copy(classes.resolve("fixture/ApplyPlugin.class"),zip);zip.closeEntry();
            zip.putNextEntry(new JarEntry("META-INF/services/ch.framedev.extensions.FrameExtension"));zip.write("fixture.ApplyPlugin".getBytes(java.nio.charset.StandardCharsets.UTF_8));zip.closeEntry();
        }
        edt(()->{
            var editor=new Editor(new String[]{project.toString()});
            try{
                editor.setVisible(true);editor.open(a);var first=editor.current();first.area.select(12,17);
                int start=first.area.getSelectionStart(),end=first.area.getSelectionEnd();
                editor.open(b);var second=editor.current();int oldRevision=first.revision;
                var field=Editor.class.getDeclaredField("extensions");field.setAccessible(true);
                var host=(ExtensionHost)field.get(editor);host.enableExtension(jar.getFileName().toString());
                editor.actions.get("extension.assistant-refresh-test.apply").actionPerformed(null);
                assertSame(second,editor.current());
                assertEquals(Files.readString(a),first.area.getText());assertEquals(Files.readString(b),second.area.getText());
                assertTrue(first.area.getText().contains("42"));assertTrue(second.area.getText().contains("43"));
                assertFalse(first.dirty);assertFalse(second.dirty);assertFalse(first.externallyModified());assertFalse(second.externallyModified());
                assertEquals(TextFileIO.sha256(a),first.savedFingerprint());assertEquals(TextFileIO.sha256(b),second.savedFingerprint());
                assertEquals(start,first.area.getSelectionStart());assertEquals(end,first.area.getSelectionEnd());
                assertTrue(first.revision>oldRevision);assertFalse(first.area.canUndo());assertFalse(second.area.canUndo());
                assertTrue(editor.documents.containsValue(first)&&editor.documents.containsValue(second));

                // Simulate a dirty edit and independently changed disk after a successful transaction.
                first.area.append("// unsaved");
                String unsaved=first.area.getText(),prior=second.area.getText();
                String acceptedA=Files.readString(a),acceptedB=Files.readString(b);
                Files.writeString(b,"class B { /* independent change */ }");
                var conflict=editor.refreshAppliedFiles(project,Map.of(Path.of("A.java"),acceptedA,Path.of("B.java"),acceptedB));
                assertEquals(0,conflict.refreshed());assertEquals(Set.of(Path.of("A.java"),Path.of("B.java")),Set.copyOf(conflict.skipped()));
                assertEquals(unsaved,first.area.getText());assertTrue(first.dirty);assertEquals(prior,second.area.getText());assertFalse(second.dirty);
                assertTrue(second.externallyModified());assertTrue(Files.readString(b).contains("independent change"));
            }finally{editor.dispose();}
            return null;
        });
    }
}
