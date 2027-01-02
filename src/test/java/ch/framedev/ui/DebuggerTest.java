package ch.framedev.ui;

import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import javax.swing.*;
import java.awt.*;
import java.nio.file.*;
import java.util.concurrent.Callable;
import java.util.concurrent.FutureTask;
import static org.junit.jupiter.api.Assertions.*;

class DebuggerTest {
    private static <T> T edt(Callable<T> operation) throws Exception {
        var task = new FutureTask<>(operation);
        SwingUtilities.invokeAndWait(task);
        return task.get();
    }

    private static void await(Callable<Boolean> condition) throws Exception { await(condition, 45); }

    private static void await(Callable<Boolean> condition, int seconds) throws Exception {
        long deadline = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(seconds);
        do {
            if (edt(condition)) return;
            Thread.sleep(50);
        } while (System.nanoTime() < deadline);
        fail("Timed out waiting for debugger state");
    }

    private static java.util.List<Component> children(Component root) {
        var result = new java.util.ArrayList<Component>();
        result.add(root);
        if (root instanceof Container parent)
            for (Component child : parent.getComponents()) result.addAll(children(child));
        return result;
    }

    private static void clickGutter(Editor editor, int zeroBasedLine) throws Exception {
        var d = editor.current();
        var header = java.util.Arrays.stream(d.pane.getGutter().getComponents())
                .filter(org.fife.ui.rtextarea.IconRowHeader.class::isInstance)
                .map(org.fife.ui.rtextarea.IconRowHeader.class::cast).findFirst().orElseThrow();
        assertTrue(d.pane.isIconRowHeaderEnabled());
        editor.validate();
        var row = d.area.modelToView2D(d.area.getLineStartOffset(zeroBasedLine));
        assertNotNull(row);
        Point click = SwingUtilities.convertPoint(d.area,
                new Point(0, (int) (row.getY() + row.getHeight() / 2)), header);
        header.dispatchEvent(new java.awt.event.MouseEvent(header, java.awt.event.MouseEvent.MOUSE_PRESSED,
                System.currentTimeMillis(), java.awt.event.InputEvent.BUTTON1_DOWN_MASK,
                5, click.y, 1, false, java.awt.event.MouseEvent.BUTTON1));
    }

    private static int visibleBreakpoints(Editor editor) {
        JList<?> points = (JList<?>) children(editor.debugger.debugPanel()).stream()
                .filter(c -> "Debug breakpoints".equals(c.getName())).findFirst().orElseThrow();
        return points.getModel().getSize();
    }

