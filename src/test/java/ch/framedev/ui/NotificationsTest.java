package ch.framedev.ui;

import ch.framedev.config.Yaml;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import javax.swing.*;
import java.awt.*;
import java.nio.file.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import static org.junit.jupiter.api.Assertions.*;

class NotificationsTest {
    @Test void editorAlertsAreActionableCoalescedAndDoNotBlockTyping(@TempDir Path root) throws Exception {
        org.junit.jupiter.api.Assumptions.assumeFalse(GraphicsEnvironment.isHeadless());
        String original = System.getProperty("user.home");
        try {
            System.setProperty("user.home", root.resolve("home").toString());
            Yaml.install();
            var preferences = Yaml.read(Yaml.HOME.resolve("settings.yml"));
            preferences.data().put("autoUpdateLanguageServers", false);
            preferences.save(Yaml.HOME.resolve("settings.yml"));
        } finally { System.setProperty("user.home", original); }
        var file = root.resolve("demo.py");
        Files.writeString(file, "print('hello')\n");
        var failure = new AtomicReference<Throwable>();
        SwingUtilities.invokeAndWait(() -> {
            Editor e = null;
            try {
                e = new Editor(new String[0]);
                e.folder(root);
                e.setVisible(true);
                e.open(file);
                var d = e.current();
                assertNotNull(d);
                assertTrue(e.notifications.history().stream().anyMatch(n -> n.title().contains("Python") && n.action() != null),
                        "Missing language support prompts must include an action");
                var icon = e.location.getIcon();
                int count = e.notifications.history().size();
                for (int i = 0; i < 100; i++) d.area.setCaretPosition(i % d.area.getDocument().getLength());
                assertSame(icon, e.location.getIcon(), "Caret motion should not replace the file icon");
                assertEquals(count, e.notifications.history().size(), "Caret motion should not repeat notifications");
                var calls = new AtomicInteger();
                e.notifyUser("Fixture", "Server crashed. Reconnect available.", true, "Restart", calls::incrementAndGet);
                e.notifyUser("Fixture", "Server crashed. Reconnect available.", true, "Restart", calls::incrementAndGet);
                assertEquals(2, e.notifications.history().getFirst().repeats());
                var card = java.util.Arrays.stream(e.getLayeredPane().getComponents())
                        .filter(c -> "frameNotification".equals(c.getName())).findFirst().orElseThrow();
                assertTrue(card.isVisible());
                assertTrue(e.current().area.isEditable());
                d.area.append("x");
                assertTrue(d.area.getText().endsWith("x"));
                button((Container)card, "Restart").doClick();
                assertEquals(1, calls.get());
                assertFalse(card.isVisible());
                e.actions.get("notifications").actionPerformed(null);
                var right=e.terminals.docks.group(DockManager.Position.RIGHT);
                assertTrue(right.getTabCount()>0);
                var notificationCenter=(Container)right.getSelectedComponent();
                int before=e.notifications.history().size();
                var remove=button(notificationCenter,"×");assertNotNull(remove);remove.doClick();
                assertEquals(before-1,e.notifications.history().size());
                button(notificationCenter,"Clear all").doClick();
                assertTrue(e.notifications.history().isEmpty());
            } catch(Throwable ex) { failure.set(ex); }
            finally { if(e != null) e.dispose(); }
        });
        if (failure.get() != null) throw new AssertionError(failure.get());
    }

    private static JButton button(Container parent, String title) {
        for (var child : parent.getComponents()) {
            if (child instanceof JButton b && title.equals(b.getText())) return b;
            if (child instanceof Container c) {
                JButton found = button(c, title);
                if (found != null) return found;
            }
        }
        return null;
    }
}
