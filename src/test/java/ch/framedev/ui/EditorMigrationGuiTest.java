package ch.framedev.ui;

import ch.framedev.config.Yaml;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import javax.swing.*;
import java.awt.GraphicsEnvironment;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import static org.junit.jupiter.api.Assertions.*;

class EditorMigrationGuiTest {
    @TempDir static Path home;
    @BeforeAll static void config()throws Exception{
        String old=System.getProperty("user.home");
        try{System.setProperty("user.home",home.toString());Yaml.install();Path settings=Yaml.HOME.resolve("settings.yml");
            Files.writeString(settings,Files.readString(settings).replace("autoUpdateLanguageServers: true","autoUpdateLanguageServers: false").replace("languageServers: true","languageServers: false"));
        }finally{System.setProperty("user.home",old);}
    }
    @Test void olderLayoutRestoresHelpAndNewActionsWithoutOverwritingCustomShortcuts()throws Exception{
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless());
        var file=Yaml.HOME.resolve("layout.yml");var keysFile=Yaml.HOME.resolve("keybindings.yml");var layout=Yaml.read(file);var keys=Yaml.read(keysFile);
        var nav=List.of("workspaceSymbols","recentLocations","focusBreadcrumbs");
        var win=List.of("pinTab","nextTab","previousTab","moveTabLeft","moveTabRight","focusOtherGroup","moveOtherGroup");
        var javaCommands=List.of("parameterInfo","javaSymbolDocumentation","organizeJavaImports","inspectJavaProject");
        var menus=layout.group("menus");menus.data().remove("Help");
        for(var entry:Map.of("Navigate",nav,"Window",win,"Code",javaCommands).entrySet()){
            var items=new ArrayList<>(menus.list(entry.getKey()));items.removeAll(entry.getValue());menus.data().put(entry.getKey(),items);
            for(String id:entry.getValue())keys.data().remove(id);
        }
        layout.data().put("workbenchVersion",3);layout.data().remove("workbenchCustomized");
        keys.data().put("save","ctrl alt O");keys.data().put("find","ctrl shift I");layout.save(file);keys.save(keysFile);
        String original=Files.readString(file),originalKeys=Files.readString(keysFile);
        var editor=edt(()->{var e=new Editor(new String[0]);e.setSize(1700,850);e.setVisible(true);return e;});
        try{
            edt(()->{
                var actual=editor.config.layout.group("menus");
                assertEquals(List.of("checkUpdates","whatsNew"),actual.list("Help"));
                var help=findMenu(editor.getJMenuBar(),"Help");
                assertNotNull(help);assertEquals(editor.actions.get("checkUpdates"),help.getItem(0).getAction());assertEquals(editor.actions.get("whatsNew"),help.getItem(1).getAction());
                assertTrue(actual.list("Navigate").containsAll(nav));assertTrue(actual.list("Window").containsAll(win));
                assertTrue(actual.list("Code").containsAll(javaCommands));
                assertEquals("ctrl shift I",editor.config.keys.str("find"));
                assertFalse(editor.config.keys.data().containsKey("parameterInfo"));
                assertEquals("ctrl alt I",editor.config.keys.str("organizeJavaImports"));
                assertEquals("ctrl alt O",editor.config.keys.str("save"));
                assertFalse(editor.config.keys.data().containsKey("workspaceSymbols"));assertTrue(editor.config.keys.data().containsKey("recentLocations"));
                return null;
            });
            assertEquals(original,Files.readString(file));assertEquals(originalKeys,Files.readString(keysFile));
            // Customized menu titles and existing entries survive even when Help actions are incomplete.
            layout.data().put("workbenchCustomized",true);menus.data().put("Support",List.of("settings","checkUpdates"));
            layout.save(file);
            edt(()->{editor.reload();var actual=editor.config.layout.group("menus");
                assertFalse(actual.data().containsKey("Help"));
                assertFalse(actual.list("Code").contains("organizeJavaImports"));
                assertEquals(List.of("settings","checkUpdates","whatsNew"),actual.list("Support"));
                var support=findMenu(editor.getJMenuBar(),"Support");assertNotNull(support);
                assertEquals(editor.actions.get("whatsNew"),support.getItem(2).getAction());
                assertFalse(editor.config.keys.data().containsKey("workspaceSymbols"));return null;});
        }finally{edt(()->{editor.dispose();return null;});}
    }
    private static JMenu findMenu(JMenuBar bar,String text){for(int i=0;i<bar.getMenuCount();i++){JMenu item=bar.getMenu(i);if(item!=null&&text.equals(item.getText()))return item;}return null;}
    private static <T>T edt(Callable<T> c)throws Exception{var f=new FutureTask<>(c);SwingUtilities.invokeAndWait(f);return f.get();}
}
