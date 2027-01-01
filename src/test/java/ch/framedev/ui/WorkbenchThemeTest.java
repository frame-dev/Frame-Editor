package ch.framedev.ui;

import ch.framedev.config.Yaml;
import com.formdev.flatlaf.ui.FlatScrollBarUI;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import javax.swing.*;
import java.awt.*;
import java.nio.file.*;
import java.util.concurrent.atomic.AtomicReference;
import static org.junit.jupiter.api.Assertions.*;

class WorkbenchThemeTest {
    @Test void consistentScrollbarsAndRunActionsInCompactTools(@TempDir Path home) throws Exception {
        org.junit.jupiter.api.Assumptions.assumeFalse(GraphicsEnvironment.isHeadless());
        String original = System.getProperty("user.home");
        try {
            System.setProperty("user.home", home.toString());
            Yaml.install();
            var layout = Yaml.read(Yaml.HOME.resolve("layout.yml"));
            layout.data().put("toolbar", java.util.List.of("new", "open", "folder", "save", "run"));
            layout.save(Yaml.HOME.resolve("layout.yml"));
        } finally { System.setProperty("user.home", original); }
        var failure = new AtomicReference<Throwable>();
        SwingUtilities.invokeAndWait(() -> {
            Editor e = null;
            try {
                e = new Editor(new String[0]);
                e.setVisible(true);
                assertTrue(e.config.layout.list("toolbar").containsAll(java.util.List.of("run", "runProject", "runConfig", "debug")));
                var bar = e.getJMenuBar();
                var tools = java.util.Arrays.stream(bar.getComponents())
                        .filter(c -> c instanceof JMenu m && "Tools".equals(m.getText()))
                        .map(JMenu.class::cast).findFirst().orElseThrow();
                for (String id : java.util.List.of("run", "runProject", "runConfig", "debug")) {
                    Action action = e.actions.get(id);
                    assertTrue(java.util.Arrays.stream(tools.getMenuComponents())
                            .anyMatch(c -> c instanceof JMenuItem item && item.getAction() == action), id);
                }
                e.open(null);
                Color first = null;
                var detached = new JScrollPane(new JTextArea("long text ".repeat(80)));
                var detachedBar = detached.getHorizontalScrollBar();
                var detachedModel = detachedBar.getModel();
                Object previousDelegate = detachedBar.getUI();
                for (String name : java.util.List.of("Shades of Purple", "Light")) {
                    var theme = e.config.themes.values().stream()
                            .filter(t -> t.name().replace(" ", "").equalsIgnoreCase(name.replace(" ", "")))
                            .findFirst().orElseThrow();
                    e.apply(theme);
                    theme.refreshScrollbars(detached);
                    assertNotSame(previousDelegate, detachedBar.getUI(), "detached scrollbar must refresh with the theme");
                    assertSame(detachedModel, detachedBar.getModel());
                    previousDelegate = detachedBar.getUI();
                    var scroll = e.current().pane.getVerticalScrollBar();
                    assertInstanceOf(FlatScrollBarUI.class, scroll.getUI());
                    assertInstanceOf(FlatScrollBarUI.class, e.current().pane.getHorizontalScrollBar().getUI());
                    assertInstanceOf(FlatScrollBarUI.class, new JScrollPane().getHorizontalScrollBar().getUI());
                    assertEquals(false, UIManager.get("ScrollBar.showButtons"));
                    assertEquals(12, UIManager.getInt("ScrollBar.width"));
                    assertEquals(theme.color("sidebar"), UIManager.getColor("ScrollBar.track"));
                    Color thumb = UIManager.getColor("ScrollBar.thumb");
                    verifyPaintedBar(JScrollBar.VERTICAL, thumb, theme.color("sidebar"));
                    verifyPaintedBar(JScrollBar.HORIZONTAL, thumb, theme.color("sidebar"));
                    assertNotEquals(UIManager.getColor("ScrollBar.track"), thumb);
                    if(first != null) assertNotEquals(first, thumb);
                    first = thumb;
                }
                var project = Files.createDirectories(home.resolve("run-profile-project"));
                e.folder(project);
                var record = new ProjectTools.Profile("Fixture JVM version", "java", "-version", "", ".");
                var profilePath = Yaml.HOME.resolve("runs-" + java.util.UUID.nameUUIDFromBytes(project.toUri().toASCIIString().getBytes(java.nio.charset.StandardCharsets.UTF_8)) + ".json");
                Files.writeString(profilePath, new com.google.gson.Gson().toJson(java.util.List.of(record)));
                JMenu saved = RunConfigurations.savedMenu(e);
                saved.getMenuListeners()[0].menuSelected(new javax.swing.event.MenuEvent(saved));
                assertEquals("Fixture JVM version", saved.getItem(0).getText());
                saved.getItem(0).doClick();
                // Run validation is asynchronous; let Swing process the validated launch callback.
                // A bounded nested loop preserves the actual menu->terminal assertion without blocking the EDT.
                if (e.terminals.getTabCount() == 0) {
                    Editor editor = e;
                    var loop = Toolkit.getDefaultToolkit().getSystemEventQueue().createSecondaryLoop();
                    long deadline = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(12);
                    Timer poll = new Timer(25, event -> {
                        if (editor.terminals.getTabCount() > 0 || System.nanoTime() >= deadline) {
                            ((Timer) event.getSource()).stop();
                            loop.exit();
                        }
                    });
                    poll.start();
                    try { loop.enter(); } finally { poll.stop(); }
                }
                assertTrue(e.terminals.getTabCount() > 0, "Saved configuration should run directly from the menu");
            } catch(Throwable ex) { failure.set(ex); }
            finally { if(e != null) e.dispose(); }
        });
        if (failure.get() != null) throw new AssertionError(failure.get());
    }
    /** Verify rendered pixels, not only the value stored in UIManager. */
    private static void verifyPaintedBar(int orientation, Color thumb, Color track) {
        var bar = new JScrollBar(orientation, 0, 30, 0, 100);
        bar.setSize(orientation == JScrollBar.VERTICAL ? 12 : 160,
                orientation == JScrollBar.VERTICAL ? 160 : 12);
        bar.doLayout();
        var image = new java.awt.image.BufferedImage(bar.getWidth(), bar.getHeight(),
                java.awt.image.BufferedImage.TYPE_INT_ARGB);
        var graphics = image.createGraphics();
        try { bar.printAll(graphics); } finally { graphics.dispose(); }
        int thumbPixels = 0, trackPixels = 0;
        for (int y = 0; y < image.getHeight(); y++) for (int x = 0; x < image.getWidth(); x++) {
            int rgb = image.getRGB(x, y);
            if (rgb == thumb.getRGB()) thumbPixels++;
            if (rgb == track.getRGB()) trackPixels++;
        }
        assertTrue(thumbPixels > 20, "themed thumb was not drawn: " + orientation);
        assertTrue(trackPixels > 20, "themed track was not drawn: " + orientation);
    }}
