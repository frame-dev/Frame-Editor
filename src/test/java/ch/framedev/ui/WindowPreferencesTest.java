package ch.framedev.ui;

import static org.junit.jupiter.api.Assertions.*;
import ch.framedev.config.Yaml;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import javax.swing.*;
import java.awt.*;
import java.awt.event.*;
import java.nio.file.*;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

class WindowPreferencesTest {
    @TempDir static Path home;
    @TempDir Path temporary;
    private static String originalHome;

    @BeforeAll static void setup() throws Exception {
        originalHome = System.getProperty("user.home");
        System.setProperty("user.home", home.toString());
        Yaml.install();
    }
    @AfterAll static void restoreHome() { System.setProperty("user.home", originalHome); }

    @BeforeEach void isolated() throws Exception {
        Files.deleteIfExists(Yaml.HOME.resolve(WindowPreferences.FILE));
        try (var input = Yaml.openResource("settings.yml")) {
            Files.copy(input, Yaml.HOME.resolve("settings.yml"), StandardCopyOption.REPLACE_EXISTING);
        }
        Path settings = Yaml.HOME.resolve("settings.yml");
        Files.writeString(settings, Files.readString(settings).replace("autoUpdateLanguageServers: true",
                "autoUpdateLanguageServers: false"));
    }

    private static final Dimension MINIMUM = new Dimension(500, 350);
    private static final WindowPreferences.Display PRIMARY = new WindowPreferences.Display("primary",
            new Rectangle(0, 0, 1920, 1040), 1, 1);
    private static final WindowPreferences.Display LEFT = new WindowPreferences.Display("left",
            new Rectangle(-1707, 20, 1707, 920), 1.5, 1.5);

    private static WindowPreferences.State state(Rectangle window, boolean maximized, int editor, int explorer,
                                                   int terminal, WindowPreferences.Display monitor) {
        Rectangle area = monitor.workArea();
        return new WindowPreferences.State(1, window.x, window.y, window.width, window.height, maximized,
                editor, explorer, terminal, monitor.id(), area.x, area.y, area.width, area.height,
                monitor.scaleX(), monitor.scaleY());
    }

    static boolean restoredNativeBoundsMatch(Rectangle expected, Rectangle actual, boolean linux) {
        // Native Linux window managers can round the decorated window origin by
        // one logical pixel even when the saved client geometry is exact.
        // Never tolerate a size mismatch or more than one pixel per coordinate.
        int tolerance = linux ? 1 : 0;
        return expected.getSize().equals(actual.getSize())
                && Math.abs((long) expected.x - actual.x) <= tolerance
                && Math.abs((long) expected.y - actual.y) <= tolerance;
    }

    @Test void nativeRestoreRequiresExactSizeAndOnlyLinuxOnePixelPositionTolerance() {
        Rectangle expected = new Rectangle(45, 40, 850, 620);
        assertTrue(restoredNativeBoundsMatch(expected, new Rectangle(46, 41, 850, 620), true));
        assertTrue(restoredNativeBoundsMatch(expected, new Rectangle(44, 39, 850, 620), true));
        assertFalse(restoredNativeBoundsMatch(expected, new Rectangle(47, 40, 850, 620), true));
        assertFalse(restoredNativeBoundsMatch(expected, new Rectangle(45, 42, 850, 620), true));
        assertFalse(restoredNativeBoundsMatch(expected, new Rectangle(45, 40, 849, 620), true));
        assertFalse(restoredNativeBoundsMatch(expected, new Rectangle(45, 40, 842, 615), true));
        assertFalse(restoredNativeBoundsMatch(expected, new Rectangle(46, 41, 850, 620), false));
        assertTrue(restoredNativeBoundsMatch(expected, expected, false));
    }

    @Test void exactMonitorAndNegativeCoordinates() {
        var wanted = new Rectangle(-1650, 85, 1000, 700);
        var state = state(wanted, false, 4, -2, 285, LEFT);
        var result = WindowPreferences.place(state, new Rectangle(100, 100, 800, 500),
                List.of(PRIMARY, LEFT), "primary", MINIMUM);
        assertEquals(wanted, result.bounds());
        assertEquals("left", result.display().id());
    }

