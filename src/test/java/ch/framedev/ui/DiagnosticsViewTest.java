package ch.framedev.ui;

import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import javax.swing.*;
import java.awt.*;
import java.nio.file.*;
import java.util.concurrent.*;
import static org.junit.jupiter.api.Assertions.*;

class DiagnosticsViewTest{
    static <T>T edt(Callable<T> action)throws Exception{var task=new FutureTask<>(action);SwingUtilities.invokeAndWait(task);return task.get(10,TimeUnit.SECONDS);}
    @Test void languageStateNeverIncludesArbitraryServerOutput(){
        String secret="Error: token=secret C:/Users/private.java";
        assertEquals("Server error",DiagnosticsView.lspState(true,true,true,false,secret));
        assertEquals("Disabled",DiagnosticsView.lspState(false,true,true,false,secret));
        assertEquals("No active document",DiagnosticsView.lspState(true,false,false,false,null));
        assertEquals("No configured server",DiagnosticsView.lspState(true,true,false,false,null));
        assertEquals("Starting or reconnecting",DiagnosticsView.lspState(true,true,true,false,"Starting"));
        assertEquals("Stopped; retry required",DiagnosticsView.lspState(true,true,true,false,"Language server stopped: "+secret));
        assertEquals("Reconnecting automatically",DiagnosticsView.lspState(true,true,true,false,"Language server restarting (1/3)"));
        assertEquals("Connected; work in progress",DiagnosticsView.lspState(true,true,true,true,"secret/path"));
    }
    @Test void actionShowsActualSubsystemsAndSanitizedReport(@TempDir Path root)throws Exception{
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless());
        Path file=Files.writeString(root.resolve("secret-private.java"),"class Secret {}");
        var editor=edt(()->{var e=new Editor(new String[0]);e.config.settings.data().put("languageServers",false);e.open(file);return e;});
        try{edt(()->{
            var rows=DiagnosticsView.snapshot(editor);assertEquals(6,rows.size());
            String report=DiagnosticsView.report(rows);
            assertTrue(report.contains("Language servers: Disabled"));
            assertTrue(report.contains("Extensions:"));assertTrue(report.contains("Runner:"));assertTrue(report.contains("Debugger:"));
            assertTrue(report.contains("Tests:"));assertTrue(report.contains("Live preview:"));
            assertFalse(report.contains("secret-private"));assertFalse(report.contains(root.toString()));assertFalse(report.contains("class Secret"));
            editor.actions.get("diagnostics").actionPerformed(null);
            var window=java.util.Arrays.stream(editor.getOwnedWindows()).filter(w->"workbenchDiagnostics".equals(w.getName())).findFirst().orElseThrow();
            assertTrue(window.isShowing());
            var list=MarkdownPreviewTest.find((Container)window,JList.class,"diagnosticAreas");assertNotNull(list);assertEquals(6,list.getModel().getSize());
            list.setSelectedIndex(1);
            assertEquals("Extensions",MarkdownPreviewTest.find((Container)window,JButton.class,"diagnosticOpenAction").getText());
            window.dispose();return null;
        });}finally{edt(()->{editor.dispose();return null;});ch.framedev.editor.LanguageServers.awaitShutdowns();}
    }
    @Test void allThemesCompactKeyboardAndCopy(@TempDir Path root)throws Exception{
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless());
        Path file=Files.writeString(root.resolve("secret-private.java"),"class Secret {}");
        var copied=new java.util.concurrent.atomic.AtomicReference<String>();
        var editor=edt(()->{var e=new Editor(new String[0]);e.config.settings.data().put("languageServers",false);e.open(file);return e;});
        JDialog window=edt(()->{
            DiagnosticsView.show(editor,copied::set);
            return (JDialog)java.util.Arrays.stream(editor.getOwnedWindows()).filter(w->"workbenchDiagnostics".equals(w.getName())).findFirst().orElseThrow();
        });
        try{
            var themes=edt(()->java.util.List.copyOf(editor.config.themes.values()));
            assertTrue(themes.size()>=13);
            for(var theme:themes){
                edt(()->{editor.config.theme=theme;editor.apply(theme);window.setSize(350,480);window.validate();return null;});
                edt(()->{
                    var list=MarkdownPreviewTest.find(window,JList.class,"diagnosticAreas");
                    var detail=MarkdownPreviewTest.find(window,JTextArea.class,"diagnosticDetails");
                    var refresh=MarkdownPreviewTest.find(window,JButton.class,"diagnosticRefresh");
                    var copy=MarkdownPreviewTest.find(window,JButton.class,"diagnosticCopy");
                    var open=MarkdownPreviewTest.find(window,JButton.class,"diagnosticOpenAction");
                    assertEquals(6,list.getModel().getSize());
                    list.setSelectedIndex(0);
                    for(JComponent c:java.util.List.of(list,detail,refresh,copy,open)){
                        assertTrue(c.isShowing(),theme.name()+" invisible "+c.getName());
                        assertNotNull(c.getAccessibleContext().getAccessibleName(),c.getName());
                        assertTrue(c.getWidth()>0&&c.getHeight()>0,c.getName());
                        if(c.isEnabled())assertTrue(ch.framedev.theme.ThemePalette.contrast(c.getForeground(),c.getBackground())>=4.5,theme.name()+" contrast "+c.getName());
                    }
                    for(JButton b:java.util.List.of(refresh,copy,open)){
                        assertTrue(b.getX()+b.getWidth()<=b.getParent().getWidth(),theme.name()+" clipped "+b.getName());
                        assertTrue(b.getY()+b.getHeight()<=b.getParent().getHeight(),theme.name()+" clipped "+b.getName());
                        assertTrue(b.getWidth()>=b.getPreferredSize().width,theme.name()+" clipped button text "+b.getName());
                    }
                    @SuppressWarnings("unchecked") JList<DiagnosticsView.Row> rows=(JList<DiagnosticsView.Row>)list;
                    for(boolean selected:new boolean[]{false,true}){
                        Component row=rows.getCellRenderer().getListCellRendererComponent(rows,rows.getModel().getElementAt(0),0,selected,true);
                        assertTrue(ch.framedev.theme.ThemePalette.contrast(row.getForeground(),row.getBackground())>=4.5,theme.name()+" renderer contrast");
                    }
                    var down=list.getInputMap(JComponent.WHEN_FOCUSED).get(KeyStroke.getKeyStroke("DOWN"));
                    assertNotNull(down);
                    list.getActionMap().get(down).actionPerformed(new java.awt.event.ActionEvent(list,0,"down"));
                    assertEquals(1,list.getSelectedIndex(),theme.name()+" keyboard selection");
                    assertEquals("Extensions",open.getText());
                    detail.select(0,5);
                    refresh.doClick();
                    assertEquals(0,detail.getSelectionStart());
                    assertEquals(5,detail.getSelectionEnd(),theme.name()+" refresh lost text selection");
                    copy.doClick();
                    assertNotNull(copied.get());assertTrue(copied.get().contains("Language servers: Disabled"));
                    assertFalse(copied.get().contains("secret-private"));assertFalse(copied.get().contains(root.toString()));assertFalse(copied.get().contains("class Secret"));
                    assertNotNull(list.getInputMap(JComponent.WHEN_FOCUSED).get(KeyStroke.getKeyStroke("ENTER")));
                    assertNotNull(window.getRootPane().getInputMap(JComponent.WHEN_IN_FOCUSED_WINDOW).get(KeyStroke.getKeyStroke("ESCAPE")));
                    return null;
                });
            }
            edt(()->{
                var list=MarkdownPreviewTest.find(window,JList.class,"diagnosticAreas");
                list.setSelectedIndex(3);
                var enter=list.getInputMap(JComponent.WHEN_FOCUSED).get(KeyStroke.getKeyStroke("ENTER"));
                list.getActionMap().get(enter).actionPerformed(new java.awt.event.ActionEvent(list,0,"enter"));
                assertFalse(window.isDisplayable(),"Enter opens recovery and closes diagnostics");
                assertTrue(editor.debugger.debugPanel().isShowing()||editor.debugger.debugPanel().getParent()!=null,"Debug recovery destination opened");
                return null;
            });
        }finally{edt(()->{window.dispose();editor.dispose();return null;});ch.framedev.editor.LanguageServers.awaitShutdowns();}
    }
}