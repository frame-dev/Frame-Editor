package ch.framedev.ui;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import javax.swing.*;
import java.awt.*;
import java.awt.event.*;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.List;
import java.util.ArrayList;
import java.util.Objects;
import java.util.concurrent.*;

/**
 * Independent, atomic per-user window geometry and zoom state.
 * Window positions use AWT's logical coordinates, never raw physical pixels.
 */
final class WindowPreferences {
    static final String FILE = "window-state.json";
    private static final Gson JSON = new GsonBuilder().setPrettyPrinting().create();
    private static final ExecutorService WRITER = Executors.newSingleThreadExecutor(task -> {
        Thread thread = new Thread(task, "Frame window preferences");
        thread.setDaemon(true);
        return thread;
    });

    record Display(String id, Rectangle workArea, double scaleX, double scaleY) {
        Display { workArea = new Rectangle(workArea); }
    }
    record State(int version, int x, int y, int width, int height, boolean maximized,
                 int editorZoom, int explorerZoom, int terminalHeight, String displayId,
                 int displayX, int displayY, int displayWidth, int displayHeight,
                 double scaleX, double scaleY) {
        Rectangle bounds() { return new Rectangle(x, y, width, height); }
        Rectangle oldWorkArea() { return new Rectangle(displayX, displayY, displayWidth, displayHeight); }
    }
    record Placement(Rectangle bounds, Display display) {}

    private final Editor editor;
    private final Path file;
    private Rectangle normalBounds;
    private Rectangle initialNativeRestore;
    private boolean initialLinuxRestore;
    private final Timer nativePlacement = new Timer(120, event -> finishNativeRestore());
    private boolean lastMaximized;
    private boolean restored, closed;
    private State lastSubmitted;
    private final Timer debounce = new Timer(450, event -> save(false));
    private final ComponentAdapter geometry = new ComponentAdapter() {
        @Override public void componentMoved(ComponentEvent event) { changed(); }
        @Override public void componentResized(ComponentEvent event) { changed(); }
    };
    private final WindowStateListener windowState = event -> changed();
    private final WindowAdapter shown = new WindowAdapter() {
        @Override public void windowOpened(WindowEvent event) { changed(); }
    };

    WindowPreferences(Editor editor, Path file) {
        this.editor = editor;
        this.file = file.toAbsolutePath().normalize();
        debounce.setRepeats(false);
        nativePlacement.setRepeats(false);
    }

    void restore() {
        if (restored || closed) return;
        State previous = read(file);
        var displays = displays();
        Placement placement = place(previous, editor.getBounds(), displays, primaryId(), editor.getMinimumSize());
        Rectangle bounds = placement.bounds();
        if (placement.display() != null) {
            var work = placement.display().workArea();
            var minimum = editor.getMinimumSize();
            if (minimum.width > work.width || minimum.height > work.height)
                editor.setMinimumSize(new Dimension(Math.min(minimum.width, work.width), Math.min(minimum.height, work.height)));
        }
        editor.setBounds(bounds);
        normalBounds = new Rectangle(bounds);
        if (previous != null) {
            editor.zoom.restore(previous.editorZoom());
            editor.explorer.restoreZoom(previous.explorerZoom());
            if (previous.terminalHeight() > 0) editor.restoreTerminalHeight(previous.terminalHeight());
            lastMaximized = previous.maximized() && Toolkit.getDefaultToolkit().isFrameStateSupported(Frame.MAXIMIZED_BOTH);
        }
        // WSLg RemoteApp can translate the saved normal bounds by one cascade step
        // (-32 logical pixels on both axes) when a saved-maximized X11 window is mapped.
        // Only retain a one-shot initial restore request; subsequent movement remains native.
        // KWin/XWayland and Openbox/X11 can invent a different restore rectangle
        // for windows first mapped maximized. Retain the saved normal rectangle
        // for the first normal-state transition on native Linux only, on its
        // original monitor. WSLg keeps its existing narrowly scoped cascade repair.
        boolean wsl = System.getenv("WSL_INTEROP") != null || System.getenv("WSL_DISTRO_NAME") != null;
        initialLinuxRestore = lastMaximized && ch.framedev.config.Platform.LINUX
                && (!wsl || isKdeWayland(System.getenv("XDG_CURRENT_DESKTOP"), System.getenv("XDG_SESSION_TYPE")));
        if (initialLinuxRestore || (lastMaximized && ch.framedev.config.Platform.LINUX && wsl))
            initialNativeRestore = new Rectangle(bounds);
        if (lastMaximized) editor.setExtendedState(Frame.MAXIMIZED_BOTH);
        restored = true;
        editor.addComponentListener(geometry);
        editor.addWindowStateListener(windowState);
        editor.addWindowListener(shown);
        // No disk mutation until the user moves, resizes, zooms or normally closes.
    }

