package ch.framedev.editor;

import org.eclipse.lsp4j.FileChangeType;
import java.io.IOException;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.*;
import java.util.function.BiConsumer;

/** Recursive, bounded source/manifest watching away from the Swing event thread. */
final class WorkspaceWatcher implements AutoCloseable {
    private static final Set<String> EXCLUDED = Set.of("node_modules", "target", "build", "dist",
            "out", "vendor", "__pycache__", ".git", ".gradle", ".idea", ".venv", ".cache", ".framedev");
    private static final int MAX_DIRECTORIES = 4096;
    private final WatchService watch;
    private final Map<WatchKey, Path> directories = new HashMap<>();
    private final BiConsumer<Path, FileChangeType> listener;
    private volatile boolean closed;

    WorkspaceWatcher(Path root, BiConsumer<Path, FileChangeType> listener) throws IOException {
        this.listener = listener;
        watch = root.getFileSystem().newWatchService();
        Thread.startVirtualThread(() -> {
            try {
                register(root);
                while (!closed) {
                    WatchKey key = watch.take();
                    Path dir = directories.get(key);
                    if (dir != null) for (WatchEvent<?> event : key.pollEvents()) {
                        if (event.kind() == StandardWatchEventKinds.OVERFLOW) continue;
                        Path path = dir.resolve((Path) event.context());
                        if (excluded(path)) continue;
                        if (event.kind() == StandardWatchEventKinds.ENTRY_CREATE && Files.isDirectory(path)) {
                            register(path);
                            continue;
                        }
                        if (Files.isDirectory(path)) continue;
                        FileChangeType type = event.kind() == StandardWatchEventKinds.ENTRY_CREATE
                                ? FileChangeType.Created : event.kind() == StandardWatchEventKinds.ENTRY_DELETE
                                ? FileChangeType.Deleted : FileChangeType.Changed;
                        listener.accept(path, type);
                    }
                    if (!key.reset()) directories.remove(key);
                }
            } catch (ClosedWatchServiceException ignored) {
            } catch (InterruptedException ex) { Thread.currentThread().interrupt();
            } catch (IOException ignored) { /* explicit save notifications remain available */ }
            finally { close(); }
        });
    }

    static boolean excluded(Path path) {
        String name = path.getFileName().toString();
        return EXCLUDED.contains(name) || name.endsWith("~")
                || name.startsWith(".frame-") || name.endsWith(".tmp")
                || name.endsWith(".class") || name.endsWith(".log");
    }

    private void register(Path root) throws IOException {
        Files.walkFileTree(root, new SimpleFileVisitor<>() {
            @Override public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) throws IOException {
                if (closed || directories.size() >= MAX_DIRECTORIES) return FileVisitResult.TERMINATE;
                if (!dir.equals(root) && excluded(dir)) return FileVisitResult.SKIP_SUBTREE;
                try {
                    WatchKey key = dir.register(watch, StandardWatchEventKinds.ENTRY_CREATE,
                            StandardWatchEventKinds.ENTRY_DELETE, StandardWatchEventKinds.ENTRY_MODIFY);
                    directories.put(key, dir);
                    return FileVisitResult.CONTINUE;
                } catch (IOException ex) { return FileVisitResult.SKIP_SUBTREE; }
            }
            @Override public FileVisitResult visitFileFailed(Path file, IOException ex) {
                return FileVisitResult.CONTINUE;
            }
        });
    }

    @Override public void close() {
        closed = true;
        try { watch.close(); } catch(IOException ignored) {}
    }
}
