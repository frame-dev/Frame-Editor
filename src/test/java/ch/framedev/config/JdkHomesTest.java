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

    @Test void explicitMavenJdkIsValidatedAndNeverSilentlyFallsBack(@TempDir Path root)throws Exception{
        Path selected=Files.createDirectory(root.resolve("selected")),bin=Files.createDirectory(selected.resolve("bin"));
        Files.writeString(selected.resolve("release"),"JAVA_VERSION=\"25.0.5.1\"\nIMPLEMENTOR=\"Fixture Vendor\"\n");
        Files.createFile(bin.resolve(java.io.File.separatorChar=='\\'?"java.exe":"java"));
        Files.createFile(bin.resolve(java.io.File.separatorChar=='\\'?"javac.exe":"javac"));
        Path inherited=root.resolve("inherited"),current=root.resolve("current");
        assertEquals(selected,JdkHomes.mavenJavaHome(selected.toString(),inherited.toString(),current));
        assertEquals("Fixture Vendor 25.0.5.1",JdkHomes.runtimeDescription(selected));
        assertEquals(inherited,JdkHomes.mavenJavaHome(null,inherited.toString(),current));
        assertEquals(current,JdkHomes.mavenJavaHome(null,null,current));
        assertThrows(java.io.IOException.class,()->JdkHomes.mavenJavaHome(root.resolve("missing").toString(),inherited.toString(),current));
        Files.delete(bin.resolve(java.io.File.separatorChar=='\\'?"javac.exe":"javac"));
        assertThrows(java.io.IOException.class,()->JdkHomes.mavenJavaHome(selected.toString(),inherited.toString(),current));
    }
    @Test void javaProjectRuntimesUseActualVersionAndIgnoreInvalidHomes(@TempDir Path root)throws Exception{
        var paths=new java.util.ArrayList<Path>();
        for(String version:java.util.List.of("1.8.0_482","17.0.18","21.0.13","25.0.5","27","28")){
            Path home=Files.createDirectory(root.resolve("jdk-"+version)),bin=Files.createDirectories(home.resolve("bin"));
            Files.writeString(home.resolve("release"),"JAVA_VERSION=\""+version+"\"\n");
            Files.createFile(bin.resolve(java.io.File.separatorChar=='\\'?"java.exe":"java"));
            Files.createFile(bin.resolve(java.io.File.separatorChar=='\\'?"javac.exe":"javac"));
            paths.add(home);
        }
        paths.add(root.resolve("missing"));
        var runtimes=JdkHomes.projectRuntimes(paths);
        assertEquals(java.util.List.of("JavaSE-1.8","JavaSE-17","JavaSE-21","JavaSE-25","JavaSE-27"),runtimes.stream().map(m->m.get("name")).toList());
        assertFalse(runtimes.stream().anyMatch(m->m.containsKey("default")));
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
