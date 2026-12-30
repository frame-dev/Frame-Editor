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
    /** Register an optional stdio server and its npm packages. Trusted enabled extensions may provision Frame-local packages automatically. */
    void registerNpmLanguageServer(String language, java.util.List<String> command, java.util.List<String> packages);
    /** Platform-specific, checksum-pinned native server distribution. Executable is package-relative. */
    record ManagedArtifact(String os, String arch, String url, String sha256, String executable) {}
    /** Register a trusted native server and its platform-specific installation artifacts. */
    default void registerManagedLanguageServer(String language, java.util.List<String> command,
                                               java.util.List<ManagedArtifact> artifacts) {
        throw new UnsupportedOperationException("This Frame version does not support managed native artifacts");
    }

    /** Idempotent background preparation for a trusted enabled extension; never access Swing from this callback. */
    @FunctionalInterface interface Provisioner { void prepare() throws Exception; }
    /** Register dependency preparation during activation. Users can retry failures from Notifications. */
    default void registerProvisioner(String id, String title, Provisioner provisioner) {
        throw new UnsupportedOperationException("This Frame version does not support extension provisioners");
    }

    /** Explicitly run/retry a registered dependency preparation, for instance from an Install command. */
    default void requestProvisioning(String id) { throw new UnsupportedOperationException(); }

    /** Immutable document snapshot; offsets use Java UTF-16 indices. */
    record DocumentSnapshot(String id, Optional<Path> path, String language, String text, int revision, boolean readOnly) {}
    /** EDT-only document access, including untitled and read-only tabs. */
    default Optional<DocumentSnapshot> activeDocument() { throw new UnsupportedOperationException(); }
    default java.util.List<DocumentSnapshot> openDocuments() { throw new UnsupportedOperationException(); }
    /** Replace a range only if the identified document is still open, writable and at the expected revision. */
    default boolean editDocument(String id, int revision, int start, int end, String replacement) { throw new UnsupportedOperationException(); }
    /** Dispatch a short UI callback; callbacks from disabled extensions are ignored. */
    default void runOnUiThread(Runnable action) { throw new UnsupportedOperationException(); }
    /** Actionable in-editor notification; action runs on the EDT while the extension is enabled. */
    default void notifyUser(String title,String message,boolean error,String actionLabel,Runnable action) { throw new UnsupportedOperationException(); }
    /** Persistent extension-private data directory (shared across profiles, not inside the project). */
    default Path dataDirectory() throws java.io.IOException { throw new UnsupportedOperationException(); }
    default Optional<String> readSetting(String key) throws java.io.IOException { throw new UnsupportedOperationException(); }
    default void writeSetting(String key,String value) throws java.io.IOException { throw new UnsupportedOperationException(); }
    /** Show a dockable Swing tool panel after activation, normally from a registered command. */
    default void showToolPanel(String id,String title,javax.swing.JComponent panel) { throw new UnsupportedOperationException(); }
    /** Remove the extension-owned panel without affecting other tools. */
    default void hideToolPanel(String id) { throw new UnsupportedOperationException(); }
    /** Install a platform-selected, checksum-pinned tool into the extension's Frame-local directory. Worker thread only. */
    default Path installManagedTool(String id,java.util.List<ManagedArtifact> artifacts) throws Exception { throw new UnsupportedOperationException(); }
    /** Check for an already verified installed tool, without downloading. Worker thread only. */
    default Optional<Path> availableManagedTool(String id,java.util.List<ManagedArtifact> artifacts) throws java.io.IOException { throw new UnsupportedOperationException(); }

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
