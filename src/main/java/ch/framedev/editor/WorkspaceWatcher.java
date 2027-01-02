package ch.framedev.editor;

import org.eclipse.lsp4j.FileChangeType;
import java.io.IOException;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;
import java.util.function.BiConsumer;

/** Recursive, bounded source/manifest watching away from the Swing event thread. */
final class WorkspaceWatcher implements AutoCloseable {
    private static final Set<String> WATCH_ONLY_EXCLUDED = Set.of("dist", "out", "vendor", ".cache", ".framedev");
    private static final int MAX_DIRECTORIES = 4096;
    private static final int MAX_PENDING = 2048;
    private static final long WINDOW = TimeUnit.MILLISECONDS.toNanos(60);
    private static final Map<Path,Monitor> MONITORS=new HashMap<>();
    private final Monitor monitor;
    private final Subscription subscription;
    private volatile boolean closed;

    private static final class Subscription {
        final Path requested;
        final BiConsumer<Path,FileChangeType> changed;
        final Consumer<Path> uncertain;
        volatile boolean closed;
        Subscription(Path requested,BiConsumer<Path,FileChangeType> changed,Consumer<Path> uncertain){
            this.requested=requested;this.changed=changed;this.uncertain=uncertain;
        }
        void changed(Path root,Path path,FileChangeType kind){
            if(!closed)try{changed.accept(requested.resolve(root.relativize(path)),kind);}catch(RuntimeException ignored){}
        }
        void gap(Path root,Path path){
            if(!closed)try{uncertain.accept(requested.resolve(root.relativize(path)));}catch(RuntimeException ignored){}
        }
    }

    WorkspaceWatcher(Path root,BiConsumer<Path,FileChangeType> listener)throws IOException {
        this(root,listener,ignored->{});
    }
    WorkspaceWatcher(Path root,BiConsumer<Path,FileChangeType> listener,Consumer<Path> uncertain)throws IOException{
        Path requested=root.toAbsolutePath().normalize();
        Path canonical=requested.toRealPath();
        subscription=new Subscription(requested,Objects.requireNonNull(listener),Objects.requireNonNull(uncertain));
        synchronized(MONITORS){
            Monitor existing=MONITORS.get(canonical);
            if(existing==null||existing.closed){
                existing=new Monitor(canonical);
                MONITORS.put(canonical,existing);
                existing.listeners.add(subscription);
                existing.start();
            }else existing.listeners.add(subscription);
            monitor=existing;
        }
        // A subscriber attached after an incomplete scan must also know its coverage.
        monitor.ready.thenAccept(complete->{if(!complete||!monitor.complete)subscription.gap(monitor.root,monitor.root);});
    }
    CompletableFuture<Boolean> ready(){return monitor.ready.copy();}
    /** Wait off the UI thread for the final subscriber's directory scan to release handles. */
    void awaitClosed() throws Exception {
        if (closed && monitor.closed) monitor.finished.get(5, TimeUnit.SECONDS);
    }
    static int monitorCount(){synchronized(MONITORS){return MONITORS.size();}}
    @Override public void close(){
        if(closed)return;
        closed=true;subscription.closed=true;
        synchronized(MONITORS){
            monitor.listeners.remove(subscription);
            if(monitor.listeners.isEmpty()){
                MONITORS.remove(monitor.root,monitor);
                monitor.close();
            }
        }
    }

    static boolean excluded(Path path) {
        if (path.getFileName() == null) return false;
        String name = path.getFileName().toString();
        return GeneratedDirectories.contains(name) || WATCH_ONLY_EXCLUDED.contains(name) || name.endsWith("~")
                || name.startsWith(".frame-") || name.endsWith(".tmp")
                || name.endsWith(".class") || name.endsWith(".log");
    }

    private static final class Monitor {
        private final WatchService watch;
        private final Map<WatchKey, Path> directories = new HashMap<>();
        private final Map<Path, WatchKey> known = new HashMap<>();
        private final Map<Path, FileChangeType> pending = new LinkedHashMap<>();
        private final Path root;
        private final CopyOnWriteArrayList<Subscription> listeners=new CopyOnWriteArrayList<>();
        private final CompletableFuture<Boolean> ready=new CompletableFuture<>();
        private final CompletableFuture<Void> finished=new CompletableFuture<>();
        private volatile boolean complete=true;
        private long deadline;
        private volatile boolean closed;

