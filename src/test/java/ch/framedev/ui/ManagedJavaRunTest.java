package ch.framedev.ui;

import ch.framedev.config.Runners;
import java.awt.GraphicsEnvironment;
import java.nio.file.*;
import java.util.List;
import java.util.concurrent.*;
import javax.swing.SwingUtilities;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class ManagedJavaRunTest {
    @Test void recognizesNestedModuleAndTestClass(@TempDir Path root) throws Exception {
        Files.writeString(root.resolve("pom.xml"), "<project/>");
        Path module = Files.createDirectory(root.resolve("module"));
        Files.writeString(module.resolve("pom.xml"), "<project/>");
        Path source = Files.createDirectories(module.resolve("src/test/java/example")).resolve("AppTest.java");
        assertEquals(module, ManagedJavaRun.detect(source).module());
        assertTrue(ManagedJavaRun.testSource(module, source));
        assertEquals("example.AppTest", ManagedJavaRun.qualifiedClass(source, "package example; class AppTest {}"));
        assertTrue(ManagedJavaRun.testTasks(module, false, "example.AppTest").contains("-Dtest=example.AppTest"));
        assertEquals(List.of("test", "--tests", "example.AppTest"),
                ManagedJavaRun.testTasks(module, true, "example.AppTest").subList(2, 5));
        assertThrows(IllegalArgumentException.class, () -> ManagedJavaRun.testTasks(module, true, "invalid ; command"));
    }

    @Test void toolbarRunsMavenMainAndSelectedTest(@TempDir Path scratch) throws Exception {
        Path root = Files.createDirectory(scratch.resolve("workspace"));
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless());
        try { Runners.executable("mvn"); } catch (java.io.IOException ex) { Assumptions.assumeTrue(false, "Maven unavailable"); }
        Files.writeString(root.resolve("pom.xml"), """
                <project xmlns="http://maven.apache.org/POM/4.0.0">
                  <modelVersion>4.0.0</modelVersion><groupId>frame.test</groupId>
                  <artifactId>managed-java-run</artifactId><version>1.0</version>
                  <properties><maven.compiler.release>17</maven.compiler.release><project.build.sourceEncoding>UTF-8</project.build.sourceEncoding></properties>
                  <dependencies>
                    <dependency><groupId>com.google.code.gson</groupId><artifactId>gson</artifactId><version>2.13.2</version></dependency>
                    <dependency><groupId>org.junit.jupiter</groupId><artifactId>junit-jupiter</artifactId><version>5.11.4</version><scope>test</scope></dependency>
                  </dependencies>
                  <build><outputDirectory>${project.build.directory}/custom-main</outputDirectory><plugins>
                    <plugin><groupId>org.apache.maven.plugins</groupId><artifactId>maven-compiler-plugin</artifactId><version>3.13.0</version></plugin>
                    <plugin><groupId>org.apache.maven.plugins</groupId><artifactId>maven-surefire-plugin</artifactId><version>3.5.2</version></plugin>
                  </plugins></build>
                </project>
                """);
        Path sources = Files.createDirectories(root.resolve("src/main/java/example"));
        Files.writeString(sources.resolve("Helper.java"), "package example; class Helper { static String value(){ return \"dependency and helper\"; } }");
        Path source = Files.writeString(sources.resolve("Main.java"), """
                package example;
                import com.google.gson.Gson;
                public class Main {
                  public static void main(String[] args) throws Exception {
                    java.nio.file.Files.writeString(java.nio.file.Path.of("run-result.txt"), new Gson().toJson(Helper.value()));
                  }
                }
                """);
        Path test = Files.writeString(Files.createDirectories(root.resolve("src/test/java/example")).resolve("AppTest.java"), """
                package example;
                import org.junit.jupiter.api.Test;
                public class AppTest {
                  @Test void runsOnlyChosenTestClass() throws Exception {
                    org.junit.jupiter.api.Assertions.assertEquals("dependency and helper", Helper.value());
                    java.nio.file.Files.writeString(java.nio.file.Path.of("test-result.txt"), "passed");
                  }
                }
                """);
        var editor = edt(() -> {
            var value = new Editor(new String[0]);
            value.setSize(900, 650); value.addNotify(); value.folder(root); value.open(source);
            value.actions.get("run").actionPerformed(null);
            return value;
        });
        try {
            await(() -> Files.isRegularFile(root.resolve("run-result.txt")), 120, "Toolbar failed to run Maven project");
            await(() -> edt(() -> !editor.terminals.hasActiveRuns()), 30, "Maven launcher did not exit");
            assertTrue(edt(() -> editor.terminals.getTitleAt(editor.terminals.getSelectedIndex()).endsWith("exit 0")));
            assertEquals("\"dependency and helper\"", Files.readString(root.resolve("run-result.txt")));
            assertTrue(Files.isRegularFile(root.resolve("target/custom-main/example/Helper.class")));

            edt(() -> {
                editor.open(test); editor.actions.get("run").actionPerformed(null); return null;
            });
            await(() -> Files.isRegularFile(root.resolve("test-result.txt")), 120, "Toolbar did not run the Maven test class");
            await(() -> edt(() -> !editor.terminals.hasActiveRuns()), 30, "Maven test launcher did not exit");
            assertTrue(edt(() -> editor.terminals.getTitleAt(editor.terminals.getSelectedIndex()).endsWith("exit 0")));
            assertEquals(1, edt(() -> editor.terminals.getTabCount()), "Run and Test must reuse the same console");
            assertEquals("passed", Files.readString(root.resolve("test-result.txt")));
        } finally {
            edt(() -> { editor.dispose(); return null; });
            // ConPTY and JDT can close directory handles asynchronously on Windows.
            // Require them to actually release the workspace before JUnit removes it.
            if (java.io.File.separatorChar == (char)92) {
                Path closed = scratch.resolve("closed-workspace");
                await(() -> {
                    try { Files.move(root, closed); return true; }
                    catch (java.nio.file.FileSystemException ex) { return false; }
                }, 15, "Managed run retained a workspace handle after closing the editor");
            }
        }
    }

    private static <T> T edt(Callable<T> work) throws Exception {
        var task = new FutureTask<T>(work); SwingUtilities.invokeAndWait(task); return task.get();
    }
    private static void await(Callable<Boolean> condition, int seconds, String failure) throws Exception {
        long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(seconds);
        while (System.nanoTime() < end) {
            if (condition.call()) return;
            Thread.sleep(100);
        }
        fail(failure);
    }
}
