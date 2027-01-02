package ch.framedev.ui;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Assumptions;
import javax.swing.SwingUtilities;
import java.awt.GraphicsEnvironment;
import static org.junit.jupiter.api.Assertions.*;

class DownloadProgressUiTest {
    @Test void showsActualTransferAndClearsFinishedTask() throws Exception {
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless());
        var editor=DiagnosticsViewTest.edt(()->{var e=new Editor(new String[0]);e.config.settings.data().put("languageServers",false);return e;});
        Object task=new Object();
        try {
            DiagnosticsViewTest.edt(()->{editor.toolSetupStarted(task,"Java");return null;});
            editor.toolSetupProgress(task,"Downloading 50% (1.0 MiB / 2.0 MiB)");
            DiagnosticsViewTest.edt(()->{
                assertTrue(editor.toolSetupStatus.isVisible());
                assertTrue(editor.toolSetupStatus.getText().contains("50%"));
                assertTrue(editor.toolSetupStatus.getToolTipText().contains("1.0 MiB / 2.0 MiB"));
                editor.toolSetupFinished(task);
                assertFalse(editor.toolSetupStatus.isVisible());
                return null;
            });
            editor.toolSetupProgress(task,"stale");
            DiagnosticsViewTest.edt(()->{assertFalse(editor.toolSetupStatus.isVisible());return null;});
        } finally { SwingUtilities.invokeAndWait(editor::dispose); }
    }
}