        Monitor(Path root) throws IOException {
            this.root=root;
            watch = root.getFileSystem().newWatchService();
        }
        void start(){
            Thread.startVirtualThread(() -> {
                try {
                    register(root, null);
                    ready.complete(complete);
                    while (!closed) {
                        WatchKey key = pending.isEmpty() ? watch.take()
                                : watch.poll(Math.max(0, deadline - System.nanoTime()), TimeUnit.NANOSECONDS);
                        if (key != null) receive(key);
                        if (!pending.isEmpty() && System.nanoTime() >= deadline) flush();
                    }
                } catch (ClosedWatchServiceException ignored) {
                } catch (InterruptedException ex) { Thread.currentThread().interrupt(); if(!closed)gap(root); }
                catch (IOException|RuntimeException ex) { if(!closed)gap(root); }
                finally {
                    if(!ready.isDone())ready.complete(false);
                    if(!closed)gap(root);
                    close();
                    synchronized(MONITORS){MONITORS.remove(root,this);}
                    finished.complete(null);
                }
            });
        }

        private void gap(Path at){
            complete=false;
            for(var subscriber:listeners)subscriber.gap(root,at);
        }

        private void receive(WatchKey key) throws IOException {
            Path dir = directories.get(key);
            if (dir != null) for (WatchEvent<?> event : key.pollEvents()) {
                if (closed) return;
                if (event.kind() == StandardWatchEventKinds.OVERFLOW) {
                    // Native event queues can overflow under a bulk copy. Re-register the
                    // subtree and conservatively invalidate surviving files instead of
                    // silently ignoring the event. No unbounded historical snapshot.
                    gap(dir);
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
                    if (known.containsKey(path)) {
                        forgetSubtree(path);
                        // A known directory deletion is a real workspace change, not lost coverage.
                        enqueue(root,FileChangeType.Changed);
                    }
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
                if (removed != null) {
                    known.remove(removed,key);
                    if(!closed){
                        if(!removed.equals(root)&&!Files.exists(removed,LinkOption.NOFOLLOW_LINKS))
                            enqueue(root,FileChangeType.Changed);
                        else gap(removed);
                    }
                }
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
                for(var subscriber:listeners)subscriber.changed(root,entry.getKey(),entry.getValue());
            }
            pending.clear();
        }

        private void register(Path root, FileChangeType discovered) throws IOException {
            Files.walkFileTree(root, new SimpleFileVisitor<>() {
                @Override public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) {
                    if (closed) return FileVisitResult.TERMINATE;
                    if (!dir.equals(root) && excluded(dir)) return FileVisitResult.SKIP_SUBTREE;
                    WatchKey existing = known.get(dir);
                    if (existing != null && existing.isValid()) return FileVisitResult.CONTINUE;
                    if (existing != null) { known.remove(dir); directories.remove(existing); }
                    if (directories.size() >= MAX_DIRECTORIES) { gap(dir); return FileVisitResult.SKIP_SUBTREE; }
                    try {
                        WatchKey key = dir.register(watch, StandardWatchEventKinds.ENTRY_CREATE,
                                StandardWatchEventKinds.ENTRY_DELETE, StandardWatchEventKinds.ENTRY_MODIFY);
                        directories.put(key, dir);
                        known.put(dir, key);
                        return FileVisitResult.CONTINUE;
                    } catch (IOException ex) { gap(dir); return FileVisitResult.SKIP_SUBTREE; }
                }
                @Override public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) {
                    if (closed) return FileVisitResult.TERMINATE;
                    if (discovered != null && attrs.isRegularFile() && !excluded(file)) enqueue(file, discovered);
                    return FileVisitResult.CONTINUE;
                }
                @Override public FileVisitResult visitFileFailed(Path file, IOException ex) {
                    if(!excluded(file))gap(file);
                    return FileVisitResult.CONTINUE;
                }
            });
        }

        void close() {
            closed = true;
            try { watch.close(); } catch(IOException ignored) {}
        }
    }
}
