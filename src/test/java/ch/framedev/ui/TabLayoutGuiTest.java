package ch.framedev.ui;

import ch.framedev.config.Yaml;
import ch.framedev.editor.DocumentTab;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import javax.swing.*;
import java.awt.GraphicsEnvironment;
import java.nio.file.*;
import java.util.List;
import java.util.concurrent.*;
import static org.junit.jupiter.api.Assertions.*;

class TabLayoutGuiTest {
    @TempDir static Path home;
    @BeforeAll static void config()throws Exception{
        String old=System.getProperty("user.home");
        try{System.setProperty("user.home",home.toString());Yaml.install();Path settings=Yaml.HOME.resolve("settings.yml");
            Files.writeString(settings,Files.readString(settings).replace("autoUpdateLanguageServers: true","autoUpdateLanguageServers: false").replace("languageServers: true","languageServers: false"));
        }finally{System.setProperty("user.home",old);}
    }
    @Test void pinOrderSplitDirtyAndRestore(@TempDir Path folder)throws Exception{
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless());
        Path root=folder.toRealPath(),a=Files.writeString(root.resolve("a.txt"),"a"),b=Files.writeString(root.resolve("b.txt"),"b"),
                c=Files.writeString(root.resolve("c.txt"),"c"),d=Files.writeString(root.resolve("d.txt"),"d");
        Editor editor=edt(()->{var e=new Editor(new String[0]);e.setVisible(true);e.folder(root);e.open(a);e.open(b);e.open(c);e.open(d);return e;});
        try{
            var state=edt(()->{
                action(editor,"pinTab");
                assertEquals(List.of(d,a,b,c),paths(editor,editor.tabs));assertTrue(editor.tabs.getTitleAt(0).startsWith("[Pinned] "));
                var pinned=editor.current();
                @SuppressWarnings("unchecked") var close=(java.util.function.IntConsumer)editor.tabs.getClientProperty("JTabbedPane.tabCloseCallback");
                close.accept(0);assertSame(pinned,editor.current());assertEquals(4,editor.tabs.getTabCount());
                action(editor,"moveTabRight");assertEquals(List.of(d,a,b,c),paths(editor,editor.tabs));
                editor.open(b);action(editor,"pinTab");assertEquals(List.of(d,b,a,c),paths(editor,editor.tabs));
                action(editor,"moveTabLeft");assertEquals(List.of(b,d,a,c),paths(editor,editor.tabs));
                action(editor,"nextTab");assertEquals(d,editor.current().path);action(editor,"previousTab");assertEquals(b,editor.current().path);
                var dirty=editor.current();dirty.area.append(" draft");dirty.area.setCaretPosition(3);
                editor.reload();assertSame(dirty,editor.current());assertTrue(dirty.dirty);assertTrue(editor.views.pinned(dirty));assertEquals("b draft",dirty.area.getText());
                assertEquals(List.of(b,d,a,c),paths(editor,editor.tabs));
                action(editor,"splitDown");assertEquals(List.of(d,a,c),paths(editor,editor.tabs));assertEquals(List.of(b),paths(editor,editor.views.other));
                assertSame(dirty,editor.current());assertTrue(editor.views.pinned(dirty));
                dirty.area.append("!");assertTrue(editor.views.other.getTitleAt(0).contains("[Pinned]"));
                assertEquals("b draft!",dirty.area.getText());dirty.area.setCaretPosition(2);
                action(editor,"focusOtherGroup");editor.open(c);action(editor,"moveOtherGroup");
                assertEquals(List.of(d,a),paths(editor,editor.tabs));assertEquals(List.of(b,c),paths(editor,editor.views.other));
                editor.open(a);editor.open(b);editor.views.restoreDivider(.64);
                var saved=editor.sessions.capture(false);
                assertEquals(JSplitPane.VERTICAL_SPLIT,saved.orientation());assertEquals(.64,saved.dividerRatio(),.01);
                assertEquals(a,Path.of(saved.tabs().get(saved.primarySelected()).file()));
                assertEquals(b,Path.of(saved.tabs().get(saved.secondarySelected()).file()));
                assertTrue(saved.tabs().stream().filter(t->t.file().equals(b.toString())).findFirst().orElseThrow().pinned());
                action(editor,"unsplit");assertEquals(List.of(d,b,a,c),paths(editor,editor.tabs));assertSame(dirty,editor.current());
                assertEquals("b draft!",dirty.area.getText());assertEquals(2,dirty.area.getCaretPosition());
                return saved;
            });
            assertEquals("b",Files.readString(b));
            var restored=edt(()->{var e=new Editor(new String[0]);e.setVisible(true);e.folder(root);e.sessions.restore(state,true);return e;});
            try{edt(()->{
                assertEquals(List.of(d,a),paths(restored,restored.tabs));assertEquals(List.of(b,c),paths(restored,restored.views.other));
                assertEquals(JSplitPane.VERTICAL_SPLIT,restored.views.split.getOrientation());assertEquals(.64,restored.views.splitRatio(),.04);
                assertEquals(a,restored.documents.get(restored.tabs.getSelectedComponent()).path);assertEquals(b,restored.current().path);
                assertTrue(restored.views.pinned(restored.current()));assertTrue(restored.current().dirty);
                assertEquals("b draft!",restored.current().area.getText());assertEquals(2,restored.current().area.getCaretPosition());
                action(restored,"pinTab");assertFalse(restored.views.pinned(restored.current()));assertEquals("b",Files.readString(b));
                return null;
            });}finally{edt(()->{restored.dispose();return null;});}
        }finally{edt(()->{editor.dispose();return null;});}
    }
    private static void action(Editor e,String id){e.actions.get(id).actionPerformed(null);}
    private static List<Path> paths(Editor e,JTabbedPane tabs){
        var result=new java.util.ArrayList<Path>();for(int i=0;i<tabs.getTabCount();i++)result.add(e.documents.get(tabs.getComponentAt(i)).path);return result;
    }
    private static <T>T edt(Callable<T> c)throws Exception{var f=new FutureTask<>(c);SwingUtilities.invokeAndWait(f);return f.get();}
}
