package ch.framedev.config;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.TimeUnit;
import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class RunnerResolutionTest {
    @Test void configResourcesArePresent() throws Exception {
        try (var stream = Yaml.openResource("settings.yml")) {
            assertTrue(new String(stream.readAllBytes()).contains("Shades of Purple"));
        }
        assertThrows(java.io.IOException.class, () -> Yaml.openResource("not-a-frame-resource.yml"));
    }

    @Test void windowsExtensions() {
        assertEquals(List.of("mvn.exe", "mvn.cmd", "mvn.bat", "mvn.com", "mvn"), Runners.executableNames("mvn", true));
        assertEquals(List.of("gradlew.bat"), Runners.executableNames("gradlew.bat", true));
        assertEquals(List.of("mvn"), Runners.executableNames("mvn", false));
    }

    @Test void windowsBatchPathsWithSpaces(@TempDir Path dir) throws Exception {
        assumeTrue(java.io.File.separatorChar == '\\');
        Path batch = Files.writeString(dir.resolve("wrapper with spaces.cmd"), "@echo off\r\necho FRAME-%~1\r\n");
        var proc = Platform.process(List.of(batch.toString(), "argument with spaces"))
                .directory(dir.toFile()).redirectErrorStream(true).start();
        assertTrue(proc.waitFor(10, TimeUnit.SECONDS));
        String output = new String(proc.getInputStream().readAllBytes());
        assertEquals(0, proc.exitValue(), output);
        assertTrue(output.contains("FRAME-argument with spaces"), output);
    }


    @Test void windowsNpmWithStaleGuiPath() throws Exception {
        assumeTrue(java.io.File.separatorChar == 92);
        String pf = System.getenv("ProgramFiles");
        assumeTrue(pf != null && Files.isRegularFile(Path.of(pf,"nodejs","npm.cmd")), "Node.js not installed in Program Files");
        Path java = Path.of(System.getProperty("java.home"), "bin", "java.exe");
        var child = new ProcessBuilder(java.toString(), "-cp", System.getProperty("java.class.path"), RunnerResolutionTest.class.getName());
        child.environment().put("PATH", System.getenv("SystemRoot") + "/System32");
        var proc = child.redirectErrorStream(true).start();
        assertTrue(proc.waitFor(25, TimeUnit.SECONDS), "npm stalled");
        String output = new String(proc.getInputStream().readAllBytes());
        assertEquals(0, proc.exitValue(), output);
        assertTrue(output.contains("FRAME-NPM-OK"), output);
        assertTrue(output.contains("FRAME-GIT-OK") || !Files.isRegularFile(Path.of(pf,"Git","cmd","git.exe")), output);
    }

    public static void main(String[] args) throws Exception {
        var npm = Runners.executable("npm");
        var proc = Platform.process(List.of(npm.toString(),"--version")).redirectErrorStream(true).start();
        String output = new String(proc.getInputStream().readAllBytes());
        if (proc.waitFor() != 0) throw new IllegalStateException(output);
        System.out.println("FRAME-NPM-OK " + output);
        String pf=System.getenv("ProgramFiles");
        if(pf!=null && Files.isRegularFile(Path.of(pf,"Git","cmd","git.exe"))) {
            var git=Platform.process(List.of("git","--version")).redirectErrorStream(true).start();
            String version=new String(git.getInputStream().readAllBytes());
            if(git.waitFor()!=0)throw new IllegalStateException(version);
            System.out.println("FRAME-GIT-OK "+version);
        }
    }

    @Test void systemMaven() throws Exception {
        Path mvn;
        try { mvn = Runners.executable("mvn"); }
        catch (java.io.IOException ex) { assumeTrue(false, "Maven not installed"); return; }
        var proc = Platform.process(List.of(mvn.toString(), "-version")).redirectErrorStream(true).start();
        assertTrue(proc.waitFor(20, TimeUnit.SECONDS));
        String output = new String(proc.getInputStream().readAllBytes());
        assertEquals(0, proc.exitValue(), output);
        assertTrue(output.contains("Apache Maven"), output);
    }
}
