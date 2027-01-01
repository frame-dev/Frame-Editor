package ch.framedev.ui;

import ch.framedev.config.Yaml;
import ch.framedev.editor.DocumentTab;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import javax.swing.*;
import java.awt.GraphicsEnvironment;
import java.nio.file.*;
import java.util.List;
import java.util.ArrayList;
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
    // The shared status label is transient: caret and workspace callbacks may
    // replace it between polls. Observe the actual format completion event as
    // well as the dirty buffer and exact content, not a persistent label.
    private static final class FormatObservation implements AutoCloseable {
        private final Editor editor;
        private final List<String> messages = new ArrayList<>();
        private final java.beans.PropertyChangeListener listener;
        FormatObservation(Editor editor, boolean refreshAfterResult) throws Exception {
            this.editor = editor;
            listener = event -> {
                String message = String.valueOf(event.getNewValue());
                messages.add(message);
                if (refreshAfterResult && message.startsWith("Formatted"))
                    SwingUtilities.invokeLater(editor::status);
            };
            edt(() -> { editor.status.addPropertyChangeListener("text", listener); return null; });
        }
        boolean saw(String prefix) { return messages.stream().anyMatch(message -> message.startsWith(prefix)); }
        String details() throws Exception { return edt(() -> messages.toString()); }
        @Override public void close() throws Exception {
            edt(() -> { editor.status.removePropertyChangeListener("text", listener); return null; });
        }
    }
    @Test void yamlIndentMigratesAndUsesSpacesForRealTabAndAutoIndent(@TempDir Path project) throws Exception {
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless());
        Path settings=Yaml.HOME.resolve("settings.yml");
        var prefs=Yaml.read(settings);
        prefs.data().remove("yamlTabSize");
        prefs.data().put("tabSize",4);
        prefs.data().put("spaces",false);
        prefs.save(settings);
        Editor editor=edt(()->{var e=new Editor(new String[0]);e.folder(project);return e;});
        try {
            assertEquals(2,edt(()->editor.config.settings.number("yamlTabSize",1,9)));
            for(String suffix:List.of("yaml","yml")){
                Path file=Files.writeString(project.resolve("config."+suffix),"root:\n  existing: true\n");
                edt(()->{
                    editor.open(file);var d=editor.current();var area=d.area;
                    assertEquals("YAML",d.language);assertEquals(2,area.getTabSize());assertTrue(area.getTabsEmulated());
                    area.setCaretPosition(area.getDocument().getLength());
                    press(area,java.awt.event.KeyEvent.VK_TAB);
                    assertTrue(area.getText().endsWith("\n  "),area.getText());
                    area.replaceSelection("new: true");
                    press(area,java.awt.event.KeyEvent.VK_ENTER);
                    assertTrue(area.getText().endsWith("\n  new: true\n  "),area.getText());
                    assertFalse(area.getText().contains("\t"),area.getText());
                    editor.removeTab(d);return null;
                });
            }
            Path txt=Files.writeString(project.resolve("notes.txt"),"text");
            edt(()->{editor.open(txt);assertEquals(4,editor.current().area.getTabSize());assertFalse(editor.current().area.getTabsEmulated());return null;});
        } finally {edt(()->{editor.dispose();return null;});}
    }
    @Test void statusPickerPersistsLanguageWidthsAppliesOpenTabsAndFormats(@TempDir Path project) throws Exception {
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless());
        Path settings=Yaml.HOME.resolve("settings.yml");var prefs=Yaml.read(settings);
        for(String key:List.of("yamlTabSize","xmlTabSize","xmlSpaces")) prefs.data().remove(key);
        prefs.data().put("tabSize",4);prefs.data().put("spaces",false);prefs.data().put("javaTabSize",4);prefs.save(settings);
        Editor editor=edt(()->{var e=new Editor(new String[0]);e.folder(project);e.setVisible(true);return e;});
        try {
            Path y1=Files.writeString(project.resolve("one.yaml"),"root:\n    nested:\n        enabled: true\n");
            Path y2=Files.writeString(project.resolve("two.yml"),"root: true\n");
            Path xml=Files.writeString(project.resolve("pom.xml"),"<project><modelVersion>4.0.0</modelVersion></project>");
            Path java=Files.writeString(project.resolve("Main.java"),"class Main {}");
            Path text=Files.writeString(project.resolve("notes.txt"),"text");
            DocumentTab one=edt(()->{editor.open(y1);assertEquals("Spaces: 2",editor.indentation.getText());return editor.current();});
            DocumentTab two=edt(()->{editor.open(y2);chooseWidth(editor,"7 spaces");assertEquals("Spaces: 7",editor.indentation.getText());assertTrue(editor.current().area.getTabsEmulated());assertEquals(7,one.area.getTabSize());chooseWidth(editor,"1 space");assertEquals("Spaces: 1",editor.indentation.getText());
                assertEquals(1,one.area.getTabSize());assertEquals(1,editor.current().area.getTabSize());return editor.current();});
            try (var result = new FormatObservation(editor,false)) {
                edt(()->{editor.select(one);editor.actions.get("format").actionPerformed(null);return null;});
                await(()->one.dirty&&result.saw("Formatted"),"One-space YAML format failed");
            }
            String formattedYaml=edt(one.area::getText); assertTrue(formattedYaml.contains("\n nested:\n  enabled: true"),formattedYaml);
            edt(()->{editor.open(xml);assertEquals("Spaces: 2",editor.indentation.getText());chooseWidth(editor,"8 columns");assertEquals("Tabs: 8",editor.indentation.getText());assertFalse(editor.current().area.getTabsEmulated());chooseWidth(editor,"3 spaces");assertEquals("Spaces: 3",editor.indentation.getText());return null;});
            DocumentTab xmlTab=edt(editor::current);
            try (var result = new FormatObservation(editor,false)) {
                edt(()->{editor.actions.get("format").actionPerformed(null);return null;});
                await(()->xmlTab.dirty&&result.saw("Formatted"),"Three-space XML format failed");
            }
            assertTrue(edt(xmlTab.area::getText).contains("\n   <modelVersion>"));
            edt(()->{editor.open(java);assertEquals("Spaces: 4",editor.indentation.getText());editor.open(text);assertEquals("Tabs: 4",editor.indentation.getText());
                chooseWidth(editor,"2 spaces");assertEquals("Spaces: 2",editor.indentation.getText());assertEquals(1,two.area.getTabSize());return null;});
            var persisted=Yaml.read(settings);
            assertEquals(1,persisted.number("yamlTabSize",1,9));assertEquals(3,persisted.number("xmlTabSize",1,16));
            assertEquals(2,persisted.number("tabSize",1,16));assertTrue(persisted.flag("spaces"));assertEquals(4,persisted.number("javaTabSize",1,16));
        } finally {
            edt(()->{editor.dispose();return null;});
            // Independent tests verify bundled defaults, not prior user choices.
            prefs.data().put("yamlTabSize",2);prefs.data().put("xmlTabSize",2);prefs.data().put("xmlSpaces",true);prefs.save(settings);
        }
    }
    private static void chooseWidth(Editor editor,String label) {
        editor.indentation.doClick();
        var path=MenuSelectionManager.defaultManager().getSelectedPath();
        assertTrue(path.length>0,"Indentation popup did not open");
        var menu=(JPopupMenu)path[0].getComponent();
        for(var component:menu.getComponents())if(component instanceof JMenu sub){
            for(var nested:sub.getMenuComponents())if(nested instanceof JMenuItem item&&label.equals(item.getText())){item.doClick();menu.setVisible(false);return;}
        }
        for(var component:menu.getComponents())if(component instanceof JMenuItem item&&label.equals(item.getText())){
            item.doClick();menu.setVisible(false);return;
        }
        fail("Missing indentation option "+label);
    }
    private static void press(JComponent area,int key) {
        var binding=area.getInputMap().get(KeyStroke.getKeyStroke(key,0));
        assertNotNull(binding);
        var action=area.getActionMap().get(binding);assertNotNull(action);
        action.actionPerformed(new java.awt.event.ActionEvent(area,java.awt.event.ActionEvent.ACTION_PERFORMED,""));
    }
    @Test void formatDocumentActionFormatsPomJsonAndYamlAndRejectsInvalidInput(@TempDir Path project) throws Exception {
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless());
        Editor editor=edt(()-> {
            var e=new Editor(new String[0]);e.folder(project);
            e.config.settings.data().put("tabSize",4);e.setVisible(true);return e;
        });
        try {
            String[][] examples={
                {"pom.xml","XML","<project xmlns=\"http://maven.apache.org/POM/4.0.0\"><!--keep--><modelVersion>4.0.0</modelVersion></project>","\n  <modelVersion>"},
                {"config.json","JSON","{\"main\":{\"enabled\":true},\"null\":null}","\n    \"main\""},
                {"config.yaml","YAML","# keep\nsettings:\n      enabled: true\n","\n  enabled: true"}
            };
            for(String[] row:examples){
                Path file=Files.writeString(project.resolve(row[0]),row[2]);
                DocumentTab tab=edt(()->{editor.open(file);var d=editor.current();assertEquals(row[1],d.language);return d;});
                try (var result = new FormatObservation(editor,true)) {
                    edt(()->{editor.actions.get("format").actionPerformed(null);return null;});
                    try { await(()->tab.dirty && result.saw("Formatted"),"Format Document failed for "+row[0]); }
                    catch (AssertionError failure) { throw new AssertionError(failure.getMessage()+"; observed status: "+result.details()+"; buffer: "+edt(tab.area::getText),failure); }
                }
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
                DocumentTab tab=edt(()->{editor.open(file);return editor.current();});
                try (var result = new FormatObservation(editor,false)) {
                    edt(()->{editor.actions.get("format").actionPerformed(null);return null;});
                    await(()->editor.notifications.history().size()>prior && result.saw("Formatting failed"),"Missing invalid formatter diagnostic for "+row[0]);
                }
                assertEquals(row[1],edt(tab.area::getText));assertFalse(edt(()->tab.dirty));
                assertEquals(row[1],Files.readString(file));
                edt(()->{editor.removeTab(tab);return null;});
            }
            System.out.println("FORMAT DOCUMENT ACTION VERIFIED: POM XML, JSON, YAML, undo and invalid input notifications");
        } finally {edt(()->{editor.dispose();return null;});}
    }
}