    void changed() {
        if (!restored || closed) return;
        if (!SwingUtilities.isEventDispatchThread()) {
            SwingUtilities.invokeLater(this::changed);
            return;
        }
        captureNormal();
        debounce.restart();
    }

    private void captureNormal() {
        int extension = editor.getExtendedState();
        if ((extension & Frame.ICONIFIED) != 0) return;
        lastMaximized = (extension & Frame.MAXIMIZED_BOTH) == Frame.MAXIMIZED_BOTH;
        if (initialNativeRestore != null && !lastMaximized && (extension & Frame.MAXIMIZED_BOTH) == 0 && editor.isShowing()) {
            if (!nativePlacement.isRunning()) nativePlacement.start();
            return;
        }
        if ((extension & Frame.MAXIMIZED_BOTH) == 0 && valid(editor.getBounds()))
            normalBounds = new Rectangle(editor.getBounds());
    }

    static boolean nativeCascade(Rectangle wanted, Rectangle actual) {
        return wanted.getSize().equals(actual.getSize())
                && wanted.x - actual.x == 32 && wanted.y - actual.y == 32;
    }

    static boolean isKdeWayland(String desktop, String session) {
        if (!"wayland".equalsIgnoreCase(session) || desktop == null) return false;
        for (String component : desktop.split(":"))
            if ("KDE".equalsIgnoreCase(component)) return true;
        return false;
    }

    private void finishNativeRestore() {
        Rectangle wanted = initialNativeRestore;
        initialNativeRestore = null;
        boolean linuxRestore = initialLinuxRestore;
        initialLinuxRestore = false;
        if (wanted == null || closed || !editor.isShowing()
                || (editor.getExtendedState() & (Frame.MAXIMIZED_BOTH | Frame.ICONIFIED)) != 0) return;
        Rectangle actual = editor.getBounds();
        // Repair only this initial saved-maximized restoration and only on its
        // original monitor. Ordinary normal-state moves and resizes stay native.
        List<Display> current = displays();
        Display primary = preferred(current, primaryId());
        Display wantedDisplay = choose(wanted, current, primary);
        Display actualDisplay = choose(actual, current, primary);
        boolean sameMonitor = wantedDisplay != null && actualDisplay != null
                && Objects.equals(wantedDisplay.id(), actualDisplay.id());
        if (nativeCascade(wanted, actual) || (linuxRestore && sameMonitor && !wanted.equals(actual)))
            editor.setBounds(wanted);
        captureNormal();
        debounce.restart();
    }

    private State capture() {
        captureNormal();
        Rectangle normal = normalBounds == null ? editor.getBounds() : new Rectangle(normalBounds);
        List<Display> current = displays();
        Display primary = preferred(current, primaryId());
        Display screen = choose(normal, current, primary);
        // Moving a maximized window between monitors must retain the new monitor
        // without saving the maximized rectangle as its normal (restore) bounds.
        if (lastMaximized && (editor.getExtendedState() & Frame.ICONIFIED) == 0) {
            Display maximizedScreen = choose(editor.getBounds(), current, primary);
            if (maximizedScreen != null && screen != null && !Objects.equals(maximizedScreen.id(), screen.id())) {
                normal = relocate(normal, screen.workArea(), maximizedScreen.workArea(), editor.getMinimumSize());
                normalBounds = new Rectangle(normal);
                initialNativeRestore = null;
                initialLinuxRestore = false;
                nativePlacement.stop();
                screen = maximizedScreen;
            }
        }
        Rectangle work = screen == null ? normal : screen.workArea();
        return new State(1, normal.x, normal.y, normal.width, normal.height, lastMaximized,
                editor.zoom.offset(), editor.explorer.zoomOffset(), editor.terminalHeightPreference(), screen == null ? null : screen.id(),
                work.x, work.y, work.width, work.height, screen == null ? 1 : screen.scaleX(),
                screen == null ? 1 : screen.scaleY());
    }

