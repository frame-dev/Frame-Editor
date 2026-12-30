package ch.framedev.config;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.io.IOException;
import java.nio.file.*;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

class MemorySettingsTest {
    @Test void persistsAndValidatesSettings(@TempDir Path root) throws Exception {
        Path file = root.resolve("settings").resolve("max-heap-mib.txt");
        assertTrue(MemorySettings.read(file, 8192).isEmpty());
        MemorySettings.write(file, 2048, 8192);
        assertEquals(2048, MemorySettings.read(file, 8192).orElseThrow());
        assertThrows(IOException.class, () -> MemorySettings.write(file, 100, 8192));
        assertThrows(IOException.class, () -> MemorySettings.write(file, 16384, 8192));
        assertEquals(2048, MemorySettings.read(file, 8192).orElseThrow());
        assertThrows(IOException.class, () -> MemorySettings.read(file, 1024));
        MemorySettings.write(file, 0, 8192);
        assertTrue(MemorySettings.read(file, 8192).isEmpty());
        Files.writeString(file, "-Xmx2g -javaagent:unexpected.jar");
        assertThrows(IOException.class, () -> MemorySettings.read(file, 8192));
    }

    @Test void leavesSystemHeadroomAndRecognizesManualLimits() {
        assertEquals(12288, MemorySettings.maximumAllowedMib(16384L * MemorySettings.MIB));
        assertEquals(512, MemorySettings.maximumAllowedMib(1024L * MemorySettings.MIB));
        assertEquals(MemorySettings.ABSOLUTE_MAX_MIB,
                MemorySettings.maximumAllowedMib(128L * 1024L * MemorySettings.MIB));
        assertEquals(0, MemorySettings.maximumAllowedMib(256L * MemorySettings.MIB));
        assertTrue(MemorySettings.explicitHeap(List.of("-Dfoo=bar", "-Xmx2g")));
        assertTrue(MemorySettings.explicitHeap(List.of("-XX:MaxRAMPercentage=25")));
        assertFalse(MemorySettings.explicitHeap(List.of("-Xms256m", "-Dfoo=bar")));
        var heap = MemorySettings.usage();
        assertTrue(heap.usedMib() <= heap.committedMib());
        assertTrue(heap.committedMib() <= heap.maxMib());
    }
}
