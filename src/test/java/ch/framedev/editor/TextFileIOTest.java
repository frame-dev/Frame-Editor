package ch.framedev.editor;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.*;
import static org.junit.jupiter.api.Assertions.*;

class TextFileIOTest {
    @Test void replacesTextAndCleansTemporaryFiles(@TempDir Path root) throws Exception {
        Path file = Files.writeString(root.resolve("file.txt"), "before");
        TextFileIO.write(file, "\uFEFFafter\r\n");
        assertEquals("\uFEFFafter\r\n", Files.readString(file));
        try(var paths = Files.list(root)) { assertEquals(1, paths.count()); }
    }
    @Test void createsNewFile(@TempDir Path root) throws Exception {
        Path file = root.resolve("new.txt");
        TextFileIO.write(file, "new");
        assertEquals("new", Files.readString(file));
    }
    @Test void detectsExternalEditsWithIdenticalTimestamp(@TempDir Path root) throws Exception {
        Path file = Files.writeString(root.resolve("file.txt"), "\uFEFFbefore\r\n");
        javax.swing.SwingUtilities.invokeAndWait(() -> {
            try {
                var tab = new DocumentTab(file);
                assertFalse(tab.externallyModified());
                var stamp = Files.getLastModifiedTime(file);
                Files.writeString(file, "\uFEFFchange\r\n");
                Files.setLastModifiedTime(file, stamp);
                assertTrue(tab.externallyModified());
                tab.area.setText("saved\n");
                tab.save(file);
                assertFalse(tab.externallyModified());
                assertEquals("\uFEFFsaved\r\n", Files.readString(file));
            } catch (java.io.IOException ex) { throw new java.io.UncheckedIOException(ex); }
        });
    }
    @Test void staleApprovalCannotOverwriteExternallyEditedOrNewlyCreatedFile(@TempDir Path root) throws Exception {
        Path file = Files.writeString(root.resolve("text.txt"), "before");
        var approved = TextFileIO.version(file);
        Files.writeString(file, "change");
        Files.setLastModifiedTime(file, approved.modified());
        assertThrows(java.io.IOException.class, () -> TextFileIO.write(file, "draft", approved));
        assertEquals("change", Files.readString(file));
        Path newFile = root.resolve("new.txt");
        var absent = TextFileIO.version(newFile);
        Files.writeString(newFile, "external creation");
        assertThrows(java.io.IOException.class, () -> TextFileIO.write(newFile, "draft", absent));
        assertEquals("external creation", Files.readString(newFile));
        try (var paths = Files.list(root)) { assertEquals(2, paths.count()); }
    }
}
