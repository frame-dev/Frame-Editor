package ch.framedev.ui;

import ch.framedev.config.Yaml;
import ch.framedev.config.Platform;
import java.io.File;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import javax.swing.*;
import java.awt.GraphicsEnvironment;
import java.nio.file.*;
import java.util.concurrent.*;
import static org.junit.jupiter.api.Assertions.*;

class LazyPreviewTest {
    @TempDir Path project;
    static <T>T edt(Callable<T> c)throws Exception{var f=new FutureTask<>(c);SwingUtilities.invokeAndWait(f);return f.get();}
    static MarkdownPreview.Pane pane(Editor editor)throws Exception{
        var field=Views.class.getDeclaredField("html");field.setAccessible(true);
        return (MarkdownPreview.Pane)field.get(editor.views);
    }
    @Test void platformPolicyDelaysOnlyMeasuredDesktopTargets(){
        assertTrue(Views.deferHiddenPreview(true,'/'),"macOS");
        assertTrue(Views.deferHiddenPreview(false,'\\'),"Windows");
        assertFalse(Views.deferHiddenPreview(false,'/'),"Linux/other Unix");
    }
    @Test void platformPreviewReadinessAndCurrentTheme()throws Exception{
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless());
        Yaml.install();
        var file=Yaml.HOME.resolve("settings.yml");var cfg=Yaml.read(file);
        cfg.data().put("languageServers",false);cfg.data().put("autoUpdateLanguageServers",false);cfg.data().put("autoUpdateExtensions",false);cfg.save(file);
        var doc=Files.writeString(project.resolve("sample.md"),"# Lazy preview");
        var editor=edt(()->new Editor(new String[0]));
        try{
            edt(()->{
                boolean deferred=Views.deferHiddenPreview(Platform.MAC,File.separatorChar);
                var original=pane(editor);
                if(deferred)assertNull(original);else assertNotNull(original);
                editor.folder(project);editor.open(doc);
                assertSame(original,pane(editor),"Code mode preserves the platform preview readiness policy");
                var light=editor.config.themes.get("Light");editor.apply(light);
                assertSame(original,pane(editor),"Theme change must not create or replace hidden preview");
                var side=MarkdownPreviewTest.find(editor.views.container,JToggleButton.class,"editorPreviewModeSIDE");side.doClick(0);
                var created=pane(editor);assertNotNull(created);if(!deferred)assertSame(original,created);assertEquals(light.color("background"),created.getBackground());
                MarkdownPreviewTest.find(editor.views.container,JToggleButton.class,"editorPreviewModeCODE").doClick(0);
                assertSame(created,pane(editor));var dark=editor.config.themes.get("Shades of Purple");editor.apply(dark);
                side.doClick(0);assertSame(created,pane(editor));assertEquals(dark.color("background"),created.getBackground());
                return null;
            });
        }finally{edt(()->{editor.dispose();return null;});}
    }
}