    @Test void removedMonitorCentersAndDpiChangeClamps() {
        var from = state(new Rectangle(-1650, 80, 1450, 860), true, 4, 3, 320, LEFT);
        var small = new WindowPreferences.Display("primary", new Rectangle(0, 24, 1280, 696), 1, 1);
        var removed = WindowPreferences.place(from, new Rectangle(100, 100, 800, 500),
                List.of(small), "primary", MINIMUM);
        assertTrue(small.workArea().contains(removed.bounds()), removed.bounds().toString());
        assertEquals("primary", removed.display().id());
        assertEquals(new Dimension(1280, 696), removed.bounds().getSize());
        var moved = new WindowPreferences.Display("left", new Rectangle(1920, 30, 1200, 690), 2, 2);
        var dpi = WindowPreferences.place(from, new Rectangle(100, 100, 800, 500),
                List.of(PRIMARY, moved), "primary", MINIMUM);
        assertTrue(moved.workArea().contains(dpi.bounds()));
        assertEquals("left", dpi.display().id());
        assertEquals(new Dimension(1200, 690), dpi.bounds().getSize());
        assertEquals(new Rectangle(40, 22, 300, 200), WindowPreferences.clamp(
                new Rectangle(1000, -40, 900, 500), new Rectangle(40, 22, 300, 200), MINIMUM));
    }

    @Test void partiallyOffscreenAndUnknownOldMonitor() {
        var old = new WindowPreferences.Display("unplugged-id", new Rectangle(1000, 0, 2000, 1200), 1, 1);
        var from = state(new Rectangle(1500, 900, 850, 600), false, 0, 0, 250, old);
        var placement = WindowPreferences.place(from, new Rectangle(100, 100, 800, 500),
                List.of(PRIMARY, LEFT), "primary", MINIMUM);
        assertEquals("primary", placement.display().id());
        assertEquals(new Rectangle(1070, 440, 850, 600), placement.bounds());
    }

    @Test void nativeCascadeRepairIsLimitedToExactOffsetAndUnchangedDimensions() {
        Rectangle saved = new Rectangle(3853, 489, 850, 620);
        assertTrue(WindowPreferences.nativeCascade(saved, new Rectangle(3821, 457, 850, 620)));
        assertFalse(WindowPreferences.nativeCascade(saved, new Rectangle(3853, 489, 850, 620)));
        assertFalse(WindowPreferences.nativeCascade(saved, new Rectangle(3821, 457, 900, 620)));
        assertFalse(WindowPreferences.nativeCascade(saved, new Rectangle(3821, 490, 850, 620)));
        assertFalse(WindowPreferences.nativeCascade(saved, new Rectangle(3780, 433, 850, 620)));
    }
    @Test void kdeWaylandDetectionDoesNotEnableOtherCompositors() {
        assertTrue(WindowPreferences.isKdeWayland("KDE", "wayland"));
        assertTrue(WindowPreferences.isKdeWayland("Plasma:KDE", "WAYLAND"));
        assertFalse(WindowPreferences.isKdeWayland("KDE", "x11"));
        assertFalse(WindowPreferences.isKdeWayland("GNOME", "wayland"));
        assertFalse(WindowPreferences.isKdeWayland(null, "wayland"));
        assertFalse(WindowPreferences.isKdeWayland("KDE", null));
    }
    @Test void atomicPreferencesAndCorruptionFallback() throws Exception {
        Path file = temporary.resolve(WindowPreferences.FILE);
        var first = state(new Rectangle(-1450, 120, 900, 600), true, 6, -4, 300, LEFT);
        WindowPreferences.write(file, first);
        assertEquals(first, WindowPreferences.read(file));
        var second = state(new Rectangle(100, 120, 800, 600), false, 3, 2, 345, PRIMARY);
        WindowPreferences.write(file, second);
        assertEquals(second, WindowPreferences.read(file));
        try (var files = Files.list(temporary)) {
            assertEquals(List.of(file), files.toList(), "atomic state writes must not leave temporary files");
        }
        Files.writeString(file, "{invalid json");
        assertNull(WindowPreferences.read(file));
        Files.writeString(file, "{\"version\":1,\"width\":-100,\"height\":100}");
        assertNull(WindowPreferences.read(file));
        Zoom zoom = new Zoom();
        zoom.restore(Integer.MAX_VALUE);
        assertEquals(72, zoom.size(15));
        zoom.restore(Integer.MIN_VALUE);
        assertEquals(8, zoom.size(15));
        zoom.reset();
        assertEquals(15, zoom.size(15));
    }

