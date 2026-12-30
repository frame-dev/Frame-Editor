package ch.framedev.ui;

import org.junit.jupiter.api.Test;
import javax.swing.*;
import java.util.concurrent.atomic.AtomicReference;
import static org.junit.jupiter.api.Assertions.*;

class BufferedConsoleTest {
    @Test void burstOutputIsBoundedCoalescedAndOldRunsCannotLeak() throws Exception {
        var ref = new AtomicReference<BufferedConsole>();
        var text = new AtomicReference<JTextArea>();
        SwingUtilities.invokeAndWait(() -> {
            var area = new JTextArea();
            text.set(area);
            var console = new BufferedConsole(area);
            ref.set(console);
            console.reset(1, "");
            // The EDT is busy, just as when the editor is laying out a large project.
            var producer = Thread.startVirtualThread(() -> {
                for (int i = 0; i < 50_000; i++) console.append(1, "0123456789abcdef\n");
                console.append(1, "LAST-LINE\n");
            });
            try { producer.join(); }
            catch (InterruptedException e) { throw new AssertionError(e); }
            assertEquals(0, area.getDocument().getLength());
        });
        SwingUtilities.invokeAndWait(() -> {
            var area = text.get();
            assertTrue(area.getDocument().getLength() <= BufferedConsole.LIMIT);
            assertTrue(area.getText().startsWith("[Earlier output truncated]"));
            assertTrue(area.getText().endsWith("LAST-LINE\n"));
            ref.get().append(1, "OLD-PENDING");
            ref.get().reset(2, "");
            ref.get().append(1, "STALE");
            ref.get().append(2, "NEW");
        });
        SwingUtilities.invokeAndWait(() -> assertEquals("NEW", text.get().getText()));
    }
}