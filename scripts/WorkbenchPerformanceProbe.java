package ch.framedev.ui;

import ch.framedev.config.Yaml;
import javax.swing.JTree;
import javax.swing.SwingUtilities;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.concurrent.Callable;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;

/** Short, repeatable probe against a built FrameEditor.jar; isolated home, no live services. */
public final class WorkbenchPerformanceProbe {
    public static void main(String[] args) throws Exception {
        if (args.length < 1 || args.length > 2)
            throw new IllegalArgumentException("Pass a dedicated probe directory and optional line count multiplier");
        Path root = Path.of(args[0]).toAbsolutePath().normalize();
        int repetitions = args.length == 2 ? Integer.parseInt(args[1]) : 1200;
        if (repetitions < 1 || repetitions > 40_000) throw new IllegalArgumentException("Invalid repetition count");
        Files.createDirectories(root);
        Path home = Files.createDirectories(root.resolve("home"));
        System.setProperty("user.home", home.toString());
        Yaml.install();
        Path preferences = Yaml.HOME.resolve("settings.yml");
        var config = Yaml.read(preferences);
        // Keep this local editing measurement independent of managed downloads and real accounts.
        config.data().put("languageServers", false);
        config.data().put("autoUpdateLanguageServers", false);
        config.data().put("restoreSession", false);
        config.save(preferences);
        Path project = Files.createDirectories(root.resolve("project"));
        Path source = project.resolve("probe.py");
        String original = ("def function():\n    return 42\n\n").repeat(repetitions);
        Files.writeString(source, original);
        long cpuStart = processCpuNanos();
        long started = System.nanoTime();
        var editor = edt(() -> new Editor(new String[0]));
        double startup = elapsed(started);
        try {
            edt(() -> { editor.setSize(900, 650); editor.addNotify(); return null; });
            started = System.nanoTime();
            edt(() -> { editor.folder(project); return null; });
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
            while (!edt(() -> editor.explorer.getViewport().getView() instanceof JTree tree
                    && tree.getRowCount() == 2)) {
                if (System.nanoTime() >= deadline) throw new IllegalStateException("Project explorer did not populate");
                Thread.sleep(10);
            }
            double projectMs = elapsed(started);
            started = System.nanoTime();
            edt(() -> { editor.open(source); return null; });
            double opened = elapsed(started);
            var d = edt(editor::current);
            int length = edt(() -> d.area.getDocument().getLength());
            long[] samples = edt(() -> {
                for (int i = 1; i < 400; i++) d.area.setCaretPosition((i * 17) % length);
                long[] values = new long[5];
                for (int pass = 0; pass < values.length; pass++) {
                    long time = System.nanoTime();
                    for (int i = 1; i <= 3000; i++) d.area.setCaretPosition((i * 19 + pass) % length);
                    values[pass] = System.nanoTime() - time;
                }
                return values;
            });
            Arrays.sort(samples);
            // Separate event-queue turns measure actual text edits instead of only cursor movement.
            long[] typing = new long[50];
            int at = Math.min(10, length);
            for (int i = 0; i < typing.length; i++) {
                long time = System.nanoTime();
                edt(() -> {
                    d.area.setCaretPosition(at);
                    d.area.replaceSelection("x");
                    d.area.replaceRange("", at, at + 1);
                    return null;
                });
                typing[i] = System.nanoTime() - time;
            }
            if (!edt(() -> d.area.getText().equals(original))) throw new IllegalStateException("Buffer changed unexpectedly");
            if (!Files.readString(source).equals(original)) throw new IllegalStateException("Fixture disk content changed");
            Arrays.sort(typing);
            Runtime runtime = Runtime.getRuntime();
            System.out.printf(java.util.Locale.ROOT,
                    "PERF chars=%d startup_ms=%.2f project_ready_ms=%.2f open_ms=%.2f caret_3000_median_ms=%.2f typing_pair_median_ms=%.2f typing_pair_p95_ms=%.2f heap_used_mib=%.2f heap_max_mib=%.2f process_cpu_ms=%.2f isolated_home_bytes=%d%n",
                    length, startup, projectMs, opened, samples[2] / 1_000_000.0,
                    typing[typing.length / 2] / 1_000_000.0, typing[(int)Math.ceil(typing.length * .95) - 1] / 1_000_000.0,
                    (runtime.totalMemory() - runtime.freeMemory()) / 1048576.0,
                    runtime.maxMemory() / 1048576.0, cpuMillis(cpuStart), homeBytes(home));
        } finally { edt(() -> { editor.dispose(); return null; }); }
    }
    private static long processCpuNanos() {
        var os = java.lang.management.ManagementFactory.getOperatingSystemMXBean();
        return os instanceof com.sun.management.OperatingSystemMXBean bean ? bean.getProcessCpuTime() : -1;
    }
    private static double cpuMillis(long start) {
        long end = processCpuNanos();
        return start < 0 || end < start ? -1 : (end - start) / 1_000_000.0;
    }
    private static long homeBytes(Path home) throws java.io.IOException {
        long total = 0;
        try (var paths = Files.walk(home)) {
            for (var path : paths.filter(p -> Files.isRegularFile(p, java.nio.file.LinkOption.NOFOLLOW_LINKS)).toList()) {
                try { total += Files.size(path); }
                catch (java.nio.file.NoSuchFileException changed) { /* transient fixture file was removed */ }
            }
        }
        return total;
    }
    private static <T> T edt(Callable<T> task) throws Exception {
        var future = new FutureTask<>(task);
        SwingUtilities.invokeAndWait(future);
        return future.get();
    }
    private static double elapsed(long start) { return (System.nanoTime() - start) / 1_000_000.0; }
}
