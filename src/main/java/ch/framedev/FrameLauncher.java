package ch.framedev;

import ch.framedev.config.MemorySettings;

import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.TimeUnit;

/**
 * Normal startup stays inside the JAR/native launcher. A saved non-default heap
 * limit requires a fresh JVM because HotSpot cannot increase -Xmx at runtime.
 * The preference is external to the signed application image.
 */
public final class FrameLauncher {
    private static final String MEMORY_INFO = "--memory-info";

    private FrameLauncher() {}

    public static void main(String[] args) {
        if (args.length == 1 && args[0].equals("--self-test")) {
            Main.main(args);
            return;
        }

        boolean diagnostic = args.length == 1 && args[0].equals(MEMORY_INFO);
        var vmArgs = ManagementFactory.getRuntimeMXBean().getInputArguments();
        if (!Boolean.getBoolean(MemorySettings.APPLIED_PROPERTY) && !MemorySettings.explicitHeap(vmArgs)) {
            try {
                var custom = MemorySettings.configuredHeap();
                if (custom.isPresent()) {
                    if (vmArgs.stream().anyMatch(FrameLauncher::agentArgument))
                        warn("A JVM agent is active; use an explicit -Xmx option in that launch configuration.");
                    else {
                        var jar = Path.of(FrameLauncher.class.getProtectionDomain().getCodeSource()
                                .getLocation().toURI()).toAbsolutePath().normalize();
                        if (Files.isRegularFile(jar) && jar.getFileName().toString().endsWith(".jar")) {
                            int result = launch(jar, custom.getAsInt(), vmArgs, args, diagnostic);
                            // An early nonzero exit usually indicates Java could not start.
                            // launch() returns a recoverable sentinel only for this case.
                            if (result != Integer.MIN_VALUE) {
                                System.exit(result);
                                return;
                            }
                        } else warn("Automatic heap selection applies to the executable JAR and desktop packages; set -Xmx in your IDE.");
                    }
                }
            } catch (Exception ex) {
                if (ex instanceof InterruptedException) {
                    Thread.currentThread().interrupt();
                    System.exit(1);
                    return;
                }
                warn("Could not apply the saved Frame Editor heap: " + ex.getMessage());
            }
        }
        if (diagnostic) {
            var heap = MemorySettings.usage();
            System.out.println("Frame Editor heap maximum MiB: " + heap.maxMib()
                    + "; managed=" + Boolean.getBoolean(MemorySettings.APPLIED_PROPERTY));
        } else Main.main(args);
    }

    static boolean agentArgument(String arg) {
        return arg.startsWith("-javaagent:") || arg.startsWith("-agentlib:") || arg.startsWith("-agentpath:");
    }

