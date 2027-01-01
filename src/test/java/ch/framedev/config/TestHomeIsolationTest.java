package ch.framedev.config;

import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/** Production profile must never be selected before a test fixture initializes its own home. */
class TestHomeIsolationTest {
    @Test void surefireStartsWithDedicatedHome() {
        String expected = System.getProperty("frame.test.home");
        assertNotNull(expected, "Run tests in an isolated Surefire JVM");
        Path home = Path.of(System.getProperty("user.home")).toAbsolutePath().normalize();
        Path isolated = Path.of(expected).toAbsolutePath().normalize();
        assertEquals(isolated, home);
        assertEquals(home.resolve(".framedev/editor").normalize(), Yaml.HOME.toAbsolutePath().normalize());
    }
}