    private CompletableFuture<Void> save(boolean finalSave) {
        if (!restored) return CompletableFuture.completedFuture(null);
        State next = capture();
        if (!finalSave && next.equals(lastSubmitted)) return CompletableFuture.completedFuture(null);
        lastSubmitted = next;
        var future = CompletableFuture.runAsync(() -> {
            try { write(file, next); }
            catch (IOException ex) { throw new CompletionException(ex); }
        }, WRITER);
        future.whenComplete((ignored, failure) -> {
            if (failure != null) {
                System.err.println("Frame Editor window preferences: " + failure.getMessage());
                SwingUtilities.invokeLater(() -> {
                    if (Objects.equals(lastSubmitted, next)) lastSubmitted = null;
                });
            }
        });
        return future;
    }

    void close() {
        if (!SwingUtilities.isEventDispatchThread()) {
            try { SwingUtilities.invokeAndWait(this::close); }
            catch (InterruptedException ex) { Thread.currentThread().interrupt(); }
            catch (java.lang.reflect.InvocationTargetException ex) { System.err.println(ex.getMessage()); }
            return;
        }
        if (!restored || closed) return;
        debounce.stop();
        nativePlacement.stop();
        editor.removeComponentListener(geometry);
        editor.removeWindowStateListener(windowState);
        editor.removeWindowListener(shown);
        // Serialize final writes behind any previously submitted debounce write.
        // The writer never needs the EDT, so waiting briefly cannot deadlock it.
        try { save(true).get(3, TimeUnit.SECONDS); }
        catch (InterruptedException ex) { Thread.currentThread().interrupt(); }
        catch (ExecutionException | TimeoutException ex) {
            System.err.println("Frame Editor could not finish saving window preferences: " + ex.getMessage());
        }
        closed = true;
    }

    static State read(Path file) {
        try {
            if (!Files.isRegularFile(file) || Files.size(file) > 16_384) return null;
            State state = JSON.fromJson(Files.readString(file), State.class);
            return state != null && state.version() == 1 && valid(state.bounds()) ? state : null;
        } catch (IOException | RuntimeException invalid) {
            return null;
        }
    }

