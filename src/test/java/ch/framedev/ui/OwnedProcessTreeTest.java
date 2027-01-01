package ch.framedev.ui;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.TimeUnit;
import static org.junit.jupiter.api.Assertions.*;

class OwnedProcessTreeTest {
    static Process launch(String mode,Path marker)throws Exception{
        Path java=ch.framedev.config.JdkHomes.javaExecutable(Path.of(System.getProperty("java.home")));
        return new ProcessBuilder(java.toString(),"-cp",System.getProperty("java.class.path"),Fixture.class.getName(),mode,marker.toString())
                .redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start();
    }
    @Test void cancelsActualChildAndGrandchildButNotUnrelatedProcess(@TempDir Path root)throws Exception{
        Path marker=root.resolve("pids");
        Process unrelated=launch("sleep",root.resolve("unused"));
        Process parent=launch("parent",marker);
        List<ProcessHandle> descendants=new ArrayList<>();
        try(var tree=new OwnedProcessTree(parent)){
            long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(12);
            while(!Files.isRegularFile(marker)&&System.nanoTime()<deadline)Thread.sleep(20);
            assertTrue(Files.isRegularFile(marker),"Runner fixture started real descendants");
            for(String pid:Files.readString(marker).strip().split(","))descendants.add(ProcessHandle.of(Long.parseLong(pid)).orElseThrow());
            assertEquals(2,descendants.size());assertTrue(descendants.stream().allMatch(ProcessHandle::isAlive));
            assertTrue(unrelated.isAlive());
            var result=tree.stop();
            assertTrue(result.complete(),()->"Remaining owned PIDs: "+result.remaining());
            assertFalse(parent.isAlive());assertTrue(descendants.stream().noneMatch(ProcessHandle::isAlive));
            assertTrue(unrelated.isAlive(),"No global name/PID-based kill");
        }finally{
            descendants.forEach(h->{if(h.isAlive())h.destroyForcibly();});
            if(parent.isAlive())parent.destroyForcibly();
            if(unrelated.isAlive())unrelated.destroyForcibly();
        }
    }
    public static final class Fixture {
        public static void main(String[] args)throws Exception{
            Path marker=Path.of(args[1]);
            if(args[0].equals("parent"))launch("child",marker);
            if(args[0].equals("child")){
                Process grandchild=launch("sleep",marker);
                Files.writeString(marker,ProcessHandle.current().pid()+","+grandchild.pid());
            }
            Thread.sleep(60_000);
        }
    }
}
