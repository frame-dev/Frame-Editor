package ch.framedev.config;

import java.util.Locale;
import java.util.Objects;
import java.util.function.Consumer;

/** Per-worker transfer reporting; no global listener or guessed total for package managers. */
public final class DownloadProgress {
    private static final ThreadLocal<Consumer<String>> LISTENER = new ThreadLocal<>();
    private DownloadProgress() {}
    public interface Scope extends AutoCloseable { @Override void close(); }
    public static Scope observe(Consumer<String> listener) {
        var previous = LISTENER.get();
        LISTENER.set(Objects.requireNonNull(listener));
        return () -> { if (previous == null) LISTENER.remove(); else LISTENER.set(previous); };
    }
    public static Consumer<String> listener() { var listener=LISTENER.get(); return listener==null ? ignored -> {} : listener; }
    public static void phase(String text) {
        var listener = LISTENER.get();
        if (listener != null) listener.accept(text);
    }
    public static Meter begin(long length) { return new Meter(length); }
    public static String text(long received, long length) {
        String size = String.format(Locale.ROOT, "%.1f MiB", received / 1048576.0);
        if (length <= 0 || received > length) return "Downloading " + size + " (total unknown)";
        return String.format(Locale.ROOT, "Downloading %d%% (%s / %.1f MiB)",
                Math.min(100, (int)(received * 100.0 / length)), size, length / 1048576.0);
    }
    public static final class Meter {
        private final long length;
        private long lastTime;
        private Meter(long length) { this.length = length; phase(text(0, length)); lastTime = System.nanoTime(); }
        public void update(long received) {
            long now = System.nanoTime();
            if (now - lastTime >= 150_000_000L || (length > 0 && received == length)) {
                lastTime = now;
                phase(text(received, length));
            }
        }
        public void finish(long received) { phase(text(received, length)); }
    }
}
