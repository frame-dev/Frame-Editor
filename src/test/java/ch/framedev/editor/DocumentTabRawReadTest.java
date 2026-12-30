package ch.framedev.editor;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import javax.swing.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.concurrent.FutureTask;
import static org.junit.jupiter.api.Assertions.*;

class DocumentTabRawReadTest {
    @Test void rawFingerprintPreservesBomAndStrictUtf8(@TempDir Path directory) throws Exception {
        Path file = directory.resolve("test.java");
        String source = "\uFEFFclass Example {\r\n// valid \uFFFD \uD83D\uDE00\r\n}\r\n";
        Files.writeString(file, source, StandardCharsets.UTF_8);
        var task = new FutureTask<>(() -> {
            DocumentTab tab = new DocumentTab(file);
            assertEquals(source.substring(1).replace("\r\n", "\n"), tab.area.getText());
            assertEquals(TextFileIO.sha256(file), tab.savedFingerprint());
            assertFalse(tab.externallyModified());
            tab.save(file);
            assertEquals(source, Files.readString(file));
            assertEquals(TextFileIO.sha256(file), tab.savedFingerprint());
            Path invalid = Files.write(directory.resolve("invalid.java"), new byte[] {(byte)0xc3, (byte)0x28});
            assertThrows(java.nio.charset.CharacterCodingException.class, () -> new DocumentTab(invalid));
            return null;
        });
        SwingUtilities.invokeAndWait(task);
        task.get();
    }
}
