package ch.framedev.ui;

import ch.framedev.config.MemorySettings;
import org.junit.jupiter.api.*;
import javax.swing.*;
import java.awt.*;
import java.lang.reflect.Field;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import static org.junit.jupiter.api.Assertions.*;

class MemoryIndicatorLifecycleTest {
    private static void edt(Runnable action) throws Exception {
        var task=new FutureTask<Void>(action,null);
        SwingUtilities.invokeAndWait(task);
        task.get(10,TimeUnit.SECONDS);
    }

    private static Timer timer(MemoryIndicator meter) {
        try {
            Field f=MemoryIndicator.class.getDeclaredField("timer");
            f.setAccessible(true);
            return (Timer)f.get(meter);
        } catch (ReflectiveOperationException e) { throw new AssertionError(e); }
    }

    @Test void hiddenAncestorStopsSamplingAndRestoreRefreshesImmediately() throws Exception {
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless());
        edt(()->{
            var frame=new JFrame();
            var panel=new JPanel();
            var meter=new MemoryIndicator(null);
            var t=timer(meter);
            String old=System.getProperty(MemorySettings.WARNING_PROPERTY);
            try {
                assertFalse(t.isRunning());
                panel.add(meter); frame.add(panel); frame.pack(); frame.setVisible(true);
                assertTrue(t.isRunning());
                panel.setVisible(false);
                assertFalse(t.isRunning(),"Hidden ancestor must stop the periodic timer");
                System.setProperty(MemorySettings.WARNING_PROPERTY,"test-visible-refresh");
                panel.setVisible(true);
                assertTrue(t.isRunning());
                assertTrue(meter.getToolTipText().contains("test-visible-refresh"),"Restore refreshes synchronously");
                frame.setVisible(false);
                assertFalse(t.isRunning());
                frame.setVisible(true);
                assertTrue(t.isRunning());
            } finally {
                if(old==null)System.clearProperty(MemorySettings.WARNING_PROPERTY);
                else System.setProperty(MemorySettings.WARNING_PROPERTY,old);
                frame.dispose();
            }
            assertFalse(t.isRunning());
        });
    }

    @Test void removedIndicatorDoesNotRetainWindowStateListener() throws Exception {
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless());
        edt(()->{
            var first=new JFrame();
            var second=new JFrame();
            var meter=new MemoryIndicator(null);
            var t=timer(meter);
            int initial=first.getWindowStateListeners().length;
            int other=second.getWindowStateListeners().length;
            try {
                first.add(meter);first.pack();first.setVisible(true);
                assertEquals(initial+1,first.getWindowStateListeners().length);
                first.remove(meter);
                assertFalse(t.isRunning());
                assertEquals(initial,first.getWindowStateListeners().length);
                second.add(meter);second.pack();second.setVisible(true);
                assertTrue(t.isRunning());
                assertEquals(other+1,second.getWindowStateListeners().length);
                second.dispose();
                assertFalse(t.isRunning());
                assertEquals(other,second.getWindowStateListeners().length);
            } finally { first.dispose();second.dispose(); }
        });
    }
}
