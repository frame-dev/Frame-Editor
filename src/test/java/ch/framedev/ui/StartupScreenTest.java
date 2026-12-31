package ch.framedev.ui;

import java.awt.*;
import java.util.concurrent.FutureTask;
import javax.swing.*;
import org.junit.jupiter.api.*;
import static org.junit.jupiter.api.Assertions.*;

class StartupScreenTest {
    @Test void displaysOnlyCompletedPhasesAndDisposes() throws Exception {
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless());
        var task = new FutureTask<Void>(() -> {
            try (var screen = StartupScreen.open()) {
                assertNotNull(screen);
                var window=screen.window();
                assertTrue(window.isShowing());
                assertFalse(window.getFocusableWindowState());
                var bar=(JProgressBar)find(window,"startupProgress");
                var label=(JLabel)find(window,"startupPhase");
                var count=(JLabel)find(window,"startupProgressCount");
                assertEquals(0,bar.getValue());
                screen.phase(1,"Restoring workspace...");
                assertEquals(1,bar.getValue());
                assertEquals("Restoring workspace...",label.getText());
                assertEquals("1 / 3",count.getText());
                assertThrows(IllegalArgumentException.class,()->screen.phase(0,"backwards"));
                screen.phase(2,"Opening editor...");
                assertEquals(2,bar.getValue());
                screen.phase(3,"Ready");
                assertEquals(bar.getMaximum(),bar.getValue());
                screen.close();
                assertFalse(window.isDisplayable());
            }
            return null;
        });
        SwingUtilities.invokeAndWait(task);
        task.get(15,java.util.concurrent.TimeUnit.SECONDS);
    }
    private static Component find(Container parent,String name) {
        for (var child:parent.getComponents()) {
            if (name.equals(child.getName())) return child;
            if (child instanceof Container container) {
                var match=find(container,name);
                if (match!=null) return match;
            }
        }
        return null;
    }
}
