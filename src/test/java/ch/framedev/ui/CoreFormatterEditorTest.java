package ch.framedev.ui;

import ch.framedev.config.Yaml;
import ch.framedev.editor.DocumentTab;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import javax.swing.*;
import java.awt.GraphicsEnvironment;
import java.nio.file.*;
import java.util.concurrent.*;

import static org.junit.jupiter.api.Assertions.*;

class CoreFormatterEditorTest {
    @TempDir static Path home;
    @BeforeAll static void configure() throws Exception {
        String previous=System.getProperty("user.home");
        try {
            System.setProperty("user.home",home.toString());
            Yaml.install();
            Path settings=Yaml.HOME.resolve("settings.yml");
            Files.writeString(settings,Files.readString(settings).replace("autoUpdateLanguageServers: true","autoUpdateLanguageServers: false")
                    .replace("languageServers: true","languageServers: false"));
        } finally {System.setProperty("user.home",previous);}
    }
    private static <T> T edt(Callable<T> action) throws Exception {
        var task=new FutureTask<T>(action);SwingUtilities.invokeAndWait(task);return task.get();
    }
    private static void await(Callable<Boolean> condition,String failure) throws Exception {
        long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(20);
        while(!edt(condition)) {if(System.nanoTime()>deadline)fail(failure);Thread.sleep(30);}
    }
    @Test void formatDocumentActionFormatsPomJsonAndYamlAndRejectsInvalidInput(@TempDir Path project) throws Exception {
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless());
        Editor editor=edt(()-> {
            var e=new Editor(new String[0]);e.folder(project);
            e.config.settings.data().put("tabSize",4);e.setVisible(true);return e;
        });
        try {
            String[][] examples={
                {"pom.xml","XML","<project xmlns=\"http://maven.apache.org/POM/4.0.0\"><!--keep--><modelVersion>4.0.0</modelVersion></project>","\n    <modelVersion>"},
                {"config.json","JSON","{\"main\":{\"enabled\":true},\"null\":null}","\n    \"main\""},
                {"config.yaml","YAML","# keep\nsettings:\n      enabled: true\n","\n    enabled: true"}
            };
            for(String[] row:examples){
                Path file=Files.writeString(project.resolve(row[0]),row[2]);
                DocumentTab tab=edt(()->{editor.open(file);var d=editor.current();assertEquals(row[1],d.language);editor.actions.get("format").actionPerformed(null);return d;});
                await(()->tab.dirty && editor.status.getText().startsWith("Formatted"),"Format Document failed for "+row[0]);
                String output=edt(tab.area::getText);
                assertTrue(output.contains(row[3]),output);
                assertEquals(row[2],Files.readString(file),"Formatter must not silently save");
                edt(()->{tab.area.undoLastAction();return null;});
                assertEquals(row[2],edt(tab.area::getText),"Format must be a single undoable action");
                edt(()->{editor.removeTab(tab);return null;});
            }
            String[][] invalid={{"invalid.json","{x:1}"},{"invalid.xml","<a><b></a>"},{"invalid.yaml","bad: [1,2"}};
            for(String[] row:invalid){
                Path file=Files.writeString(project.resolve(row[0]),row[1]);
                int prior=edt(()->editor.notifications.history().size());
                DocumentTab tab=edt(()->{editor.open(file);var d=editor.current();editor.actions.get("format").actionPerformed(null);return d;});
                await(()->editor.notifications.history().size()>prior && editor.status.getText().startsWith("Formatting failed"),"Missing invalid formatter diagnostic for "+row[0]);
                assertEquals(row[1],edt(tab.area::getText));assertFalse(edt(()->tab.dirty));
                assertEquals(row[1],Files.readString(file));
                edt(()->{editor.removeTab(tab);return null;});
            }
            System.out.println("FORMAT DOCUMENT ACTION VERIFIED: POM XML, JSON, YAML, undo and invalid input notifications");
        } finally {edt(()->{editor.dispose();return null;});}
    }
}
