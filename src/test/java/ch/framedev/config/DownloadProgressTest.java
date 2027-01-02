package ch.framedev.config;

import org.junit.jupiter.api.Test;
import java.util.ArrayList;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

class DownloadProgressTest {
    @Test void reportsActualBytesAndUnknownLength() {
        assertEquals("Downloading 50% (1.0 MiB / 2.0 MiB)", DownloadProgress.text(1048576, 2097152));
        assertEquals("Downloading 1.0 MiB (total unknown)", DownloadProgress.text(1048576, -1));
        assertFalse(DownloadProgress.text(200,100).contains("%"));
        var steps = new ArrayList<String>();
        try (var ignored = DownloadProgress.observe(steps::add)) {
            var meter = DownloadProgress.begin(2097152);
            meter.finish(2097152);
            DownloadProgress.phase("Verifying checksum...");
        }
        DownloadProgress.phase("unrelated");
        assertEquals(List.of("Downloading 0% (0.0 MiB / 2.0 MiB)",
                "Downloading 100% (2.0 MiB / 2.0 MiB)", "Verifying checksum..."), steps);
    }
    @Test void scopedObserversAreIndependent() throws Exception {
        var first = new ArrayList<String>();
        var second = new ArrayList<String>();
        try (var outer = DownloadProgress.observe(first::add)) {
            Thread.ofVirtual().start(() -> DownloadProgress.phase("other worker")).join();
            try (var inner = DownloadProgress.observe(second::add)) { DownloadProgress.phase("nested"); }
            DownloadProgress.phase("outer");
        }
        assertEquals(List.of("outer"), first);
        assertEquals(List.of("nested"), second);
    }
}
