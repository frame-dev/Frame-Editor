package ch.framedev.config;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.*;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;
class WindowsSwiftSetupTest {
    @Test void findsOnlyCompleteToolchain(@TempDir Path root)throws Exception {
        Path bin=Files.createDirectories(root.resolve("Toolchains/6.4.4+Asserts/usr/bin"));
        Files.createFile(bin.resolve("sourcekit-lsp.exe"));
        assertNull(WindowsSwiftSetup.locate(List.of(root)));
        Files.createFile(bin.resolve("swift.exe"));
        assertEquals(bin.resolve("sourcekit-lsp.exe"),WindowsSwiftSetup.locate(List.of(root)));
    }
    @Test void realWindowsAliasCanLaunchWithoutRegularFileCheck() throws Exception {
        org.junit.jupiter.api.Assumptions.assumeTrue(WindowsSwiftSetup.supported());
        Path alias=WindowsSwiftSetup.wingetAlias(System.getenv("LOCALAPPDATA"));
        org.junit.jupiter.api.Assumptions.assumeTrue(alias!=null);
        var proc=WindowsSwiftSetup.process(List.of(alias.toString(),"--version")).start();
        try {
            assertTrue(proc.waitFor(15,java.util.concurrent.TimeUnit.SECONDS));
            assertEquals(0,proc.exitValue());
            assertFalse(new String(proc.getInputStream().readAllBytes()).isBlank());
        } finally {if(proc.isAlive())proc.destroyForcibly();}
    }
    @Test void fixedOfficialCommandAndAuthenticProgress() {
        var cmd=WindowsSwiftSetup.installCommand(Path.of("winget.exe"));
        assertEquals(List.of("winget.exe","install","--id","Swift.Toolchain","--exact","--source","winget","--interactive","--disable-interactivity"),cmd);
        assertEquals("Swift SDK: 42% | 20 MB / 50 MB",WindowsSwiftSetup.progressText("20 MB / 50 MB 42%"));
        assertNull(WindowsSwiftSetup.progressText("Installing..."));
        assertFalse(cmd.contains("--force"));
    }
}
