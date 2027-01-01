package ch.framedev.editor;

import java.io.IOException;
import java.nio.file.Path;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;

/** A lease on the existing shared workspace watcher; listeners run off the EDT. */
public final class WorkspaceChanges implements AutoCloseable {
    public record Change(Path path,boolean uncertain) {}
    private final WorkspaceWatcher watcher;
    private WorkspaceChanges(WorkspaceWatcher watcher){this.watcher=watcher;}
    public static WorkspaceChanges subscribe(Path root,Consumer<Change> listener)throws IOException {
        return new WorkspaceChanges(new WorkspaceWatcher(root,
                (path,kind)->listener.accept(new Change(path,false)),
                path->listener.accept(new Change(path,true))));
    }
    public CompletableFuture<Boolean> ready(){return watcher.ready();}
    @Override public void close(){watcher.close();}
}
