package ch.framedev.config;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

import javax.swing.KeyStroke;
import org.junit.jupiter.api.io.TempDir;
import java.io.File;
import java.nio.file.*;
import java.util.concurrent.TimeUnit;

class PlatformTest {
    @Test
    void shortcuts() {
        assertEquals(KeyStroke.getKeyStroke("ctrl S"), Platform.shortcut("ctrl S", false));
        assertEquals(KeyStroke.getKeyStroke("meta S"), Platform.shortcut("ctrl S", true));
        assertEquals(KeyStroke.getKeyStroke("meta shift Z"), Platform.shortcut("ctrl Y", true));
        for (String binding :
                new String[] {"ctrl SPACE", "ctrl pressed S", "ctrl F12", "ctrl BACK_QUOTE"})
            assertEquals(KeyStroke.getKeyStroke(binding), Platform.shortcut(binding, true));
    }

    @Test
    void desktopPath() {
        String path = Platform.searchPath("/usr/bin:/bin", "/Users/example", true);
        assertTrue(path.startsWith("/usr/bin:/bin:"));
        assertTrue(path.contains("/opt/homebrew/bin"));
        assertFalse(
                Platform.searchPath("/bin", "/home/example", false).contains("/opt/homebrew/bin"));
    }
    @Test
    void windowsInheritedMixedCasePathIsNotLost(@TempDir Path fixture) throws Exception {
        org.junit.jupiter.api.Assumptions.assumeTrue(File.separatorChar == '\\');
        Path toolDirectory = Files.createDirectory(fixture.resolve("private-tools"));
        Path home = Files.createDirectory(fixture.resolve("isolated-home"));
        Path java = Path.of(System.getProperty("java.home"), "bin", "java.exe");
        ProcessBuilder builder = new ProcessBuilder(java.toString(), "-Duser.home=" + home,
                "-cp", System.getProperty("java.class.path"), PathFixture.class.getName(),
                toolDirectory.toString()).redirectErrorStream(true);
        builder.environment().keySet().removeIf(key -> key.equalsIgnoreCase("PATH"));
        builder.environment().put("Path", toolDirectory.toString());
        Process child = builder.start();
        try {
            assertTrue(child.waitFor(20, TimeUnit.SECONDS), "PATH fixture timed out");
            String output = new String(child.getInputStream().readAllBytes());
            assertEquals(0, child.exitValue(), output);
        } finally {
            if (child.isAlive()) child.destroyForcibly();
        }
    }

    public static final class PathFixture {
        public static void main(String[] args) {
            if (!args[0].equals(System.getenv("PATH"))) throw new AssertionError("Mixed-case child environment not delivered");
            if (!java.util.Arrays.asList(Platform.path().split(java.util.regex.Pattern.quote(File.pathSeparator)))
                    .contains(args[0])) throw new AssertionError("Inherited Windows PATH was dropped");
        }
    }
}
