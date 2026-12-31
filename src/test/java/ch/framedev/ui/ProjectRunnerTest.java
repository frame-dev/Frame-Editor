package ch.framedev.ui;

import ch.framedev.extensions.ProjectRunner;
import ch.framedev.config.JdkHomes;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class ProjectRunnerTest {
    @Test void stagedLauncherConsumesPlanAndExplicitCleanupNeverDeletesUnownedFiles(@TempDir Path root)throws Exception{
        String javaExec=JdkHomes.javaExecutable(Path.of(System.getProperty("java.home"))).toString();
        Path unrelated=Files.writeString(root.resolve("keep.json"),"unrelated");
        RunnerProcess.discard(unrelated);
        assertEquals("unrelated",Files.readString(unrelated));
        var plan=new ProjectRunner.Plan(List.of(new ProjectRunner.Command(root,List.of(javaExec,"-version"),Map.of())));
        Path stage=RunnerProcess.stage(plan);
        Process process=null;
        try{
            assertTrue(Files.isRegularFile(stage));
            process=new ProcessBuilder(RunnerProcess.command(stage)).directory(root.toFile()).redirectErrorStream(true)
                    .redirectOutput(root.resolve("launcher.log").toFile()).start();
            assertTrue(process.waitFor(30,java.util.concurrent.TimeUnit.SECONDS),"Launcher did not exit");
            assertEquals(0,process.exitValue(),Files.readString(root.resolve("launcher.log")));
            assertFalse(Files.exists(stage),"Child must consume its plan");
            RunnerProcess.discard(stage);
            // The once-owned path has been released; a later discard is a no-op.
            Files.writeString(stage,"replacement");
            try{RunnerProcess.discard(stage);assertEquals("replacement",Files.readString(stage));}
            finally{Files.deleteIfExists(stage);}
        }finally{
            if(process!=null&&process.isAlive())process.destroyForcibly();
            RunnerProcess.discard(stage);
        }
    }

    @Test void realSequentialProcessesRespectWorkingDirectoryEnvironmentAndFailure(@TempDir Path root)throws Exception{
        Path source=Files.writeString(root.resolve("Step.java"),"""
            class Step {
                public static void main(String[] args)throws Exception{
                    java.nio.file.Files.writeString(java.nio.file.Path.of(args[0]),System.getenv("FRAME_PROBE"));
                    if(args.length>1)System.exit(Integer.parseInt(args[1]));
                }
            }
            """);
        String java=JdkHomes.javaExecutable(Path.of(System.getProperty("java.home"))).toString();
        var first=new ProjectRunner.Command(root,List.of(java,source.toString(),"first.txt"),Map.of("FRAME_PROBE","first"));
        var second=new ProjectRunner.Command(root,List.of(java,source.toString(),"second.txt"),Map.of("FRAME_PROBE","second"));
        assertEquals(0,RunnerProcess.execute(new ProjectRunner.Plan(List.of(first,second))));
        assertEquals("first",Files.readString(root.resolve("first.txt")));
        assertEquals("second",Files.readString(root.resolve("second.txt")));
        var fail=new ProjectRunner.Command(root,List.of(java,source.toString(),"failed.txt","7"),Map.of("FRAME_PROBE","failed"));
        var never=new ProjectRunner.Command(root,List.of(java,source.toString(),"never.txt"),Map.of("FRAME_PROBE","never"));
        assertEquals(7,RunnerProcess.execute(new ProjectRunner.Plan(List.of(fail,never))));
        assertFalse(Files.exists(root.resolve("never.txt")));
        assertThrows(IllegalArgumentException.class,()->new ProjectRunner.Plan(List.of()));
    }
}
