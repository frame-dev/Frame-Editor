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

    private static void await(Callable<Boolean> condition) throws Exception {
        long deadline = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(45);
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
            e.current().area.setCaretPosition(e.current().area.getLineStartOffset(4));
            e.actions.get("breakpoint").actionPerformed(null);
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
                stack.setSelectedIndex(1);
                assertEquals(entry.toRealPath(), editor.current().path);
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
}
