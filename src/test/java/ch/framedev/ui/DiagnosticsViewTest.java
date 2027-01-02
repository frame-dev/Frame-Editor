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
}