    static void write(Path file, State state) throws IOException {
        Path parent = file.toAbsolutePath().normalize().getParent();
        Files.createDirectories(parent);
        Path temporary = Files.createTempFile(parent, ".window-state-", ".tmp");
        try {
            Files.writeString(temporary, JSON.toJson(state), StandardCharsets.UTF_8);
            try { Files.move(temporary, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING); }
            catch (AtomicMoveNotSupportedException ex) {
                Files.move(temporary, file, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally { Files.deleteIfExists(temporary); }
    }

    static List<Display> displays() {
        var result = new ArrayList<Display>();
        try {
            for (GraphicsDevice device : GraphicsEnvironment.getLocalGraphicsEnvironment().getScreenDevices()) {
                GraphicsConfiguration config = device.getDefaultConfiguration();
                Rectangle bounds = new Rectangle(config.getBounds());
                Insets insets = Toolkit.getDefaultToolkit().getScreenInsets(config);
                Rectangle usable = new Rectangle(bounds.x + insets.left, bounds.y + insets.top,
                        bounds.width - insets.left - insets.right, bounds.height - insets.top - insets.bottom);
                if (usable.width <= 0 || usable.height <= 0) usable = bounds;
                if (usable.width > 0 && usable.height > 0) {
                    var transform = config.getDefaultTransform();
                    result.add(new Display(device.getIDstring(), usable, transform.getScaleX(), transform.getScaleY()));
                }
            }
        } catch (HeadlessException | SecurityException ignored) {}
        return List.copyOf(result);
    }

    static String primaryId() {
        try { return GraphicsEnvironment.getLocalGraphicsEnvironment().getDefaultScreenDevice().getIDstring(); }
        catch (HeadlessException | SecurityException ex) { return null; }
    }

    static Placement place(State saved, Rectangle fallback, List<Display> displays, String primaryId, Dimension minimum) {
        Rectangle wanted = saved != null && valid(saved.bounds()) ? saved.bounds() : new Rectangle(fallback);
        if (displays.isEmpty()) return new Placement(wanted, null);
        Display primary = preferred(displays, primaryId);
        Display same = saved == null || saved.displayId() == null ? null : displays.stream()
                .filter(d -> Objects.equals(d.id(), saved.displayId())).findFirst().orElse(null);
        Display target = same != null ? same : choose(wanted, displays, primary);
        Rectangle work = target.workArea();
        if (same != null && valid(saved.oldWorkArea()) &&
                (!saved.oldWorkArea().equals(work) || Double.compare(saved.scaleX(), same.scaleX()) != 0 ||
                        Double.compare(saved.scaleY(), same.scaleY()) != 0))
            wanted = relocate(wanted, saved.oldWorkArea(), work, minimum);
        else if (same == null && overlap(wanted, work) == 0) {
            int width = fitSize(wanted.width, minimum.width, work.width);
            int height = fitSize(wanted.height, minimum.height, work.height);
            wanted = new Rectangle(work.x + (work.width - width) / 2, work.y + (work.height - height) / 2,
                    width, height);
        }
        return new Placement(clamp(wanted, work, minimum), target);
    }

    static Rectangle clamp(Rectangle rectangle, Rectangle work, Dimension minimum) {
        int width = fitSize(rectangle.width, minimum.width, work.width);
        int height = fitSize(rectangle.height, minimum.height, work.height);
        return new Rectangle(Math.clamp(rectangle.x, work.x, work.x + work.width - width),
                Math.clamp(rectangle.y, work.y, work.y + work.height - height), width, height);
    }

    private static int fitSize(int wanted, int minimum, int available) {
        return Math.clamp(wanted, Math.min(Math.max(1, minimum), available), available);
    }

    static Rectangle relocate(Rectangle previous, Rectangle oldArea, Rectangle newArea, Dimension minimum) {
        int width = fitSize(previous.width, minimum.width, newArea.width);
        int height = fitSize(previous.height, minimum.height, newArea.height);
        double xRatio = ratio(previous.x - oldArea.x, oldArea.width - previous.width);
        double yRatio = ratio(previous.y - oldArea.y, oldArea.height - previous.height);
        Rectangle mapped = new Rectangle(newArea.x + (int) Math.round(xRatio * (newArea.width - width)),
                newArea.y + (int) Math.round(yRatio * (newArea.height - height)), width, height);
        return clamp(mapped, newArea, minimum);
    }

    private static double ratio(int offset, int free) {
        return free <= 0 ? .5 : Math.clamp((double) offset / free, 0, 1);
    }

    private static Display preferred(List<Display> displays, String id) {
        return displays.stream().filter(d -> Objects.equals(d.id(), id)).findFirst()
                .orElse(displays.isEmpty() ? null : displays.getFirst());
    }

    static Display choose(Rectangle rectangle, List<Display> displays, Display primary) {
        Display best = primary;
        long greatest = 0;
        for (Display display : displays) {
            long visible = overlap(rectangle, display.workArea());
            if (visible > greatest) { best = display; greatest = visible; }
        }
        return best;
    }

    private static long overlap(Rectangle rect, Rectangle work) {
        Rectangle intersection = rect.intersection(work);
        return (long) Math.max(0, intersection.width) * Math.max(0, intersection.height);
    }

    private static boolean valid(Rectangle rectangle) {
        return rectangle != null && rectangle.width > 0 && rectangle.height > 0 &&
                rectangle.width <= 100_000 && rectangle.height <= 100_000 &&
                Math.abs((long) rectangle.x) <= 1_000_000 && Math.abs((long) rectangle.y) <= 1_000_000;
    }
}
