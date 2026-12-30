package ch.framedev.editor;

import java.io.IOException;
import java.nio.file.*;
import java.nio.file.attribute.PosixFileAttributeView;

/** Stage complete contents before replacing the original. */
final class TextFileIO {
    private TextFileIO() {}
    static void write(Path destination, String text) throws IOException {
        Path target = destination.toAbsolutePath().normalize();
        if (Files.isSymbolicLink(target)) target = target.toRealPath();
        Path temp = Files.createTempFile(target.getParent(), ".frame-save-", ".tmp");
        try {
            Files.writeString(temp, text);
            if (Files.exists(target) && Files.getFileAttributeView(target, PosixFileAttributeView.class) != null)
                Files.setPosixFilePermissions(temp, Files.getPosixFilePermissions(target));
            try {
                Files.move(temp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException unsupported) {
                Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(temp);
        }
    }
}
