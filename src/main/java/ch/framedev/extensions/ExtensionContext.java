package ch.framedev.extensions;

import java.nio.file.Path;
import java.util.Optional;

/** Extension commands run on the Swing event thread. Keep them fast. */
public interface ExtensionContext {
    Path projectFolder();
    Optional<Path> activeFile();
    Optional<String> activeText();
    void replaceSelection(String text);
    void open(Path path);
    void status(String message);
    void registerCommand(String id, String title, Runnable action);
    /** Import a validated Frame YAML theme so it is available after restarting. */
    void registerTheme(String yaml) throws java.io.IOException;
    /** Register a standard stdio LSP server command for a language ID. */
    void registerLanguageServer(String language, java.util.List<String> command);
    /** Register an optional stdio server and its npm packages. Frame asks before installing locally. */
    void registerNpmLanguageServer(String language, java.util.List<String> command, java.util.List<String> packages);
    /** A formatter transforms text off the Swing thread; no editor UI access from the callback. */
    @FunctionalInterface interface Formatter {
        String format(String source, int tabWidth) throws Exception;
    }
    default void registerFormatter(String language, String title, Formatter formatter) {
        throw new UnsupportedOperationException("This Frame version does not support formatter extensions");
    }
    /** Open the optional server installer; the user confirms any download. */
    void openLanguageExtensions(String language);
}
