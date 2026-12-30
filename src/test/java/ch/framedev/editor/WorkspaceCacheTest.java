package ch.framedev.editor;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.*;
import static org.junit.jupiter.api.Assertions.*;

class WorkspaceCacheTest {
    @Test void clearsOnlySelectedWorkspaceCache(@TempDir Path root) throws Exception {
        Path a = Files.createDirectory(root.resolve("project-a"));
        Path b = Files.createDirectory(root.resolve("project-b"));
        Path source = Files.writeString(a.resolve("Main.java"), "class Main {}");
        Path caches = Files.createDirectory(root.resolve("indexes"));
        Path selected = Files.createDirectories(LanguageServers.indexCache(caches,a).resolve("nested"));
        Path other = Files.createDirectories(LanguageServers.indexCache(caches,b));
        Files.writeString(selected.resolve("index"), "stale");
        Path unrelated = Files.writeString(other.resolve("index"), "keep");
        LanguageServers.clearIndexCache(caches,a);
        assertFalse(Files.exists(selected));
        assertEquals("keep", Files.readString(unrelated));
        assertEquals("class Main {}", Files.readString(source));
    }

    @Test void completionIsOneUnambiguousLine() {
        var provider = new org.fife.ui.autocomplete.DefaultCompletionProvider();
        var item = new org.fife.ui.autocomplete.BasicCompletion(provider, "substring(int start)", "another method description");
        assertEquals("substring(int start)", CodeCompletion.rowLabel(item));
        var variable = new org.fife.ui.autocomplete.BasicCompletion(provider, "myVariable", "long type description");
        assertEquals("myVariable", CodeCompletion.rowLabel(variable));
    }
}