    @Test void realEditorPersistsGeometryZoomAndCollapsedDock() throws Exception {
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless());
        var displays = WindowPreferences.displays();
        Assumptions.assumeFalse(displays.isEmpty());
        var screen = displays.stream().filter(d -> d.id().equals(WindowPreferences.primaryId()))
                .findFirst().orElse(displays.getFirst());
        var work = screen.workArea();
        Assumptions.assumeTrue(work.width >= 650 && work.height >= 470);
        Rectangle wanted = WindowPreferences.clamp(new Rectangle(work.x + 45, work.y + 40,
                850, 620), work, MINIMUM);
        Path file = Yaml.HOME.resolve(WindowPreferences.FILE);
        Path configuration = Yaml.HOME.resolve("settings.yml");
        var first = new AtomicReference<Editor>();
        var reopened = new AtomicReference<Editor>();
        var normal = new AtomicReference<Rectangle>();
        var terminalHeight = new AtomicReference<Integer>();
        var expectedEditorFont = new AtomicReference<Integer>();
        var expectedExplorerFont = new AtomicReference<Integer>();
        boolean maximizeSupported = Toolkit.getDefaultToolkit().isFrameStateSupported(Frame.MAXIMIZED_BOTH);
        try {
            SwingUtilities.invokeAndWait(() -> {
                try {
                    Editor editor = new Editor(new String[0]);
                    first.set(editor);
                    editor.setAutoRequestFocus(false);
                    editor.setBounds(wanted);
                    editor.open(null);
                    editor.setVisible(true);
                } catch (Exception ex) { throw new AssertionError(ex); }
            });
            // Native mapping can report transient client dimensions before the
            // compositor honors setBounds. Wait for the requested size; native initial placement may cascade.
            long mappedDeadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
            var mapped = new AtomicReference<Rectangle>();
            do {
                SwingUtilities.invokeAndWait(() -> mapped.set(first.get().getBounds()));
                if (wanted.getSize().equals(mapped.get().getSize())) break;
                Thread.sleep(40);
            } while (System.nanoTime() < mappedDeadline);
            assertEquals(wanted.getSize(), mapped.get().getSize(), "native window did not reach requested size");
            SwingUtilities.invokeAndWait(() -> {
                try {
                    Editor editor = first.get();
                    editor.validate();
                    var tree = (JTree) editor.explorer.getViewport().getView();
                    var area = editor.current().area;
                    int editorBase = area.getFont().getSize(), treeBase = tree.getFont().getSize();
                    wheel(area, -4);
                    wheel(tree, -3);
                    expectedEditorFont.set(editorBase + 4);
                    expectedExplorerFont.set(treeBase + 3);
                    assertEquals(expectedEditorFont.get(), area.getFont().getSize());
                    assertEquals(expectedExplorerFont.get(), tree.getFont().getSize());
                    editor.showTerminal(true);
                    editor.validate();
                    int desiredDock = Math.min(214, editor.workspace.getHeight() - 100);
                    editor.workspace.setDividerLocation(editor.workspace.getHeight() - editor.workspace.getDividerSize()
                            - editor.workspace.getInsets().bottom - desiredDock);
                    editor.validate();
                    terminalHeight.set(editor.terminalHeightPreference());
                    assertTrue(terminalHeight.get() >= 98);
                    editor.showTerminal(false);
                    editor.showTerminal(true);
                    editor.validate();
                    assertEquals(terminalHeight.get(), editor.terminalHeightPreference(), "collapse/reopen must retain exact height");
                    editor.showTerminal(false);
                    normal.set(editor.getBounds());
                    editor.apply(editor.config.themes.get("Light"));
                    editor.reload();
                    assertEquals(normal.get(), editor.getBounds(), "theme/config reload must not reset window geometry");
                    assertEquals(expectedEditorFont.get(), editor.current().area.getFont().getSize());
                    assertEquals(expectedExplorerFont.get(), ((JTree) editor.explorer.getViewport().getView()).getFont().getSize());
                } catch (Exception ex) { throw new AssertionError(ex); }
            });
            long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
            WindowPreferences.State saved = null;
            while (System.nanoTime() < end) {
                saved = WindowPreferences.read(file);
                if (saved != null && saved.bounds().equals(normal.get()) && saved.editorZoom() == 4
                        && saved.explorerZoom() == 3 && saved.terminalHeight() == terminalHeight.get()) break;
                Thread.sleep(50);
            }
            assertNotNull(saved, "Debounced preferences never reached disk");
            assertEquals(normal.get(), saved.bounds());
            assertEquals(4, saved.editorZoom());
            assertEquals(3, saved.explorerZoom());
            assertEquals(terminalHeight.get(), saved.terminalHeight());
            if (maximizeSupported) {
                SwingUtilities.invokeAndWait(() -> first.get().setExtendedState(Frame.MAXIMIZED_BOTH));
                SwingUtilities.invokeAndWait(() -> {});
            }
            SwingUtilities.invokeAndWait(() ->
                    first.get().dispatchEvent(new WindowEvent(first.get(), WindowEvent.WINDOW_CLOSING)));
            var closed = WindowPreferences.read(file);
            assertNotNull(closed);
            assertEquals(normal.get(), closed.bounds(), "maximization must not overwrite normal bounds");
            assertEquals(maximizeSupported, closed.maximized());
            assertTrue(Files.readString(configuration).contains("width: 1120"));
            assertTrue(Files.readString(configuration).contains("height: 740"));

            SwingUtilities.invokeAndWait(() -> {
                try {
                    Editor editor = new Editor(new String[0]);
                    reopened.set(editor);
                    editor.setAutoRequestFocus(false);
                    assertEquals(maximizeSupported, (editor.getExtendedState() & Frame.MAXIMIZED_BOTH) == Frame.MAXIMIZED_BOTH);
                    if (!maximizeSupported) assertEquals(normal.get(), editor.getBounds());
                    assertEquals(4, editor.zoom.offset());
                    assertEquals(3, editor.explorer.zoomOffset());
                    assertEquals(terminalHeight.get(), editor.terminalHeightPreference());
                    editor.open(null);
                    assertEquals(expectedEditorFont.get(), editor.current().area.getFont().getSize());
                    assertEquals(expectedExplorerFont.get(), ((JTree) editor.explorer.getViewport().getView()).getFont().getSize());
                    editor.setVisible(true);
                    if (maximizeSupported) editor.setExtendedState(Frame.NORMAL);
                    editor.validate();
                } catch (Exception ex) { throw new AssertionError(ex); }
            });
            // On some native window managers the restored normal bounds arrive
            // asynchronously after leaving maximized state.
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3);
            var actual = new AtomicReference<Rectangle>();
            do {
                SwingUtilities.invokeAndWait(() -> actual.set(reopened.get().getBounds()));
                if (restoredNativeBoundsMatch(normal.get(), actual.get(), ch.framedev.config.Platform.LINUX)) break;
                Thread.sleep(40);
            } while (System.nanoTime() < deadline);
            assertTrue(restoredNativeBoundsMatch(normal.get(), actual.get(), ch.framedev.config.Platform.LINUX),
                    "expected "+normal.get()+" but was "+actual.get());
            // First equality can be AWT's tentative bounds before the window
            // manager completes its asynchronous initial native transition.
            Thread.sleep(350);
            SwingUtilities.invokeAndWait(() -> actual.set(reopened.get().getBounds()));
            assertTrue(restoredNativeBoundsMatch(normal.get(), actual.get(), ch.framedev.config.Platform.LINUX),
                    "settled native restore must preserve saved bounds: expected "+normal.get()+" but was "+actual.get());
            // A later normal resize must not get overridden by startup restore.
            Dimension laterSize = new Dimension(normal.get().width - 70, normal.get().height - 40);
            SwingUtilities.invokeAndWait(() -> reopened.get().setSize(laterSize));
            deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3);
            do {
                SwingUtilities.invokeAndWait(() -> actual.set(reopened.get().getBounds()));
                if (laterSize.equals(actual.get().getSize())) break;
                Thread.sleep(40);
            } while (System.nanoTime() < deadline);
            assertEquals(laterSize, actual.get().getSize());
            Thread.sleep(650);
            SwingUtilities.invokeAndWait(() -> actual.set(reopened.get().getBounds()));
            assertEquals(laterSize, actual.get().getSize(), "startup repair must not force later resizes");
            // Explicit edits to configured default dimensions still take effect;
            // routine theme/reload above must not accidentally apply them.
            int chosenWidth = Math.min(900, work.width);
            int chosenHeight = Math.min(580, work.height);
            String edited = Files.readString(configuration).replace("width: 1120", "width: " + chosenWidth)
                    .replace("height: 740", "height: " + chosenHeight);
            Files.writeString(configuration, edited);
            SwingUtilities.invokeAndWait(() -> {
                reopened.get().reload();
                assertEquals(new Dimension(chosenWidth, chosenHeight), reopened.get().getSize());
            });
            System.out.println("WINDOW NORMAL BOUNDS / MAXIMIZE / EDITOR + EXPLORER ZOOM / DOCK HEIGHT REOPEN VERIFIED");
        } finally {
            SwingUtilities.invokeAndWait(() -> {
                if (reopened.get() != null) reopened.get().dispose();
                if (first.get() != null && first.get().isDisplayable()) first.get().dispose();
            });
        }
    }

    private static void wheel(Component component, int steps) {
        component.dispatchEvent(new MouseWheelEvent(component, MouseEvent.MOUSE_WHEEL, System.currentTimeMillis(),
                InputEvent.CTRL_DOWN_MASK, 30, 30, 0, false, MouseWheelEvent.WHEEL_UNIT_SCROLL, 3, steps));
    }
}
