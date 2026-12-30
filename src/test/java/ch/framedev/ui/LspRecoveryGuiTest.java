package ch.framedev.ui;

import ch.framedev.config.Yaml;
import ch.framedev.editor.CrashLspFixture;
import ch.framedev.editor.LanguageServers;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import javax.swing.*;
import java.awt.GraphicsEnvironment;
import java.nio.file.*;
import java.util.List;
import java.util.concurrent.*;
import static org.junit.jupiter.api.Assertions.*;

class LspRecoveryGuiTest {
    @TempDir static Path home;
    @BeforeAll static void fixtureSettings() throws Exception {
        String original=System.getProperty("user.home");
        try {
            System.setProperty("user.home",home.toString());
            Yaml.install();
            Path settings=Yaml.HOME.resolve("settings.yml");
            Files.writeString(settings,Files.readString(settings)
                    .replace("autoUpdateLanguageServers: true","autoUpdateLanguageServers: false"));
        } finally { System.setProperty("user.home",original); }
    }

    private static <T> T onEdt(Callable<T> task) throws Exception {
        var future=new FutureTask<T>(task);SwingUtilities.invokeAndWait(future);return future.get();
    }
    private static void await(Callable<Boolean> condition,String message) throws Exception {
        long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(20);
        while(!onEdt(condition)) {if(System.nanoTime()>deadline)fail(message);Thread.sleep(40);}
    }

    @Test void editorContinuesTypingAndCompletionAfterServerCrash(@TempDir Path project) throws Exception {
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless());
        Path log=project.resolve("pid.log");
        Path file=Files.writeString(project.resolve("Main.java"),"// normal\nlaunch");
        String java=Path.of(System.getProperty("java.home"),"bin",
                System.getProperty("os.name").startsWith("Windows")?"java.exe":"java").toString();
        Editor editor=onEdt(()-> {
            var e=new Editor(new String[0]);
            e.folder(project);
            e.config.settings.data().put("autoComplete",false);
            e.config.servers.put("java",List.of(java,"-cp",System.getProperty("surefire.test.class.path",System.getProperty("java.class.path")),
                    CrashLspFixture.class.getName(),log.toString(),"crash"));
            e.open(file);e.setVisible(true);e.toFront();e.current().area.requestFocusInWindow();
            return e;
        });
        try {
            var tab=onEdt(editor::current);
            assertNotNull(tab.server);
            await(()->tab.area.isFocusOwner(),"editor did not gain focus");
            onEdt(()-> {tab.area.setCaretPosition(tab.area.getDocument().getLength());editor.actions.get("complete").actionPerformed(null);return null;});
            await(()->tab.completion.getCompletionProvider().getCompletions(tab.area).stream()
                    .anyMatch(s->s.getInputText().equals("launch1")),"initial language-server completion did not appear");
            onEdt(()-> {
                tab.completion.hideChildWindows();
                tab.area.setText("// triggerCrash\nlaunch");
                tab.area.setCaretPosition(tab.area.getDocument().getLength());
                editor.actions.get("complete").actionPerformed(null);
                return null;
            });
            await(()->editor.notifications.history().stream().anyMatch(n->n.title().startsWith("Language server:")&&n.message().contains("reconnecting automatically")),
                    "missing nonblocking crash notification");
            long start=System.nanoTime();
            onEdt(()-> {
                assertTrue(tab.area.isFocusOwner(),"crash alert stole editor focus");
                tab.area.replaceSelection("x");
                assertTrue(tab.area.getText().endsWith("launchx"),"ordinary typing was lost");
                tab.area.setText("// recovered\nlaunch");
                tab.area.setCaretPosition(tab.area.getDocument().getLength());
                return null;
            });
            long typed=TimeUnit.NANOSECONDS.toMillis(System.nanoTime()-start);
            await(()->tab.server.connectionGeneration()>=2,"language server did not recover");
            onEdt(()->{editor.actions.get("complete").actionPerformed(null);return null;});
            await(()->tab.completion.getCompletionProvider().getCompletions(tab.area).stream()
                    .anyMatch(s->s.getInputText().equals("launch2")),"completion did not return after reconnect");
            assertFalse(onEdt(()->tab.completion.getCompletionProvider().getCompletions(tab.area).stream()
                    .anyMatch(s->s.getInputText().equals("launch1"))),"stale prior transport suggestion");
            System.out.println("EDITOR CRASH NOTIFICATION, TYPING AND RECOVERED COMPLETION VERIFIED; editor edit "+typed+" ms");
        } finally {
            onEdt(()->{editor.dispose();return null;});
            LanguageServers.awaitShutdowns();
        }
        for(String pid:Files.readAllLines(log))assertFalse(ProcessHandle.of(Long.parseLong(pid)).map(ProcessHandle::isAlive).orElse(false));
    }
}
