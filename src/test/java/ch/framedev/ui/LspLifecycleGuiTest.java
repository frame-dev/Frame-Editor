package ch.framedev.ui;

import ch.framedev.config.Yaml;
import ch.framedev.editor.CrashLspFixture;
import ch.framedev.editor.LanguageServers;
import org.eclipse.lsp4j.CompletionParams;
import org.eclipse.lsp4j.Position;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

import javax.swing.SwingUtilities;
import java.awt.GraphicsEnvironment;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import static org.junit.jupiter.api.Assertions.*;

class LspLifecycleGuiTest {
    @TempDir static Path home;
    @BeforeAll static void fixtureSettings() throws Exception {
        String original=System.getProperty("user.home");
        try {
            System.setProperty("user.home",home.toString());
            Yaml.install();
            Path settings=Yaml.HOME.resolve("settings.yml");
            Files.writeString(settings,Files.readString(settings).replace("autoUpdateLanguageServers: true","autoUpdateLanguageServers: false"));
        } finally {System.setProperty("user.home",original);}
    }

    private static <T> T onEdt(Callable<T> task) throws Exception {
        var future=new FutureTask<T>(task);SwingUtilities.invokeAndWait(future);return future.get();
    }

    @Test void repeatedProjectCloseAndLastTabReleaseOwnedServers(@TempDir Path directory) throws Exception {
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless());
        var editor=onEdt(()->{var e=new Editor(new String[0]);e.setVisible(true);return e;});
        String java=Path.of(System.getProperty("java.home"),"bin",
                System.getProperty("os.name").startsWith("Windows")?"java.exe":"java").toString();
        var pids=new ArrayList<Long>();
        long maxClose=0;
        try {
            for(int i=0;i<3;i++) {
                final int cycle=i;
                Path project=Files.createDirectory(directory.resolve("workspace-"+i));
                Path log=project.resolve("launch.log");
                Path source=Files.writeString(project.resolve("Main.java"),"class Main {}");
                var tab=onEdt(()->{
                    editor.folder(project);
                    editor.config.settings.data().put("autoComplete",false);
                    editor.config.servers.put("java",List.of(java,"-cp",
                            System.getProperty("surefire.test.class.path",System.getProperty("java.class.path")),
                            CrashLspFixture.class.getName(),log.toString(),"normal"));
                    editor.open(source);
                    return editor.current();
                });
                assertNotNull(tab.server);
                assertNotNull(tab.server.query(tab.area.getText(),(service,id)->service.completion(
                        new CompletionParams(id,new Position(0,2)))).get(15,TimeUnit.SECONDS));
                long pid=Long.parseLong(Files.readAllLines(log).getFirst());
                pids.add(pid);
                long started=System.nanoTime();
                onEdt(()->{
                    if(cycle==1) editor.removeTab(tab);
                    else editor.actions.get("closeProject").actionPerformed(null);
                    assertTrue(editor.documents.isEmpty());
                    return null;
                });
                maxClose=Math.max(maxClose,TimeUnit.NANOSECONDS.toMillis(System.nanoTime()-started));
                LanguageServers.awaitShutdowns();
                assertFalse(ProcessHandle.of(pid).map(ProcessHandle::isAlive).orElse(false),
                        "Project/last tab close retained its language-server child");
            }
        } finally {
            onEdt(()->{editor.dispose();return null;});
            LanguageServers.awaitShutdowns();
        }
        assertTrue(pids.stream().noneMatch(pid->ProcessHandle.of(pid).map(ProcessHandle::isAlive).orElse(false)));
        System.out.println("EDITOR PROJECT CLOSE SOAK VERIFIED: "+pids.size()+" children retired; max UI close "+maxClose+" ms");
    }
}
