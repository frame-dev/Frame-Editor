package ch.framedev.config;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.*;
import static org.junit.jupiter.api.Assertions.*;

class JdkHomesTest {
    private static Path fakeDistribution(Path root, String version) throws Exception {
        Path bin = Files.createDirectories(root.resolve("bin"));
        Path lib = Files.createDirectories(root.resolve("lib"));
        // Version metadata is read without running the launcher or loading JAR code.
        Files.createFile(lib.resolve("gradle-launcher-" + version + ".jar"));
        Path exe = bin.resolve(java.io.File.separatorChar == '\\' ? "gradle.bat" : "gradle");
        return Files.writeString(exe, "This fixture is not executable.");
    }

    @Test void detectsExternalDistributionAndChoosesVersionCap(@TempDir Path root) throws Exception {
        Path project = Files.createDirectory(root.resolve("project"));
        Path executable = fakeDistribution(root.resolve("renamed-distribution"), "9.2.1");
        assertEquals(25, JdkHomes.gradleMaxJava(project, executable, null));
        Path other = fakeDistribution(root.resolve("gradle-9.9.2"), "9.9.2");
        assertEquals(27, JdkHomes.gradleMaxJava(project, other, null));
    }

    @Test void wrapperWinsAndResolvedExecutableWinsOverConfiguredHome(@TempDir Path root) throws Exception {
        Path project = Files.createDirectory(root.resolve("project"));
        Path executable = fakeDistribution(root.resolve("actual"), "9.2.1");
        Path configured = root.resolve("configured");
        fakeDistribution(configured, "9.9.2");
        assertEquals(25, JdkHomes.gradleMaxJava(project, executable, configured));
        Path wrapper = Files.createDirectories(project.resolve("gradle/wrapper"));
        Files.writeString(wrapper.resolve("gradle-wrapper.properties"),
                "distributionUrl=https\\://services.gradle.org/distributions/gradle-8.5-bin.zip\n");
        assertEquals(21, JdkHomes.gradleMaxJava(project, executable, configured));
    }

    @Test void detectsGradleHomeWhenLauncherIsAShim(@TempDir Path root) throws Exception {
        Path project = Files.createDirectory(root.resolve("project"));
        Path configured = root.resolve("configured");
        fakeDistribution(configured, "8.10.2");
        Path shim = Files.writeString(root.resolve("gradle-shim.exe"), "Not executed.");
        assertEquals(23, JdkHomes.gradleMaxJava(project, shim, configured));
        assertEquals(27, JdkHomes.gradleMaxJava(project, shim, null));
    }
}
