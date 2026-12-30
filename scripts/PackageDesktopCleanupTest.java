import com.sun.nio.file.ExtendedOpenOption;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.nio.file.attribute.DosFileAttributeView;

// Standalone Windows regression test: javac PackageDesktop.java PackageDesktopCleanupTest.java
// followed by java PackageDesktopCleanupTest. Only newly created temp files are touched.
class PackageDesktopCleanupTest {
    public static void main(String[] args) throws Exception {
        if (!System.getProperty("os.name").startsWith("Windows")) return;
        var cleanup = PackageDesktop.class.getDeclaredMethod("cleanupStage", Path.class);
        cleanup.setAccessible(true);
        Path stage = Files.createTempDirectory("frame-desktop-cleanup-test-").toRealPath();
        Path exe = Files.writeString(stage.resolve("FrameEditor.exe"), "test");
        Files.getFileAttributeView(exe, DosFileAttributeView.class).setReadOnly(true);
        cleanup.invoke(null, stage);
        if (Files.exists(stage)) throw new AssertionError("Read-only cleanup failed");

        Path lockedStage = Files.createTempDirectory("frame-desktop-cleanup-test-").toRealPath();
        Path locked = Files.writeString(lockedStage.resolve("FrameEditor.exe"), "test");
        try (var channel = FileChannel.open(locked, StandardOpenOption.READ, ExtendedOpenOption.NOSHARE_DELETE)) {
            cleanup.invoke(null, lockedStage);
            if (!Files.exists(locked)) throw new AssertionError("Expected locked entry to remain");
        } finally {
            cleanup.invoke(null, lockedStage);
        }
        if (Files.exists(lockedStage)) throw new AssertionError("Cleanup after release failed");
        System.out.println("Windows packaging cleanup regression test passed");
    }
}
