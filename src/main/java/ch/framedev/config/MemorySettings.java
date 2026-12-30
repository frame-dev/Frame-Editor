package ch.framedev.config;

import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.List;
import java.util.OptionalInt;

/** Frame-only maximum Java heap preference. Zero means let the JVM choose. */
public final class MemorySettings {
    public static final int MIN_MIB = 256;
    public static final int ABSOLUTE_MAX_MIB = 65536;
    public static final String APPLIED_PROPERTY = "frame.memory.applied";
    public static final String WARNING_PROPERTY = "frame.memory.warning";
    public static final long MIB = 1024L * 1024L;

    private MemorySettings() {}

    public record Usage(long usedMib, long committedMib, long maxMib) {}

    public static Usage usage() {
        var heap = ManagementFactory.getMemoryMXBean().getHeapMemoryUsage();
        return new Usage(heap.getUsed() / MIB, heap.getCommitted() / MIB,
                Runtime.getRuntime().maxMemory() / MIB);
    }

    public static Path preferenceFile() {
        return Path.of(System.getProperty("user.home"), ".framedev", "editor", "max-heap-mib.txt");
    }

    /** Leave headroom for the OS and separate processes. An unknown total is bounded conservatively. */
    public static int maximumAllowedMib() {
        long total = 0;
        var bean = ManagementFactory.getOperatingSystemMXBean();
        if (bean instanceof com.sun.management.OperatingSystemMXBean os) total = os.getTotalMemorySize();
        return maximumAllowedMib(total);
    }

    static int maximumAllowedMib(long physicalBytes) {
        if (physicalBytes <= 0) return 8192;
        long physicalMib = physicalBytes / MIB;
        long bound = Math.min(physicalMib * 3 / 4, physicalMib - 512);
        return (int) Math.max(0, Math.min(ABSOLUTE_MAX_MIB, bound));
    }

    static void validate(int mib, int allowedMib) throws IOException {
        if (mib != 0 && (mib < MIN_MIB || mib > allowedMib))
            throw new IOException("Maximum heap must be between " + MIN_MIB + " and "
                    + allowedMib + " MiB, or Automatic.");
    }

    public static OptionalInt configuredHeap() throws IOException {
        return read(preferenceFile(), maximumAllowedMib());
    }

    static OptionalInt read(Path file, int allowedMib) throws IOException {
        if (!Files.exists(file)) return OptionalInt.empty();
        if (!Files.isRegularFile(file) || Files.size(file) > 64)
            throw new IOException("Invalid Frame Editor heap preference file.");
        String value = Files.readString(file, StandardCharsets.UTF_8).strip();
        if (!value.matches("[0-9]{1,5}")) throw new IOException("Invalid Frame Editor heap preference.");
        int mib = Integer.parseInt(value);
        validate(mib, allowedMib);
        return mib == 0 ? OptionalInt.empty() : OptionalInt.of(mib);
    }

    public static void saveHeap(int mib) throws IOException {
        write(preferenceFile(), mib, maximumAllowedMib());
    }

    static void write(Path path, int mib, int allowedMib) throws IOException {
        validate(mib, allowedMib);
        Path file = path.toAbsolutePath().normalize();
        Files.createDirectories(file.getParent());
        Path pending = Files.createTempFile(file.getParent(), "heap-", ".tmp");
        try {
            Files.writeString(pending, Integer.toString(mib) + "\n", StandardCharsets.UTF_8);
            try {
                Files.move(pending, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException ex) {
                Files.move(pending, file, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(pending);
        }
    }

    public static boolean explicitHeap(List<String> vmArgs) {
        return vmArgs.stream().anyMatch(arg -> arg.startsWith("-Xmx")
                || arg.startsWith("-XX:MaxHeapSize=") || arg.startsWith("-XX:SoftMaxHeapSize=")
                || arg.startsWith("-XX:MaxRAM=") || arg.startsWith("-XX:MaxRAMPercentage=")
                || arg.startsWith("-XX:MaxRAMFraction="));
    }

    public static boolean explicitHeap() {
        return !Boolean.getBoolean(APPLIED_PROPERTY)
                && explicitHeap(ManagementFactory.getRuntimeMXBean().getInputArguments());
    }
}
