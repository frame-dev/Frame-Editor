package ch.framedev.ui;

import ch.framedev.config.MemorySettings;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import javax.swing.*;
import java.awt.*;
import java.nio.file.*;
import java.util.concurrent.*;
import static org.junit.jupiter.api.Assertions.*;

class MemoryUiLaunchTest {
    private static <T> T edt(Callable<T> operation) throws Exception {
        var task = new FutureTask<>(operation);
        SwingUtilities.invokeAndWait(task);
        return task.get();
    }

    private static java.util.List<Component> descendants(Component root) {
        var components = new java.util.ArrayList<Component>();
        components.add(root);
        if (root instanceof Container parent)
            for (Component child : parent.getComponents()) components.addAll(descendants(child));
        return components;
    }

    @Test void opensMemorySettingsAndPersistsPreference(@TempDir Path temporaryHome) throws Exception {
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless());
        String previous = System.getProperty("user.home");
        System.setProperty("user.home", temporaryHome.toString());
        Editor editor = null;
        try {
            editor = edt(() -> {
                var e = new Editor(new String[0]);
                e.config.servers.clear();
                e.setVisible(true);
                return e;
            });
            var e = editor;
            edt(() -> {
                var indicator = descendants(e).stream().filter(c -> "frameMemoryIndicator".equals(c.getName()))
                        .map(c -> (JButton)c).findFirst().orElseThrow();
                assertTrue(indicator.getText().contains("Heap"));
                SwingUtilities.invokeLater(indicator::doClick);
                return null;
            });
            JDialog memory = null;
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(15);
            do {
                memory = edt(() -> java.util.Arrays.stream(Window.getWindows())
                        .filter(window -> window instanceof JDialog dialog && dialog.isShowing()
                                && dialog.getTitle().equals("Memory settings"))
                        .map(window -> (JDialog)window).findFirst().orElse(null));
                if (memory != null) break;
                Thread.sleep(50);
            } while (System.nanoTime() < deadline);
            assertNotNull(memory);
            var dialog = memory;
            edt(() -> {
                var controls = descendants(dialog);
                var automatic = controls.stream().filter(c -> c instanceof JCheckBox check && check.getText().startsWith("Automatic")).map(c -> (JCheckBox)c).findFirst().orElseThrow();
                assertTrue(automatic.isSelected());
                automatic.doClick();
                var maximum = controls.stream().filter(c -> "frameMaximumHeapMib".equals(c.getName())).map(c -> (JSpinner)c).findFirst().orElseThrow();
                assertTrue(maximum.isEnabled());
                maximum.setValue(512);
                var save = controls.stream().filter(c -> c instanceof JButton button && button.getText().equals("Save for next startup")).map(c -> (JButton)c).findFirst().orElseThrow();
                save.doClick();
                assertFalse(dialog.isShowing());
                assertTrue(e.status.getText().contains("Restart"));
                return null;
            });
            assertEquals(512, MemorySettings.configuredHeap().orElseThrow());
            assertTrue(Files.readString(temporaryHome.resolve(".framedev/editor/max-heap-mib.txt")).contains("512"));
            System.out.println("MEMORY STATUS BUTTON AND SETTINGS PREFERENCE VERIFIED");
        } finally {
            if (editor != null) {
                var e = editor;
                edt(() -> { e.dispose(); return null; });
            }
            System.setProperty("user.home", previous);
        }
    }
}
