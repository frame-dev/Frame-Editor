package ch.framedev.config;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ManagedLanguageServersTest {
    @Test void acceptsOnlyPinnedRegistryPackages() {
        assertArrayEquals(new String[]{"pyright", "1.1.414"}, ManagedLanguageServers.spec("pyright@1.1.414"));
        assertArrayEquals(new String[]{"@scope/server", "2.3.4"}, ManagedLanguageServers.spec("@scope/server@2.3.4"));
        assertThrows(IllegalArgumentException.class, () -> ManagedLanguageServers.spec("https://example.invalid/server.tgz"));
        assertThrows(IllegalArgumentException.class, () -> ManagedLanguageServers.spec("server@latest"));
        assertThrows(IllegalArgumentException.class, () -> ManagedLanguageServers.spec("../server@1.2.3"));
        assertFalse(ManagedLanguageServers.due("python", java.util.List.of("/usr/bin/pyright"), java.util.List.of("pyright@1.1.414")));
    }
    @Test void unsupportedNativePlatformFailsWithActionableGuidance() throws Exception {
        var incompatible = new ch.framedev.extensions.ExtensionContext.ManagedArtifact("unsupported", "x64",
                "https://example.invalid/server.zip", "a".repeat(64), "server");
        var error = assertThrows(java.io.IOException.class,
                () -> ManagedLanguageServers.selectNative("demo", java.util.List.of(incompatible)));
        assertTrue(error.getMessage().contains("Language server manager"));
        assertTrue(ManagedLanguageServers.selectNative("demo", java.util.List.of()).isEmpty());
        var compatible = new ch.framedev.extensions.ExtensionContext.ManagedArtifact(ManagedToolDownloads.os(),
                ManagedToolDownloads.arch(), "https://example.invalid/server.zip", "b".repeat(64), "server");
        assertEquals(compatible, ManagedLanguageServers.selectNative("demo", java.util.List.of(compatible)).orElseThrow());
    }
    @Test void metadataFailurePreservesOnlyCompatiblePinnedPatch() {
        assertTrue(ManagedLanguageServers.compatiblePatch("1.2.4", "1.2.3"));
        assertFalse(ManagedLanguageServers.compatiblePatch("1.2.3", "1.2.4"));
        assertFalse(ManagedLanguageServers.compatiblePatch("1.2.9", "1.3.0"));
        assertFalse(ManagedLanguageServers.compatiblePatch("1.2.9", "2.0.0"));
        assertFalse(ManagedLanguageServers.compatiblePatch(null, "1.2.3"));
    }
}
