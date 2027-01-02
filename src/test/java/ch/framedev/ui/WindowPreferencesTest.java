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
        String floatingTitle="Frame geometry fixture "+ProcessHandle.current().pid();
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
                    if(hyprland())editor.setTitle(floatingTitle);
                    editor.setVisible(true);
                } catch (Exception ex) { throw new AssertionError(ex); }
            });
            if(hyprland()) {
                setFixtureFloating(floatingTitle,true);
                // Hyprland owns tiled bounds. Request the exact rectangle again only
                // after this test-owned window enters floating mode.
                SwingUtilities.invokeAndWait(()->first.get().setBounds(wanted));
            }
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
                    if(hyprland())editor.setTitle(floatingTitle);
                    editor.setVisible(true);
                    if (maximizeSupported && !hyprland()) editor.setExtendedState(Frame.NORMAL);
                    editor.validate();
                } catch (Exception ex) { throw new AssertionError(ex); }
            });
            if(hyprland()){
                setFixtureFloating(floatingTitle,true);
                if(maximizeSupported)SwingUtilities.invokeAndWait(()->reopened.get().setExtendedState(Frame.NORMAL));
            }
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


    /** Hyprland's tiler owns its client dimensions. The exact-geometry fixture
     * changes only its own native test window, never global compositor rules. */
    private static boolean hyprland(){
        return "wayland".equalsIgnoreCase(System.getenv("XDG_SESSION_TYPE"))
                && System.getenv("HYPRLAND_INSTANCE_SIGNATURE")!=null
                && java.util.Arrays.stream(java.util.Objects.toString(System.getenv("XDG_CURRENT_DESKTOP"),"").split(":"))
                .anyMatch("Hyprland"::equalsIgnoreCase);
    }
    private record HyprlandClient(String address,boolean floating,Rectangle bounds){}
    private static String hyprctl(String... args)throws Exception{
        var command=new java.util.ArrayList<String>();command.add("hyprctl");command.addAll(List.of(args));
        Process process=new ProcessBuilder(command).redirectErrorStream(true).start();
        try{
            assertTrue(process.waitFor(5,TimeUnit.SECONDS),"Hyprland IPC did not respond");
            String output=new String(process.getInputStream().readNBytes(256*1024),java.nio.charset.StandardCharsets.UTF_8);
            assertEquals(0,process.exitValue(),"Hyprland IPC command failed: "+String.join(" ",args)+" | "+output.strip());return output;
        }finally{if(process.isAlive())process.destroyForcibly();}
    }
    private static HyprlandClient fixtureClient(String title)throws Exception{
        var rows=com.google.gson.JsonParser.parseString(hyprctl("-j","clients")).getAsJsonArray();
        for(var value:rows){
            var client=value.getAsJsonObject();
            if(client.get("pid").getAsLong()!=ProcessHandle.current().pid()||!(title.equals(client.get("title").getAsString())||title.equals(client.get("address").getAsString())))continue;
            assertTrue(client.get("xwayland").getAsBoolean(),"Expected actual XWayland AWT fixture");
            String address=client.get("address").getAsString();assertTrue(address.matches("0x[0-9a-fA-F]+"));
            var at=client.getAsJsonArray("at");var size=client.getAsJsonArray("size");
            return new HyprlandClient(address,client.get("floating").getAsBoolean(),
                    new Rectangle(at.get(0).getAsInt(),at.get(1).getAsInt(),size.get(0).getAsInt(),size.get(1).getAsInt()));
        }
        return null;
    }
    private static HyprlandClient awaitFixture(String title,Boolean floating)throws Exception{
        long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(5);
        do{
            var client=fixtureClient(title);
            if(client!=null&&(floating==null||client.floating()==floating))return client;
            Thread.sleep(50);
        }while(System.nanoTime()<deadline);
        throw new AssertionError("Test-owned Hyprland XWayland client did not reach requested native state: "+title);
    }
    private static void setFixtureFloating(String title,boolean desired)throws Exception{
        var client=awaitFixture(title,null);
        if(client.floating()!=desired){
            // Address is obtained from the exact current test JVM PID and unique title.
            var version=java.util.regex.Pattern.compile("Hyprland 0\\.(\\d+)").matcher(hyprctl("version"));
            assertTrue(version.find(),"Unknown installed Hyprland dispatcher version");
            String reply=Integer.parseInt(version.group(1))>=55
                    ?hyprctl("dispatch","hl.dsp.window.float({action = \""+(desired?"enable":"disable")+"\", window = \"address:"+client.address()+"\"})")
                    :hyprctl("dispatch","togglefloating","address:"+client.address());
            assertTrue(reply.strip().equalsIgnoreCase("ok"),reply);
        }
        var confirmed=awaitFixture(title,desired);
        System.out.println("HYPRLAND TEST-OWNED CLIENT floating="+confirmed.floating()+" compositor="+confirmed.bounds());
    }
    @Test void tiledHyprlandPersistsActualCompositorGeometryAndZoom()throws Exception{
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless());
        Assumptions.assumeTrue(hyprland(),"Native tiled Hyprland-specific verification");
        String title="Frame tiled fixture "+ProcessHandle.current().pid();
        var editor=new AtomicReference<Editor>();
        Path saved=Yaml.HOME.resolve(WindowPreferences.FILE);
        try{
            SwingUtilities.invokeAndWait(()->{
                try{
                    var frame=new Editor(new String[0]);editor.set(frame);frame.open(null);
                    frame.setTitle(title);frame.setBounds(45,40,850,620);frame.setVisible(true);
                }catch(Exception failure){throw new AssertionError(failure);}
            });
            setFixtureFloating(title,false);
            var tiled=awaitFixture(title,false);
            var actual=new AtomicReference<Rectangle>();
            SwingUtilities.invokeAndWait(()->actual.set(editor.get().getBounds()));
            assertEquals(tiled.bounds().getSize(),actual.get().getSize(),"AWT must reflect compositor tile size");
            SwingUtilities.invokeAndWait(()->{
                var frame=editor.get();wheel(frame.current().area,-4);
                wheel((JTree)frame.explorer.getViewport().getView(),-3);frame.showTerminal(true);frame.validate();
                frame.workspace.setDividerLocation(Math.max(100,frame.workspace.getHeight()-200));frame.validate();frame.showTerminal(false);
            });
            var terminal=new AtomicReference<Integer>();
            SwingUtilities.invokeAndWait(()->terminal.set(editor.get().terminalHeightPreference()));
            SwingUtilities.invokeAndWait(()->{
                var frame=editor.get();frame.setSize(720,450);frame.apply(frame.config.themes.get("Light"));frame.reload();
            });
            Thread.sleep(650);
            var after=awaitFixture(tiled.address(),false);
            SwingUtilities.invokeAndWait(()->actual.set(editor.get().getBounds()));
            assertEquals(after.bounds().getSize(),actual.get().getSize(),"Tiler remains authoritative after requested resize/theme reload");
            SwingUtilities.invokeAndWait(()->editor.get().dispose());
            var state=WindowPreferences.read(saved);assertNotNull(state);
            assertEquals(actual.get(),state.bounds());assertEquals(4,state.editorZoom());assertEquals(3,state.explorerZoom());
            assertEquals(terminal.get().intValue(),state.terminalHeight());
            System.out.println("HYPRLAND TILED ACTUAL BOUNDS / ZOOM / DOCK STATE VERIFIED "+actual.get());
        }finally{
            SwingUtilities.invokeAndWait(()->{if(editor.get()!=null&&editor.get().isDisplayable())editor.get().dispose();});
        }
    }

    private static void wheel(Component component, int steps) {
        component.dispatchEvent(new MouseWheelEvent(component, MouseEvent.MOUSE_WHEEL, System.currentTimeMillis(),
                InputEvent.CTRL_DOWN_MASK, 30, 30, 0, false, MouseWheelEvent.WHEEL_UNIT_SCROLL, 3, steps));
    }
}
