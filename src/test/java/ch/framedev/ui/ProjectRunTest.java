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

    @Test void explicitProfilePathResolvesAndExecutesOnlyValidatedAbsoluteTools(@TempDir Path root)throws Exception {
        boolean windows=java.io.File.separatorChar=='\\';
        Path tools=Files.createDirectories(root.resolve("profile tools"));
        Path probe=Files.writeString(tools.resolve(windows?"frame-profile-probe.cmd":"frame-profile-probe"),
                windows?"@echo off\r\necho PROFILE-%~1\r\n":"#!/bin/sh\nprintf 'PROFILE-%s\\n' \"$1\"\n");
        if(!windows)assertTrue(probe.toFile().setExecutable(true));
        String pathKey=windows?"Path":"PATH";
        var profile=new ProjectTools.Profile("Fixture","frame-profile-probe","value with spaces",pathKey+"="+tools,".");
        var resolved=RunConfigurations.resolved(profile,root,null);
        assertEquals(probe,Path.of(resolved.getFirst()));
        assertEquals("value with spaces",resolved.getLast());
        assertEquals(tools.toString(),profile.environment().get("PATH"));
        var builder=ch.framedev.config.Platform.process(resolved).directory(root.toFile()).redirectErrorStream(true);
        builder.environment().putAll(profile.environment());
        var process=builder.start();
        try{
            assertTrue(process.waitFor(20,java.util.concurrent.TimeUnit.SECONDS),"Profile executable did not exit");
            String output=new String(process.getInputStream().readAllBytes());
            assertEquals(0,process.exitValue(),output);
            assertTrue(output.contains("PROFILE-value with spaces"),output);
        }finally{if(process.isAlive())process.destroyForcibly();}
        // An explicit override must not silently use Frame's bundled/global Java.
        assertThrows(NoSuchFileException.class,()->RunConfigurations.resolved(new ProjectTools.Profile("empty","java","","PATH=","."),root,null));
        // Neither an empty component nor a relative path may resolve a project-local executable.
        assertThrows(NoSuchFileException.class,()->RunConfigurations.resolved(new ProjectTools.Profile("relative","frame-profile-probe","","PATH="+java.io.File.pathSeparator+"profile tools","."),root,null));
        assertThrows(NoSuchFileException.class,()->RunConfigurations.resolved(new ProjectTools.Profile("missing","frame-profile-probe","","PATH="+root.resolve("missing"),"."),root,null));
        // Explicit absolute paths continue to work even when the profile PATH is empty.
        var absolute=new ProjectTools.Profile("absolute",probe.toString(),"value","PATH=",".");
        assertEquals(probe,Path.of(RunConfigurations.resolved(absolute,root,null).getFirst()));
        assertDoesNotThrow(()->RunConfigurations.resolved(new ProjectTools.Profile("default","java","-version","","."),root,null));
        if(windows)assertThrows(IllegalArgumentException.class,()->new ProjectTools.Profile("duplicate","java","","PATH=x\nPath=y",".").environment());
    }

    @Test void runProfileValidatesEffectiveDirectoryArgsAndExplicitJavaHome(@TempDir Path root)throws Exception{
        Path working=Files.createDirectory(root.resolve("working"));
        Path source=Files.writeString(working.resolve("Probe.java"),"class Probe {}");
        String home=System.getProperty("java.home");
        var profile=new ProjectTools.Profile("fixture","java","-version\n{file}\n${FRAME_FIXTURE}",
                "JAVA_HOME="+home+"\nFRAME_DIR="+working+"\nFRAME_FIXTURE=literal-value\nDO_NOT_SHOW=fixture-secret","${FRAME_DIR}");
        var effective=RunConfigurations.effective(profile,root,source);
        assertEquals(working,effective.directory());
        assertEquals(ch.framedev.config.JdkHomes.javaExecutable(Path.of(home)).toRealPath(),Path.of(effective.arguments().getFirst()).toRealPath());
        assertEquals(source.toString(),effective.arguments().get(2));
        assertEquals("literal-value",effective.arguments().getLast());
        assertTrue(effective.description().contains("DO_NOT_SHOW"));
        assertFalse(effective.description().contains("fixture-secret"));
        assertThrows(java.io.IOException.class,()->RunConfigurations.effective(profile,root,null));
        assertThrows(java.io.IOException.class,()->RunConfigurations.effective(new ProjectTools.Profile("bad","java","-version","JAVA_HOME="+root.resolve("missing"),"."),root,null));
        assertThrows(java.io.IOException.class,()->RunConfigurations.effective(new ProjectTools.Profile("bad","java","-version","","missing"),root,null));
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
