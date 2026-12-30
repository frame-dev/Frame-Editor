package ch.framedev.ui;

import ch.framedev.extensions.ProjectRunner;
import ch.framedev.config.JdkHomes;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class ProjectRunnerTest {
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
