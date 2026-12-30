package ch.framedev.ui;

import static org.junit.jupiter.api.Assertions.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import ch.framedev.config.Yaml;
import javax.swing.*;
import java.awt.*;
import java.nio.file.*;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;

class TestExplorerGuiTest {
    @TempDir static Path home;
    @TempDir Path project;

    @BeforeAll static void settings() throws Exception {
        String original = System.getProperty("user.home");
        try {
            System.setProperty("user.home", home.toString());
            Yaml.install();
            Path settings = Yaml.HOME.resolve("settings.yml");
            Files.writeString(settings, Files.readString(settings)
                    .replace("autoUpdateLanguageServers: true", "autoUpdateLanguageServers: false"));
        } finally { System.setProperty("user.home", original); }
    }

    @Test void testExplorerRunsRealJUnitAndShowsFailure() throws Exception {
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless());
        Files.writeString(project.resolve("pom.xml"), """
                <project xmlns="http://maven.apache.org/POM/4.0.0">
                  <modelVersion>4.0.0</modelVersion>
                  <groupId>frame.test</groupId><artifactId>explorer-smoke</artifactId><version>1</version>
                  <properties><maven.compiler.release>17</maven.compiler.release></properties>
                  <dependencies><dependency><groupId>org.junit.jupiter</groupId><artifactId>junit-jupiter</artifactId>
                  <version>5.11.4</version><scope>test</scope></dependency></dependencies>
                  <build><plugins>
                    <plugin><groupId>org.apache.maven.plugins</groupId><artifactId>maven-compiler-plugin</artifactId><version>3.16.0</version></plugin>
                    <plugin><groupId>org.apache.maven.plugins</groupId><artifactId>maven-surefire-plugin</artifactId><version>3.5.2</version></plugin>
                  </plugins></build>
                </project>
                """);
        Path file = project.resolve("src/test/java/example/ExplorerFixtureTest.java");
        Files.createDirectories(file.getParent());
        Files.writeString(file, """
                package example;
                import org.junit.jupiter.api.Test;
                import static org.junit.jupiter.api.Assertions.*;
                class ExplorerFixtureTest {
                    @Test void passes() { assertTrue(true); }
                    @Test void fails() { assertEquals(1, 2, "intentional failure"); }
                }
                """);
        var ref = new AtomicReference<Editor>();
        try {
            SwingUtilities.invokeAndWait(() -> {
                try {
                    var editor = new Editor(new String[0]);
                    ref.set(editor);
                    editor.folder(project);
                    editor.actions.get("testExplorer").actionPerformed(null);
                } catch (Exception ex) { throw new AssertionError(ex); }
            });
            Editor editor = ref.get();
            var status = new AtomicReference<JLabel>();
            var output = new AtomicReference<JTextArea>();
            var run = new AtomicReference<JButton>();
            SwingUtilities.invokeAndWait(() -> {
                status.set((JLabel) component(editor.terminals, "testExplorerStatus"));
                output.set((JTextArea) component(editor.terminals, "testExplorerOutput"));
                run.set(button(editor.terminals, "Run all"));
                assertNotNull(status.get());
                assertNotNull(output.get());
                assertNotNull(run.get());
            });
            waitEdt(() -> run.get().isEnabled(), 15_000);
            SwingUtilities.invokeAndWait(() -> {
                assertEquals("2 tests discovered", status.get().getText());
                run.get().doClick();
            });
            waitEdt(() -> !editor.tests.hasActiveRun() && status.get().getText().contains(" passed"), 120_000);
            SwingUtilities.invokeAndWait(() -> {
                assertTrue(status.get().getText().contains("1 passed | 1 failed"), status.get().getText()
                        + "\n" + output.get().getText());
                assertTrue(output.get().getText().contains("intentional failure"), output.get().getText());
            });
            System.out.println("TEST EXPLORER REAL JUNIT PASS/FAIL VERIFIED");
        } finally {
            if (ref.get() != null) SwingUtilities.invokeAndWait(() -> ref.get().dispose());
        }
    }

    static void waitEdt(BooleanSupplier check, long timeout) throws Exception {
        long end = System.nanoTime() + java.util.concurrent.TimeUnit.MILLISECONDS.toNanos(timeout);
        while (System.nanoTime() < end) {
            var result = new AtomicReference<>(false);
            SwingUtilities.invokeAndWait(() -> result.set(check.getAsBoolean()));
            if (result.get()) return;
            Thread.sleep(60);
        }
        fail("Timed out waiting for Test Explorer");
    }

    static Component component(Container container, String name) {
        for (Component c : container.getComponents()) {
            if (name.equals(c.getName())) return c;
            if (c instanceof Container nested) {
                Component found = component(nested, name);
                if (found != null) return found;
            }
        }
        return null;
    }

    static JButton button(Container container, String label) {
        for (Component c : container.getComponents()) {
            if (c instanceof JButton b && label.equals(b.getText())) return b;
            if (c instanceof Container nested) {
                JButton found = button(nested, label);
                if (found != null) return found;
            }
        }
        return null;
    }
}
