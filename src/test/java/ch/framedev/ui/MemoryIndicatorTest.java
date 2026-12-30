package ch.framedev.ui;

import org.junit.jupiter.api.Test;
import javax.swing.SwingUtilities;
import static org.junit.jupiter.api.Assertions.*;

class MemoryIndicatorTest {
    @Test void reportsActualHeapAndDocumentsScope() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var indicator = new MemoryIndicator(null);
            indicator.refresh();
            assertTrue(indicator.getText().matches("Heap [0-9]+/[0-9]+ MiB.*"));
            assertTrue(indicator.getToolTipText().contains("committed"));
            assertTrue(indicator.getToolTipText().contains("Excludes separate language servers"));
            assertEquals("frameMemoryIndicator", indicator.getName());
        });
    }
}
