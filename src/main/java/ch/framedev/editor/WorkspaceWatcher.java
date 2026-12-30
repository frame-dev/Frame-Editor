package ch.framedev.editor;

import org.eclipse.lsp4j.FileChangeType;
import java.io.IOException;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.function.BiConsumer;

/** Recursive, bounded source/manifest watching away from the Swing event thread. */
final class WorkspaceWatcher implements AutoCloseable {
    private static final Set<String> EXCLUDED = Set.of("node_modules", "target", "build", "dist",
            "out", "vendor", "__pycache__", ".git", ".gradle", ".idea", ".venv", ".cache", ".framedev");
    private static final int MAX_DIRECTORIES = 4096;
    private static final int MAX_PENDING = 2048;
    private static final long WINDOW = TimeUnit.MILLISECONDS.toNanos(60);
    private final WatchService watch;
    private final Map<WatchKey, Path> directories = new HashMap<>();
    private final Map<Path, WatchKey> known = new HashMap<>();
    private final Map<Path, FileChangeType> pending = new LinkedHashMap<>();
    private final BiConsumer<Path, FileChangeType> listener;
    private long deadline;
    private volatile boolean closed;

    WorkspaceWatcher(Path root, BiConsumer<Path, FileChangeType> listener) throws IOException {
        this.listener = listener;
        watch = root.getFileSystem().newWatchService();
        Thread.startVirtualThread(() -> {
            try {
                register(root, null);
                while (!closed) {
                    WatchKey key = pending.isEmpty() ? watch.take()
                            : watch.poll(Math.max(0, deadline - System.nanoTime()), TimeUnit.NANOSECONDS);
                    if (key != null) receive(key);
                    if (!pending.isEmpty() && System.nanoTime() >= deadline) flush();
                }
            } catch (ClosedWatchServiceException ignored) {
            } catch (InterruptedException ex) { Thread.currentThread().interrupt();
            } catch (IOException ignored) { /* explicit save notifications remain available */ }
            finally { close(); }
        });
    }

    private void receive(WatchKey key) throws IOException {
        Path dir = directories.get(key);
        if (dir != null) for (WatchEvent<?> event : key.pollEvents()) {
            if (closed) return;
            if (event.kind() == StandardWatchEventKinds.OVERFLOW) {
                // Native event queues can overflow under a bulk copy. Re-register the
                // subtree and conservatively invalidate surviving files instead of
                // silently ignoring the event. No unbounded historical snapshot.
                register(dir, FileChangeType.Changed);
                continue;
            }
            Path path = dir.resolve((Path) event.context());
            if (excluded(path)) continue;
            if (event.kind() == StandardWatchEventKinds.ENTRY_CREATE) {
                if (Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS)) {
                    // A populated directory can be moved into the workspace in one
                    // event; its children existed before any watch key was registered.
                    register(path, FileChangeType.Created);
                } else enqueue(path, FileChangeType.Created);
            } else if (event.kind() == StandardWatchEventKinds.ENTRY_DELETE) {
                if (known.containsKey(path)) forgetSubtree(path);
                enqueue(path, FileChangeType.Deleted);
            } else if (!known.containsKey(path)) {
                // Most events are regular-file modifications; no filesystem stat per
                // write. Registered directories are already known and excluded folders
                // were filtered before registration.
                enqueue(path, FileChangeType.Changed);
            }
        }
        if (!key.reset()) {
            Path removed = directories.remove(key);
            if (removed != null) known.remove(removed, key);
        }
    }

    private void forgetSubtree(Path root) {
        var iterator = known.entrySet().iterator();
        while (iterator.hasNext()) {
            var item = iterator.next();
            if (item.getKey().startsWith(root)) {
                item.getValue().cancel();
                directories.remove(item.getValue());
                iterator.remove();
            }
        }
    }

    private void enqueue(Path path, FileChangeType next) {
        if (pending.isEmpty()) deadline = System.nanoTime() + WINDOW;
        pending.merge(path, next, (old, value) -> {
            if (old == FileChangeType.Created && value == FileChangeType.Changed) return old;
            if (old == FileChangeType.Deleted && value == FileChangeType.Created) return FileChangeType.Changed;
            if (old == FileChangeType.Deleted && value == FileChangeType.Changed) return old;
            return value;
        });
        // Bound memory and ensure continuous changes can't starve old notifications.
        if (pending.size() >= MAX_PENDING || System.nanoTime() >= deadline) flush();
    }

    private void flush() {
        if (closed) { pending.clear(); return; }
        for (var entry : pending.entrySet()) {
            if (closed) break;
            listener.accept(entry.getKey(), entry.getValue());
        }
        pending.clear();
    }

    static boolean excluded(Path path) {
        if (path.getFileName() == null) return false;
        String name = path.getFileName().toString();
        return EXCLUDED.contains(name) || name.endsWith("~")
                || name.startsWith(".frame-") || name.endsWith(".tmp")
                || name.endsWith(".class") || name.endsWith(".log");
    }

    private void register(Path root, FileChangeType discovered) throws IOException {
        Files.walkFileTree(root, new SimpleFileVisitor<>() {
            @Override public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) {
                if (closed) return FileVisitResult.TERMINATE;
                if (!dir.equals(root) && excluded(dir)) return FileVisitResult.SKIP_SUBTREE;
                WatchKey existing = known.get(dir);
                if (existing != null && existing.isValid()) return FileVisitResult.CONTINUE;
                if (existing != null) { known.remove(dir); directories.remove(existing); }
                if (directories.size() >= MAX_DIRECTORIES) return FileVisitResult.SKIP_SUBTREE;
                try {
                    WatchKey key = dir.register(watch, StandardWatchEventKinds.ENTRY_CREATE,
                            StandardWatchEventKinds.ENTRY_DELETE, StandardWatchEventKinds.ENTRY_MODIFY);
                    directories.put(key, dir);
                    known.put(dir, key);
                    return FileVisitResult.CONTINUE;
                } catch (IOException ex) { return FileVisitResult.SKIP_SUBTREE; }
            }
            @Override public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) {
                if (closed) return FileVisitResult.TERMINATE;
                if (discovered != null && attrs.isRegularFile() && !excluded(file)) enqueue(file, discovered);
                return FileVisitResult.CONTINUE;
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
