package ch.framedev.editor;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.nio.file.attribute.AclFileAttributeView;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.FileTime;
import java.nio.file.attribute.PosixFileAttributeView;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Objects;

/** Stage complete contents and recheck the reviewed disk version before replacing it. */
public final class TextFileIO {
    private TextFileIO() {}

    public record Version(Path target, boolean exists, String sha256, long size, FileTime modified, Object fileKey) {}

    private static Path physical(Path destination) throws IOException {
        Path path = destination.toAbsolutePath().normalize();
        if (Files.exists(path, LinkOption.NOFOLLOW_LINKS)) return path.toRealPath();
        return path.getParent().toRealPath().resolve(path.getFileName());
    }

    /** Snapshot the actual source bytes, not only the timestamp (which can be restored by other tools). */
    public static Version version(Path destination) throws IOException {
        Path target = physical(destination);
        BasicFileAttributes before;
        try { before = Files.readAttributes(target, BasicFileAttributes.class); }
        catch (NoSuchFileException missing) {
            return new Version(target, false, null, 0, null, null);
        }
        if (!before.isRegularFile()) throw new IOException("Not a regular file: " + target);
        String digest = sha256(target);
        var after = Files.readAttributes(target, BasicFileAttributes.class);
        if (before.size() != after.size() || !before.lastModifiedTime().equals(after.lastModifiedTime())
                || !Objects.equals(before.fileKey(), after.fileKey()))
            throw new IOException("File changed while reading its current version: " + target);
        return new Version(target, true, digest, after.size(), after.lastModifiedTime(), after.fileKey());
    }

    public static String sha256(Path file) throws IOException {
        try (var in = Files.newInputStream(file)) {
            var md = MessageDigest.getInstance("SHA-256");
            var buffer = new byte[16384];
            for (int count; (count = in.read(buffer)) != -1; ) md.update(buffer, 0, count);
            return HexFormat.of().formatHex(md.digest());
        } catch (NoSuchAlgorithmException impossible) { throw new AssertionError(impossible); }
    }

    static void write(Path destination, String text) throws IOException {
        write(destination, text, version(destination));
    }

    public static void write(Path destination, String text, Version expected) throws IOException {
        Path target = physical(destination);
        if (!target.equals(expected.target())) throw changed(destination);
        Path temp = Files.createTempFile(target.getParent(), ".frame-save-", ".tmp");
        try {
            try (var channel = FileChannel.open(temp, StandardOpenOption.WRITE, StandardOpenOption.TRUNCATE_EXISTING)) {
                // Restrictive permissions/ACLs belong to the replacement before any content is written.
                if (expected.exists()) copyPermissions(target, temp);
                var bytes = ByteBuffer.wrap(text.getBytes(StandardCharsets.UTF_8));
                while (bytes.hasRemaining()) channel.write(bytes);
                channel.force(true);
            }
            if (!expected.equals(version(destination))) throw changed(destination);
            if (!expected.exists()) {
                Files.move(temp, target); // Refuse to clobber a file created after the review.
                syncDirectory(target.getParent());
                return;
            }
            try {
                Files.move(temp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException unsupported) {
                replaceWithFallback(destination, expected, temp);
            }
            syncDirectory(target.getParent());
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    /**
     * Non-atomic providers keep a copy of the reviewed old bytes until replacement succeeds.
     * Do not restore on top of another writer's file if a replacement fails.
     */
    private static void replaceWithFallback(Path destination, Version expected, Path temp) throws IOException {
        Path backup = null;
        boolean retained = false;
        try {
            if (expected.exists()) {
                backup = Files.createTempFile(expected.target().getParent(), ".frame-original-", ".tmp");
                Files.copy(expected.target(), backup, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.COPY_ATTRIBUTES);
                if (!expected.sha256().equals(sha256(backup))) throw changed(destination);
                try (var channel = FileChannel.open(backup, StandardOpenOption.WRITE)) { channel.force(true); }
            }
            if (!expected.equals(version(destination))) throw changed(destination);
            try {
                Files.move(temp, expected.target(), StandardCopyOption.REPLACE_EXISTING);
            } catch (IOException failure) {
                if (backup != null) {
                    if (!Files.exists(expected.target(), LinkOption.NOFOLLOW_LINKS)) {
                        try { Files.move(backup, expected.target()); backup = null; }
                        catch (IOException recovery) { failure.addSuppressed(recovery); }
                    }
                    if (backup != null) {
                        retained = true;
                        throw new IOException("Could not replace " + destination + "; original bytes preserved in "
                                + backup.getFileName(), failure);
                    }
                }
                throw failure;
            }
        } finally {
            if (backup != null && !retained) Files.deleteIfExists(backup);
        }
    }

    private static void copyPermissions(Path source, Path target) throws IOException {
        if (Files.getFileAttributeView(source, PosixFileAttributeView.class) != null)
            Files.setPosixFilePermissions(target, Files.getPosixFilePermissions(source));
        var sourceAcl = Files.getFileAttributeView(source, AclFileAttributeView.class);
        var targetAcl = Files.getFileAttributeView(target, AclFileAttributeView.class);
        if (sourceAcl != null && targetAcl != null) targetAcl.setAcl(sourceAcl.getAcl());
    }

    private static IOException changed(Path path) {
        return new IOException("File changed after the save was reviewed. Review its current contents and save again: " + path);
    }

    /** Directory sync is best effort; some Windows/network providers prohibit opening directories. */
    static void syncDirectory(Path parent) {
        try (var channel = FileChannel.open(parent, StandardOpenOption.READ)) { channel.force(true); }
        catch (IOException | UnsupportedOperationException ignored) {}
    }
}
