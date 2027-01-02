package ch.framedev.ui;

import ch.framedev.config.Platform;
import ch.framedev.config.Yaml;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import javax.swing.*;
import java.awt.GraphicsEnvironment;
import java.awt.event.ActionEvent;
import java.nio.file.*;
import java.util.concurrent.Callable;
import java.util.concurrent.FutureTask;
import static org.junit.jupiter.api.Assertions.*;

class LegacySavePreferenceTest {
    @TempDir static Path home;
    static String original;
    @BeforeAll static void setup()throws Exception{
        original=System.getProperty("user.home");
        System.setProperty("user.home",home.toString());
        assertEquals(home.resolve(".framedev/editor").toAbsolutePath().normalize(),Yaml.HOME.toAbsolutePath().normalize());
        Yaml.install();
    }
    @AfterAll static void restore(){System.setProperty("user.home",original);}
    private static <T>T edt(Callable<T> call)throws Exception{var task=new FutureTask<>(call);SwingUtilities.invokeAndWait(task);return task.get();}

    @ParameterizedTest
    @ValueSource(strings={"missing","null","'true'","'not-a-boolean'","false","true"})
    void oldOrInvalidOptionalBooleanNeverBreaksRealSave(String value,@TempDir Path project)throws Exception{
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless());
        String defaultSettings;
        try(var in=Yaml.openResource("settings.yml")){defaultSettings=new String(in.readAllBytes(),java.nio.charset.StandardCharsets.UTF_8);}
        String legacy=defaultSettings.replace("javaOrganizeImportsOnSave: false",
                value.equals("missing")?"# Legacy profile predates organize imports":"javaOrganizeImportsOnSave: "+value)
                .replace("languageServers: true","languageServers: false")
                .replace("autoUpdateLanguageServers: true","autoUpdateLanguageServers: false")
                .replace("autoUpdateExtensions: true","autoUpdateExtensions: false")
                .replace("restoreSession: true","restoreSession: false");
        Path settings=Yaml.HOME.resolve("settings.yml");Files.writeString(settings,legacy);
        Path file=Files.writeString(project.resolve("pom.xml"),"<project/>");
        Editor editor=edt(()->{var e=new Editor(new String[0]);e.folder(project);e.open(file);return e;});
        try{
            edt(()->{
                var tab=editor.current();tab.area.setText("<project><!-- edited --></project>");assertTrue(tab.dirty);
                var key=Platform.shortcut(editor.config.keys.str("save"));
                var actionKey=tab.area.getInputMap().get(key);
                assertEquals("editor.save",actionKey);
                assertSame(editor.actions.get("save"),tab.area.getActionMap().get(actionKey));
                assertDoesNotThrow(()->tab.area.getActionMap().get(actionKey).actionPerformed(
                        new ActionEvent(tab.area,ActionEvent.ACTION_PERFORMED,key.toString())));
                assertFalse(tab.dirty);
                assertEquals(value.equals("true"),editor.config.settings.flag("javaOrganizeImportsOnSave"));
                // The preferences dialog must render the migrated version as well.
                var preferences=new SettingsDialog(editor);preferences.dispose();
                return null;
            });
            assertEquals("<project><!-- edited --></project>",Files.readString(file));
            assertEquals(legacy,Files.readString(settings),"Loading old config or saving a document must not rewrite user YAML");
        }finally{edt(()->{editor.dispose();return null;});}
    }
}