    private static int launch(Path jar, int mib, List<String> vmArgs, String[] args, boolean diagnostic)
            throws IOException, InterruptedException {
        boolean nativeLauncher = System.getProperty("jpackage.app-path") != null;
        Path javaHome = Path.of(System.getProperty("java.home"));
        String os = System.getProperty("os.name").toLowerCase(Locale.ROOT);
        boolean windows = os.startsWith("windows");
        boolean mac = os.startsWith("mac");
        Path javaExecutable = javaHome.resolve(windows ? "bin/java.exe" : "bin/java");
        Path javaw = javaHome.resolve("bin/javaw.exe");
        if (nativeLauncher && !diagnostic && windows && Files.isRegularFile(javaw)) javaExecutable = javaw;
        if (!Files.isRegularFile(javaExecutable)) throw new IOException("Bundled Java launcher is missing: " + javaExecutable);
        Path dockIcon = null;
        if (nativeLauncher && mac) {
            // JPackage stores the application's icon under Contents/Resources.
            Path appDir = jar.getParent();
            if (appDir != null && appDir.getParent() != null) {
                Path resources = appDir.getParent().resolve("Resources");
                if (Files.isDirectory(resources)) try (var files = Files.list(resources)) {
                    dockIcon = files.filter(p -> p.getFileName().toString().endsWith(".icns"))
                            .filter(Files::isRegularFile).sorted().findFirst().orElse(null);
                }
            }
        }
        var command = command(javaExecutable, jar, mib, vmArgs, args, nativeLauncher && mac, dockIcon);
        var builder = new ProcessBuilder(command);
        // Console launch keeps its existing standard streams. Native launchers
        // may not have a console, so retain a bounded tail rather than an unlimited log.
        boolean capture = nativeLauncher && !diagnostic;
        if (capture) builder.redirectErrorStream(true);
        else builder.inheritIO();

        long started = System.nanoTime();
        Process child = builder.start();
        var tail = new StringBuilder();
        Thread reader = capture ? Thread.startVirtualThread(() -> {
            try (var in = new java.io.InputStreamReader(child.getInputStream(), java.nio.charset.StandardCharsets.UTF_8)) {
                char[] buffer = new char[1024];
                int n;
                while ((n = in.read(buffer)) != -1) {
                    synchronized (tail) {
                        tail.append(buffer, 0, n);
                        if (tail.length() > 8192) tail.delete(0, tail.length() - 8192);
                    }
                    System.err.print(new String(buffer, 0, n));
                }
            } catch (IOException ignored) {}
        }) : null;
        int exit;
        try {
            exit = child.waitFor();
            if (reader != null) reader.join(1000);
        } catch (InterruptedException ex) {
            child.destroy();
            throw ex;
        }
        boolean earlyFailure = exit != 0 && System.nanoTime() - started
                < TimeUnit.SECONDS.toNanos(8);
        String details;
        synchronized (tail) { details = tail.toString().strip(); }
        if (earlyFailure && !diagnostic) {
            warn("The selected heap could not start Frame Editor (exit " + exit
                    + "). Using the JVM default for this launch."
                    + (details.isBlank() ? "" : "\n" + details));
            return Integer.MIN_VALUE;
        }
        if (exit != 0 && capture) {
            String issue = "Frame Editor child process exited with code " + exit;
            if (!details.isBlank()) {
                try {
                    Path log = Files.createTempFile("frame-memory-startup-", ".log");
                    Files.writeString(log, details);
                    issue += "; output: " + log;
                } catch (IOException ignored) {}
            }
            warn(issue);
            if (!java.awt.GraphicsEnvironment.isHeadless())
                javax.swing.JOptionPane.showMessageDialog(null, issue,
                        "Frame Editor startup", javax.swing.JOptionPane.ERROR_MESSAGE);
        }
        return exit;
    }

    static List<String> command(Path java, Path jar, int mib, List<String> vmArgs,
                                String[] appArgs, boolean macDock, Path icon) {
        var result = new ArrayList<String>();
        result.add(java.toString());
        for (String arg : vmArgs)
            if (!arg.startsWith("-D" + MemorySettings.APPLIED_PROPERTY + "=")
                    && !arg.startsWith("-D" + MemorySettings.WARNING_PROPERTY + "=")
                    && (!macDock || !arg.startsWith("-Xdock:"))) result.add(arg);
        if (vmArgs.stream().noneMatch(arg -> arg.startsWith("--enable-native-access")))
            result.add("--enable-native-access=ALL-UNNAMED");
        result.add("-Xmx" + mib + "m");
        result.add("-D" + MemorySettings.APPLIED_PROPERTY + "=true");
        if (macDock) {
            result.add("-Xdock:name=Frame Editor");
            if (icon != null) result.add("-Xdock:icon=" + icon);
        }
        result.add("-jar");
        result.add(jar.toString());
        result.addAll(Arrays.asList(appArgs));
        return result;
    }

    private static void warn(String message) {
        System.err.println("Frame Editor: " + message);
        System.setProperty(MemorySettings.WARNING_PROPERTY, message);
    }
}
