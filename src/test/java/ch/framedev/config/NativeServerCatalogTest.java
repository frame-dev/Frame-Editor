package ch.framedev.config;

import org.junit.jupiter.api.Test;
import java.net.URI;
import java.nio.file.Path;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class NativeServerCatalogTest {
    @Test void pinnedCatalogHasSafeUniquePlatformEntries() {
        int count = 0;
        for(String language : List.of("markdown", "lua", "rust", "c", "toml", "kotlin", "zig")) {
            var platforms = new HashSet<String>();
            var artifacts = NativeServerCatalog.artifacts(language);
            assertFalse(artifacts.isEmpty(), language);
            for(var a : artifacts) {
                count++;
                assertTrue(Set.of("windows", "linux", "macos").contains(a.os()));
                assertTrue(Set.of("x64", "arm64", "any").contains(a.arch()));
                assertTrue(platforms.add(a.os() + "/" + a.arch()), language + " duplicate");
                assertEquals("github.com", URI.create(a.url()).getHost());
                assertEquals("https", URI.create(a.url()).getScheme());
                assertTrue(a.url().contains("/releases/download/"));
                assertTrue(a.sha256().matches("[0-9a-f]{64}"), language + " " + a.url());
                assertFalse(Path.of(a.executable()).isAbsolute());
                assertFalse(a.executable().contains(".."));
                assertFalse(a.executable().isBlank());
            }
        }
        assertEquals(33, count);
        assertEquals(NativeServerCatalog.artifacts("c"), NativeServerCatalog.artifacts("cpp"));
        assertTrue(NativeServerCatalog.artifacts("unknown").isEmpty());
        assertEquals(Set.of("windows/x64", "linux/x64", "macos/any"),
                NativeServerCatalog.artifacts("c").stream().map(a -> a.os()+"/"+a.arch()).collect(java.util.stream.Collectors.toSet()));
    }
}