    @Test void inspectsOtherClassAndStepsOut(@TempDir Path root) throws Exception {
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless());
        Path dir = Files.createDirectories(root.resolve("src/main/java/demo"));
        Path entry = Files.writeString(dir.resolve("Example.java"), """
                package demo;
                public class Example {
                    public static void main(String[] args) {
                        int result = Helper.calc(7);
                        System.out.println(result);
                    }
                }
                """);
        Path helper = Files.writeString(dir.resolve("Helper.java"), """
                package demo;
                public class Helper {
                    public static int calc(int value) {
                        int adjustment = 2;
                        return value + adjustment;
                    }
                }
                """);
        Editor editor = edt(() -> {
            var e = new Editor(new String[0]);
            e.config.servers.clear();
            e.setVisible(true);
            e.open(helper);
            e.current().area.setCaretPosition(0);
            clickGutter(e, 4);
            assertEquals(1, visibleBreakpoints(e));
            assertEquals(0, e.current().area.getCaretPosition());
            clickGutter(e, 4);
            assertEquals(0, visibleBreakpoints(e));
            clickGutter(e, 4);
            assertEquals(1, visibleBreakpoints(e));
            System.out.println("DEBUGGER CLICKABLE GUTTER VERIFIED");
            e.open(entry);
            e.actions.get("debug").actionPerformed(null);
            return e;
        });
        try {
            await(() -> editor.actions.get("resume").isEnabled());
            edt(() -> {
                var components = children(editor.debugger.debugPanel());
                var stack = (JList<?>) components.stream().filter(c -> "Debug call stack".equals(c.getName())).findFirst().orElseThrow();
                var variables = (JTable) components.stream().filter(c -> "Debug variables".equals(c.getName())).findFirst().orElseThrow();
                assertTrue(stack.getModel().getSize() >= 2);
                assertTrue(stack.getModel().getElementAt(0).toString().contains("Helper.calc"));
                assertTrue(stack.getModel().getElementAt(1).toString().contains("Example.main"));
                assertEquals(helper.toRealPath(), editor.current().path);
                assertEquals(4, editor.current().area.getCaretLineNumber());
                boolean value = false, adjustment = false;
                for (int i = 0; i < variables.getRowCount(); i++) {
                    if ("value".equals(variables.getValueAt(i,0))) value = "7".equals(variables.getValueAt(i,2));
                    if ("adjustment".equals(variables.getValueAt(i,0))) adjustment = "2".equals(variables.getValueAt(i,2));
                }
                assertTrue(value && adjustment, "JDI locals and argument must be visible in the Variables table");
                var filter=(JTextField)components.stream().filter(c->"debuggerVariableFilter".equals(c.getName())).findFirst().orElseThrow();
                filter.setText("adjustment");
                assertEquals(1,variables.getRowCount());
                assertEquals("adjustment",variables.getValueAt(0,0));
                filter.setText("");
                var expression=(JTextField)components.stream().filter(c->"debuggerWatchExpression".equals(c.getName())).findFirst().orElseThrow();
                var watch=(JTable)components.stream().filter(c->"debuggerWatches".equals(c.getName())).findFirst().orElseThrow();
                expression.setText("value");expression.postActionEvent();
                expression.setText("adjustment");expression.postActionEvent();
                assertEquals(2,watch.getRowCount());
                assertEquals("7",watch.getValueAt(0,2));assertEquals("2",watch.getValueAt(1,2));
                expression.setText("value.toString()");expression.postActionEvent();
                assertEquals(2,watch.getRowCount(),"No arbitrary evaluation or method invocation");
                var points=(JList<?>)components.stream().filter(c->"Debug breakpoints".equals(c.getName())).findFirst().orElseThrow();
                @SuppressWarnings("unchecked") var renderer=(ListCellRenderer<Object>)points.getCellRenderer();
                // Fixture inspection: the same actual breakpoint list and its actual renderer.
                @SuppressWarnings("unchecked") JList<Object> breakpointList=(JList<Object>)points;
                var pointRendered=(JLabel)renderer.getListCellRendererComponent(breakpointList,points.getModel().getElementAt(0),0,false,false);
                assertTrue(pointRendered.getText().contains("Bound"),pointRendered.getText());

                var original = editor.config.theme;
                var light = editor.config.themes.get("Light");
                editor.apply(light);
                assertTrue(stack.getModel().getSize() >= 2, "Theme switch retains paused stack");
                assertEquals(light.color("sidebar"), variables.getBackground());
                var rendered = variables.prepareRenderer(variables.getCellRenderer(0,0), 0, 0);
                assertTrue(DockStyle.contrast(rendered.getForeground(), rendered.getBackground()) >= 4.5);
                editor.apply(original);
                assertTrue(stack.getModel().getSize() >= 2);
                assertTrue(editor.actions.get("resume").isEnabled());
                stack.setSelectedIndex(1);
                assertEquals(entry.toRealPath(), editor.current().path);
                assertEquals("Not captured in this frame",watch.getValueAt(0,2));
                assertEquals("Not captured in this frame",watch.getValueAt(1,2));
                stack.setSelectedIndex(0);
                editor.actions.get("stepOut").actionPerformed(null);
                return null;
            });
            await(() -> editor.actions.get("resume").isEnabled()
                    && editor.current().path.equals(entry.toRealPath()));
            edt(() -> {
                int returnedLine = editor.current().area.getCaretLineNumber();
                // JDI STEP_OUT stops at the caller's return location; the line table may
                // associate that location with the call or the following statement.
                assertTrue(returnedLine == 3 || returnedLine == 4, "Unexpected return location: " + returnedLine);
                var watch=(JTable)children(editor.debugger.debugPanel()).stream().filter(c->"debuggerWatches".equals(c.getName())).findFirst().orElseThrow();
                assertEquals("Not captured in this frame",watch.getValueAt(0,2),"Watch refreshes on actual step");
                System.out.println("JDI CROSS-CLASS BREAKPOINT, LOCALS, STACK AND STEP OUT VERIFIED (caller line " + (returnedLine + 1) + ")");
                return null;
            });
            edt(() -> { editor.actions.get("resume").actionPerformed(null); return null; });
            await(() -> !editor.actions.get("stopDebug").isEnabled());
            assertFalse(Files.exists(dir.resolve("Example.class")));
        } finally {
            edt(() -> { editor.debugger.stop(); editor.dispose(); return null; });
        }
    }
    @Test void compactAndWideDebuggerLayout() throws Exception {
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless());
        var editor = edt(() -> { var e = new Editor(new String[0]); e.config.servers.clear(); return e; });
        try {
            edt(() -> {
                JPanel panel = editor.debugger.debugPanel();
                panel.setSize(310, 220);
                panel.dispatchEvent(new java.awt.event.ComponentEvent(panel, java.awt.event.ComponentEvent.COMPONENT_RESIZED));
                var compact = (JTabbedPane) children(panel).stream().filter(c -> "debuggerCompactTabs".equals(c.getName()))
                        .findFirst().orElseThrow();
                assertEquals(4, compact.getTabCount());
                assertEquals("Variables", compact.getTitleAt(0));
                assertEquals("Console", compact.getTitleAt(3));
                var resume = (JButton) children(panel).stream().filter(c -> "resume".equals(c.getName())).findFirst().orElseThrow();
                assertEquals("", resume.getText());
                assertNotNull(resume.getIcon());
                assertFalse(resume.getToolTipText().isBlank());
                panel.setSize(1240, 250);
                panel.dispatchEvent(new java.awt.event.ComponentEvent(panel, java.awt.event.ComponentEvent.COMPONENT_RESIZED));
                var wide = (JSplitPane) children(panel).stream().filter(c -> "debuggerMainSplit".equals(c.getName()))
                        .findFirst().orElseThrow();
                assertNotNull(wide.getLeftComponent());
                assertNotNull(wide.getRightComponent());
                assertEquals("Continue", resume.getText());
                assertTrue(children(wide).stream().anyMatch(c -> "Debug variables".equals(c.getName())));
                assertTrue(children(wide).stream().anyMatch(c -> "Debug call stack".equals(c.getName())));
                assertTrue(children(wide).stream().anyMatch(c -> "Debug console".equals(c.getName())));
                return null;
            });
        } finally { edt(() -> { editor.dispose(); return null; }); }
    }

    @Test void mavenProjectDebugResolvesLibraryAndOutputDirectory(@TempDir Path root) throws Exception {
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless());
        try { ch.framedev.config.Runners.executable("mvn"); }
        catch (java.io.IOException ex) { Assumptions.assumeTrue(false, ex.getMessage()); }
        Files.writeString(root.resolve("pom.xml"), """
                <project xmlns="http://maven.apache.org/POM/4.0.0">
                    <modelVersion>4.0.0</modelVersion>
                    <groupId>frame.test</groupId><artifactId>debug-fixture</artifactId><version>1.0</version>
                    <properties><maven.compiler.release>25</maven.compiler.release></properties>
                    <dependencies>
                        <dependency><groupId>ch.framedev</groupId><artifactId>SimpleJavaUtils</artifactId><version>1.2.4</version></dependency>
                        <dependency><groupId>org.apache.commons</groupId><artifactId>commons-lang3</artifactId><version>3.18.0</version></dependency>
                    </dependencies>
                    <build>
                        <directory>${project.basedir}/custom-build</directory>
                        <outputDirectory>${project.basedir}/custom-build/main-output</outputDirectory>
                        <plugins><plugin><groupId>org.apache.maven.plugins</groupId>
                            <artifactId>maven-compiler-plugin</artifactId><version>3.13.0</version>
                        </plugin></plugins>
                    </build>
                </project>
                """);
        verifyProjectDebug(root, root.resolve("custom-build/main-output/demo/Example.class"), "MAVEN");
    }

    @Test void gradleProjectDebugResolvesDependencies(@TempDir Path root) throws Exception {
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless());
        try { ch.framedev.config.Runners.executable("gradle"); }
        catch (java.io.IOException ex) { Assumptions.assumeTrue(false, ex.getMessage()); }
        Files.writeString(root.resolve("settings.gradle"), "rootProject.name = 'debug-fixture'\n");
        Files.writeString(root.resolve("build.gradle"), """
                plugins { id 'java' }
                repositories { mavenCentral() }
                dependencies {
                    implementation 'ch.framedev:SimpleJavaUtils:1.2.4'
                    implementation 'org.apache.commons:commons-lang3:3.18.0'
                }
                java { toolchain { languageVersion = JavaLanguageVersion.of(25) } }
                """);
        verifyProjectDebug(root, root.resolve("build/classes/java/main/demo/Example.class"), "GRADLE");
    }

    private static void verifyProjectDebug(Path root, Path expectedOutput, String tool) throws Exception {
        Path dir = Files.createDirectories(root.resolve("src/main/java/demo"));
        Path entry = Files.writeString(dir.resolve("Example.java"), """
                package demo;
                import ch.framedev.simplejavautils.SimpleJavaUtils;
                import org.apache.commons.lang3.StringUtils;
                public class Example {
                    public static void main(String[] args) {
                        SimpleJavaUtils util = new SimpleJavaUtils();
                        String value = StringUtils.capitalize("frame");
                        String cwd = java.nio.file.Path.of("").toAbsolutePath().normalize().toString();
                        System.out.println(value);
                    }
                }
                """);
        Editor editor = edt(() -> {
            var e = new Editor(new String[0]);
            e.config.servers.clear();
            e.folder(root);
            e.setVisible(true);
            e.open(entry);
            clickGutter(e, 8);
            assertEquals(1, visibleBreakpoints(e));
            e.actions.get("debug").actionPerformed(null);
            return e;
        });
        try {
            await(() -> editor.actions.get("resume").isEnabled()
                    || !editor.actions.get("stopDebug").isEnabled(), 180);
            edt(() -> {
                var console = (JTextArea) children(editor.debugger.debugPanel()).stream()
                        .filter(c -> "Debug console".equals(c.getName())).findFirst().orElseThrow();
                assertTrue(editor.actions.get("resume").isEnabled(), "Project debugging failed: " + console.getText());
                var variables = (JTable) children(editor.debugger.debugPanel()).stream()
                        .filter(c -> "Debug variables".equals(c.getName())).findFirst().orElseThrow();
                var values = new java.util.HashMap<String, String>();
                for (int row = 0; row < variables.getRowCount(); row++)
                    values.put(String.valueOf(variables.getValueAt(row, 0)), String.valueOf(variables.getValueAt(row, 2)));
                assertEquals(String.valueOf((char)34) + "Frame" + (char)34, values.get("value"));
                assertTrue(values.get("util").startsWith("ch.framedev.simplejavautils.SimpleJavaUtils"));
                String cwd = values.get("cwd"); assertNotNull(cwd); assertEquals(root.toRealPath(), Path.of(cwd.substring(1, cwd.length() - 1)).toRealPath());
                assertTrue(Files.isRegularFile(expectedOutput));
                System.out.println(tool + " PROJECT DEBUG WITH SIMPLEJAVAUTILS, COMMONS-LANG, CLASS OUTPUT AND WORKING DIRECTORY VERIFIED");
                editor.actions.get("resume").actionPerformed(null);
                return null;
            });
            await(() -> !editor.actions.get("stopDebug").isEnabled());
        } finally { edt(() -> { editor.debugger.stop(); editor.dispose(); return null; }); }
    }

}
