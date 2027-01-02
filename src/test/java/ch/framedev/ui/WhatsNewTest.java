package ch.framedev.ui;

import ch.framedev.config.Yaml;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import javax.swing.*;
import javax.swing.text.StyleConstants;
import java.awt.*;
import java.nio.file.*;
import java.util.concurrent.*;
import static org.junit.jupiter.api.Assertions.*;

class WhatsNewTest {
    static <T>T edt(Callable<T> action)throws Exception{var future=new FutureTask<>(action);SwingUtilities.invokeAndWait(future);return future.get(15,TimeUnit.SECONDS);}
    static <T extends Component>T find(Container p,Class<T> type,String name){
        for(Component c:p.getComponents()){
            if(type.isInstance(c)&&name.equals(c.getName()))return type.cast(c);
            if(c instanceof Container child){var result=find(child,type,name);if(result!=null)return result;}
        }return null;
    }
    @Test void manualReleaseNotesActionRendersBundledChangelogInDarkAndLight(@TempDir Path root)throws Exception{
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless());
        String old=System.getProperty("user.home");try{System.setProperty("user.home",root.resolve("home").toString());
            Path actual=Yaml.HOME.toAbsolutePath().normalize();
            String startup=System.getProperty("frame.test.home");
            boolean owned=actual.startsWith(root.resolve("home").toAbsolutePath().normalize())||
                    (startup!=null&&actual.equals(Path.of(startup).toAbsolutePath().normalize().resolve(".framedev/editor")));
            assertTrue(owned,"What's New must use a test-owned profile before installing or writing preferences");
            Yaml.install();
            var prefs=Yaml.read(Yaml.HOME.resolve("settings.yml"));prefs.data().put("autoUpdateLanguageServers",false);prefs.data().put("languageServers",false);prefs.save(Yaml.HOME.resolve("settings.yml"));
        }finally{System.setProperty("user.home",old);}
        Editor editor=edt(()->new Editor(new String[0]));
        try{
            edt(()->{editor.setSize(950,680);editor.setVisible(true);return null;});
            for(String themeName:java.util.List.of("Shades of Purple","Light")){
                edt(()->{var theme=editor.config.themes.get(themeName);assertNotNull(theme);editor.config.theme=theme;editor.apply(theme);return null;});
                edt(()->{
                    var failure=new java.util.concurrent.atomic.AtomicReference<Throwable>();
                    var timer=new Timer(25,null);timer.addActionListener(event->{
                        for(Window w:Window.getWindows())if(w instanceof JDialog dialog&&dialog.isShowing()&&dialog.getTitle().equals("What's New")){
                            timer.stop();
                            try{
                                var body=find(dialog,JTextPane.class,"releaseNotesMarkdown");assertNotNull(body);assertTrue(body.isShowing());assertFalse(body.isEditable());
                                String notes=body.getDocument().getText(0,body.getDocument().getLength());
                                String heading=ExtensionMetadata.frameVersion().equals("1.0.6")?"Quality and performance":"Editor and workbench";assertTrue(notes.contains(heading),notes);assertFalse(notes.contains("### "+heading));
                                assertTrue(notes.contains(ExtensionMetadata.frameVersion().equals("1.0.6")?"portable workbench profile":"project-wide text search/replace"),notes);assertFalse(notes.contains("emergency recovery snapshots"),"Historical notes must not be displayed for the current version");
                                assertTrue(StyleConstants.isBold(body.getStyledDocument().getCharacterElement(notes.indexOf(heading)).getAttributes()));
                                var version=find(dialog,JLabel.class,"releaseNotesVersion");assertNotNull(version);assertTrue(version.getText().contains(ExtensionMetadata.frameVersion()),version.getText());
                                var scroll=find(dialog,JScrollPane.class,"releaseNotesScroll");assertNotNull(scroll);assertTrue(body.getScrollableTracksViewportWidth());
                                body.select(notes.indexOf(heading),notes.indexOf(heading)+6);assertEquals(heading.substring(0,6),body.getSelectedText());
                                assertFalse(body.getEditorKit() instanceof javax.swing.text.html.HTMLEditorKit);
                                assertEquals(editor.config.theme.color("foreground"),body.getForeground());
                            }catch(Throwable ex){failure.set(ex);}finally{dialog.dispose();}
                            return;
                        }
                    });
                    var watchdog=new Timer(5000,event->{failure.set(new AssertionError("What's New dialog timeout"));for(Window w:Window.getWindows())if(w instanceof JDialog d&&d.isShowing()&&d.getTitle().equals("What's New"))d.dispose();});watchdog.setRepeats(false);
                    timer.start();watchdog.start();editor.actions.get("whatsNew").actionPerformed(null);timer.stop();watchdog.stop();
                    if(failure.get()!=null)throw new AssertionError(failure.get());return null;
                });
            }
            var version=ch.framedev.update.AppUpdater.current();assertNotNull(version);
            var props=new java.util.Properties();props.setProperty("notes.v"+version,"## Installed fixture build\n\n- This is the exact installed version's note.");
            props.setProperty("notes.v0.0.0-build.1","Unrelated historical note");
            try(var out=Files.newOutputStream(Yaml.HOME.resolve("updates.properties"))){props.store(out,"fixture only");}
            edt(()->{
                var failure=new java.util.concurrent.atomic.AtomicReference<Throwable>();
                var timer=new Timer(25,null);timer.addActionListener(event->{
                    for(Window w:Window.getWindows())if(w instanceof JDialog dialog&&dialog.isShowing()&&dialog.getTitle().equals("What's New")){
                        timer.stop();try{
                            var body=find(dialog,JTextPane.class,"releaseNotesMarkdown");String text=body.getDocument().getText(0,body.getDocument().getLength());
                            assertTrue(text.contains("Installed fixture build"));assertTrue(text.contains("exact installed version"));assertFalse(text.contains("Unrelated historical note"));
                            assertTrue(find(dialog,JLabel.class,"releaseNotesVersion").getText().contains(version.toString()));
                        }catch(Throwable ex){failure.set(ex);}finally{dialog.dispose();}return;
                    }
                });
                var watchdog=new Timer(5000,event->{failure.set(new AssertionError("Installed fixture notes dialog timeout"));for(Window w:Window.getWindows())if(w instanceof JDialog d&&d.isShowing()&&d.getTitle().equals("What's New"))d.dispose();});watchdog.setRepeats(false);
                timer.start();watchdog.start();editor.actions.get("whatsNew").actionPerformed(null);timer.stop();watchdog.stop();
                if(failure.get()!=null)throw new AssertionError(failure.get());return null;
            });
            edt(()->{
                var panel=UpdateUi.releaseNotesPanel(editor,"fixture","## Heading\n\n- **Bold**\n- *Italic*\n\n```java\nint n = 1;\n```\n\n![remote](https://example.invalid/image)\n\n"+("A paragraph.\n\n".repeat(1800))+"Last release item");
                var body=find(panel,JTextPane.class,"releaseNotesMarkdown");String text=body.getDocument().getText(0,body.getDocument().getLength());
                assertTrue(text.contains("Heading"));assertTrue(text.contains("Last release item"),"Document must not be truncated at toast limit");
                assertFalse(text.contains("https://example.invalid"));assertFalse(text.contains("```"));
                int code=text.indexOf("int n = 1;");assertTrue(code>=0);
                assertEquals(Boolean.TRUE,body.getStyledDocument().getParagraphElement(code).getAttributes().getAttribute(RichCodeBlock.BLOCK));return null;
            });
        }finally{edt(()->{editor.dispose();return null;});}
    }
    @Test void bundledNotesMatchExactBuildAndDoNotShowAnotherVersion(){
        var dev=ch.framedev.update.AppUpdater.Version.parse("1.0.5-build.0");var published=ch.framedev.update.AppUpdater.Version.parse("1.0.4-build.27");
        String changelog="# Changelog\n\n## Current development build (1.0.5)\n\nDevelopment only\n\n### Details\n\nMore changes\n\n## Frame Editor 1.0.4 (Build 27)\n\nPublished notes\n\n## Frame Editor 1.0.4 (Build 26)\n\nOlder notes\n";
        assertEquals("Published notes",UpdateUi.notesForVersion(changelog,published));
        assertTrue(UpdateUi.notesForVersion(changelog,dev).contains("More changes"));
        assertFalse(UpdateUi.notesForVersion(changelog,dev).contains("Published notes"));
        assertEquals("",UpdateUi.notesForVersion(changelog,ch.framedev.update.AppUpdater.Version.parse("1.0.3-build.1")));
    }
}