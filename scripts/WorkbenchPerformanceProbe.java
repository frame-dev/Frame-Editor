package ch.framedev.ui;

import ch.framedev.config.Yaml;
import javax.swing.SwingUtilities;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.concurrent.atomic.AtomicReference;

/** Run against a built FrameEditor.jar in an isolated home; no external services. */
public final class WorkbenchPerformanceProbe {
    public static void main(String[] args) throws Exception {
        if (args.length != 1) throw new IllegalArgumentException("Pass an empty dedicated probe directory");
        Path root = Path.of(args[0]).toAbsolutePath().normalize();
        Files.createDirectories(root);
        Path home = root.resolve("home");
        Files.createDirectories(home);
        System.setProperty("user.home", home.toString());
        Yaml.install();
        Path preferences = Yaml.HOME.resolve("settings.yml");
        var config = Yaml.read(preferences);
        config.data().put("languageServers", true);
        config.data().put("autoUpdateLanguageServers", false);
        config.data().put("restoreSession", false);
        config.save(preferences);
        Path project = Files.createDirectories(root.resolve("project"));
        Path source = project.resolve("probe.py");
        Files.writeString(source, ("def function():\n    return 42\n\n").repeat(1200));
        var error = new AtomicReference<Throwable>();
        SwingUtilities.invokeAndWait(() -> {
            Editor editor = null;
            try {
                long started = System.nanoTime();
                editor = new Editor(new String[0]);
                double startup = elapsed(started);
                editor.folder(project);
                started = System.nanoTime();
                editor.open(source);
                double opened = elapsed(started);
                var d = editor.current();
                int length = d.area.getDocument().getLength();
                for (int i = 1; i < 400; i++) d.area.setCaretPosition((i * 17) % length);
                long[] samples = new long[5];
                for (int pass = 0; pass < samples.length; pass++) {
                    started = System.nanoTime();
                    for (int i = 1; i <= 3000; i++)
                        d.area.setCaretPosition((i * 19 + pass) % length);
                    samples[pass] = System.nanoTime() - started;
                }
                Arrays.sort(samples);
                Runtime runtime = Runtime.getRuntime();
                System.out.printf(java.util.Locale.ROOT,
                        "PERF startup_ms=%.2f open_ms=%.2f caret_3000_median_ms=%.2f heap_used_mib=%.2f heap_max_mib=%.2f%n",
                        startup, opened, samples[2] / 1_000_000.0,
                        (runtime.totalMemory() - runtime.freeMemory()) / 1048576.0,
                        runtime.maxMemory() / 1048576.0);
            } catch (Throwable failure) { error.set(failure); }
            finally { if (editor != null) editor.dispose(); }
        });
        if (error.get() != null) throw new RuntimeException(error.get());
    }
    private static double elapsed(long start) { return (System.nanoTime() - start) / 1_000_000.0; }
}
