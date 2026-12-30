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
}
