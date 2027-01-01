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
    @Test void splitAnsiSequencesAreRemovedAndSelectionSurvivesStreaming()throws Exception{
        var console=new AtomicReference<BufferedConsole>();var text=new AtomicReference<JTextArea>();
        SwingUtilities.invokeAndWait(()->{
            var area=new JTextArea();text.set(area);var buffer=new BufferedConsole(area);console.set(buffer);
            buffer.reset(1,"");
            buffer.append(1,"start \u001b[3");
            buffer.append(1,"1mRED\u001b[0m\r");
            buffer.append(1,"\n\u001b]0;hidden-title");
            buffer.append(1,"\u001b\\end\u0000");
        });
        SwingUtilities.invokeAndWait(()->{
            assertEquals("start RED\nend",text.get().getText());
            text.get().select(6,9);
            console.get().append(1,"\nmore");
        });
        SwingUtilities.invokeAndWait(()->{
            assertEquals("RED",text.get().getSelectedText());
            assertTrue(text.get().getText().endsWith("\nmore"));
        });
    }
}