package ch.framedev.config;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

import javax.swing.KeyStroke;

class PlatformTest {
    @Test
    void shortcuts() {
        assertEquals(KeyStroke.getKeyStroke("ctrl S"), Platform.shortcut("ctrl S", false));
        assertEquals(KeyStroke.getKeyStroke("meta S"), Platform.shortcut("ctrl S", true));
        assertEquals(KeyStroke.getKeyStroke("meta shift Z"), Platform.shortcut("ctrl Y", true));
        for (String binding :
                new String[] {"ctrl SPACE", "ctrl pressed S", "ctrl F12", "ctrl BACK_QUOTE"})
            assertEquals(KeyStroke.getKeyStroke(binding), Platform.shortcut(binding, true));
    }

    @Test
    void desktopPath() {
        String path = Platform.searchPath("/usr/bin:/bin", "/Users/example", true);
        assertTrue(path.startsWith("/usr/bin:/bin:"));
        assertTrue(path.contains("/opt/homebrew/bin"));
        assertFalse(
                Platform.searchPath("/bin", "/home/example", false).contains("/opt/homebrew/bin"));
    }
}
