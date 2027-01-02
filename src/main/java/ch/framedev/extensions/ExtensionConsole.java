package ch.framedev.extensions;

import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;

/** An extension-owned, dockable UTF-8 text console (not an interactive PTY).
 * Operations are thread-safe; user-input listeners execute on the Swing event thread.
 * Closing or disabling its extension stops the owned process and discards pending output. */
public interface ExtensionConsole extends AutoCloseable {
    /**
     * Immutable argument-vector process launch request; the directory is normalized and collections are copied.
     * @param command ordered executable and argument vector; no implicit shell
     * @param directory working directory path
     * @param environment explicit process environment entries
     */
    record ProcessSpec(List<String> command, Path directory, Map<String,String> environment) {
        /**
         * Creates a ProcessSpec with the documented component values.
         * @param command ordered executable and argument vector; no implicit shell
         * @param directory working directory path
         * @param environment explicit process environment entries
         */
        public ProcessSpec {
            command=List.copyOf(command);environment=Map.copyOf(environment);
            if(command.isEmpty()||command.getFirst().isBlank()||command.stream().anyMatch(s->s.indexOf(0)>=0))throw new IllegalArgumentException("Invalid process arguments");
            directory=Objects.requireNonNull(directory).toAbsolutePath().normalize();
        }
    }
    /**
     * Append UTF-8 text to the owned console without blocking the caller.
     * @param text literal or replacement text for this operation
     */
    void append(String text);
    /**
     * Update the owned console status label.
     * @param message human-readable status or diagnostic text
     */
    void status(String message);
    /**
     * -1 displays indeterminate progress; values 0..100 show a percentage.
     * @param percent progress percentage from 0 through 100, or -1 for indeterminate progress
     * @param message human-readable status or diagnostic text
     */
    void progress(int percent,String message);
    /**
     * A user-submitted line, without newline. Process input is forwarded separately.
     * @param listener callback owned by the active extension
     * @return an owned subscription handle that can release the listener
     */
    AutoCloseable onInput(Consumer<String> listener);
    /**
     * Explicit launch, no implicit shell. At most one process per console.
     * @param spec immutable argument-vector process specification
     * @return future completed with the owned process exit code or exceptional failure
     */
    CompletableFuture<Integer> launch(ProcessSpec spec);
    /**
     * Queue UTF-8 input without blocking the caller. False if unavailable or queue full.
     * @param text literal or replacement text for this operation
     * @return true if the input was accepted for delivery
     */
    boolean sendInput(String text);
    /** Request cancellation of the currently owned process. */
    void stop();
    /**
     * Check whether an owned process is currently running.
     * @return true while the owned process is active
     */
    boolean running();
    /** Close the console and release its owned resources and process. */
    @Override void close();
}
