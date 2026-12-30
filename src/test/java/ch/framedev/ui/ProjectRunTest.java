package ch.framedev.ui;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.*;
import static org.junit.jupiter.api.Assertions.*;

class ProjectRunTest {
    @Test void findsProjectAndMain(@TempDir Path root) throws Exception {
        Files.writeString(root.resolve("pom.xml"), "<project/>");
        Path src = Files.createDirectories(root.resolve("src/main/java/org/example"));
        Path main = src.resolve("Main.java");
        assertEquals(root, ProjectTools.buildRoot(root, main));
        assertEquals(root, ProjectTools.buildRoot(src, main));
        assertEquals("org.example.Main", ProjectTools.suggestedMain(main,
                "package org.example;\npublic class Main { public static void main(String[] args) {} }"));
        assertEquals("", ProjectTools.suggestedMain(main, "class Main {}"));
    }

    @Test void selectsNativeWrapper(@TempDir Path root) throws Exception {
        boolean win = java.io.File.separatorChar == '\\';
        Path mvn = Files.writeString(root.resolve(win ? "mvnw.cmd" : "mvnw"), "");
        Path gradle = Files.writeString(root.resolve(win ? "gradlew.bat" : "gradlew"), "");
        assertTrue(ProjectTools.buildCommand(root, false, "package exec:java").contains(mvn.toString()));
        assertTrue(ProjectTools.buildCommand(root, true, "build run").contains(gradle.toString()));
        assertEquals("run", ProjectTools.buildCommand(root, true, "build run").getLast());
        assertTrue(ProjectTools.buildCommand(root, false, ProjectTools.refreshTask(false)).contains("dependency:resolve"));
        assertTrue(ProjectTools.buildCommand(root, true, ProjectTools.refreshTask(true)).contains("--refresh-dependencies"));
        assertTrue(ProjectTools.buildCommand(root, false, ProjectTools.mavenForceRefreshTask()).stream().anyMatch(arg -> arg.endsWith(":purge-local-repository")));
        Path script = root.resolve("script with spaces.gradle");
        assertTrue(ProjectTools.buildCommand(root,true,ProjectTools.gradleRepairArgs(script,true)).contains(script.toString()));
        assertTrue(ProjectTools.gradleRepairArgs(script,false).contains("frameResolveDependencies"));
    }

    @Test void nativePickerResultsAndRunTemplates(@TempDir Path root) {
        var target=root.resolve("project with spaces");
        String encoded=java.util.Base64.getEncoder().encodeToString(target.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
        assertEquals(target,NativeFolders.windowsResult(0,"FRAME_SELECTED:"+encoded).path());
        assertFalse(NativeFolders.windowsResult(0,"FRAME_CANCEL").unavailable());
        assertNull(NativeFolders.windowsResult(0,"FRAME_CANCEL").path());
        assertTrue(NativeFolders.windowsResult(2,"").unavailable());
        assertFalse(NativeFolders.windowsResult(1,"").unavailable());
        var python=RunConfigurations.template("Python • Current file",root,"");
        assertEquals("python3",python.command());
        assertEquals("{file}",python.arguments());
        assertEquals(root,RunConfigurations.workingDirectory(root,"{project}"));
        assertThrows(IllegalArgumentException.class,()->new ProjectTools.Profile("bad","java","","bad name=value",".").environment());
    }

    @Test void outlineFallbackGroupsClassMembers() {
        var symbols=OutlineView.localSymbols("java","class Test {\n    private String value;\n    public void run() {\n    }\n}");
        assertEquals("Test",symbols.getFirst().name());
        assertTrue(symbols.getFirst().children().stream().anyMatch(s->s.name().equals("run")));
        assertTrue(symbols.getFirst().children().stream().anyMatch(s->s.name().equals("value")));
    }
    @Test void windowsPickerResolvesRealShellPaths(@TempDir Path root) throws Exception {
        org.junit.jupiter.api.Assumptions.assumeTrue(java.io.File.separatorChar == '\\');
        String program;
        try (var stream=ch.framedev.config.Yaml.openResource("native/windows-picker.ps1")) {
            program=new String(stream.readAllBytes(),java.nio.charset.StandardCharsets.UTF_8);
        }
        program=program.replace("param([switch]$ValidateOnly)","$ValidateOnly = $true");
        String encoded=java.util.Base64.getEncoder().encodeToString(program.getBytes(java.nio.charset.StandardCharsets.UTF_16LE));
        Path output=root.resolve("picker-validation.log");
        var process=new ProcessBuilder("powershell.exe","-NoProfile","-STA","-EncodedCommand",encoded)
                .redirectErrorStream(true).redirectOutput(output.toFile()).start();
        try {
            assertTrue(process.waitFor(45,java.util.concurrent.TimeUnit.SECONDS),"Native Shell validation timed out");
            String log=Files.readString(output,java.nio.charset.StandardCharsets.ISO_8859_1);
            assertEquals(0,process.exitValue(),log);
            assertTrue(log.contains("real Shell folder/file paths verified"),log);
        } finally {if(process.isAlive())process.destroyForcibly();}
    }
}
