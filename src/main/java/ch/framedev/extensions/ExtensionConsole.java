package ch.framedev.extensions;

import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;

/** An extension-owned, dockable UTF-8 text console (not an interactive PTY).
 * Operations are thread-safe; user-input listeners execute on the Swing event thread.
 * Closing or disabling its extension stops the owned process and discards pending output. */
public interface ExtensionConsole extends AutoCloseable {
    record ProcessSpec(List<String> command, Path directory, Map<String,String> environment) {
        public ProcessSpec {
            command=List.copyOf(command);environment=Map.copyOf(environment);
            if(command.isEmpty()||command.getFirst().isBlank()||command.stream().anyMatch(s->s.indexOf(0)>=0))throw new IllegalArgumentException("Invalid process arguments");
            directory=Objects.requireNonNull(directory).toAbsolutePath().normalize();
        }
    }
    void append(String text);
    void status(String message);
    /** -1 displays indeterminate progress; values 0..100 show a percentage. */
    void progress(int percent,String message);
    /** A user-submitted line, without newline. Process input is forwarded separately. */
    AutoCloseable onInput(Consumer<String> listener);
    /** Explicit launch, no implicit shell. At most one process per console. */
    CompletableFuture<Integer> launch(ProcessSpec spec);
    /** Queue UTF-8 input without blocking the caller. False if unavailable or queue full. */
    boolean sendInput(String text);
    void stop();
    boolean running();
    @Override void close();
}
