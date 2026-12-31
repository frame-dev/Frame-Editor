package ch.framedev.extensions;

import java.nio.file.Path;
import java.util.Optional;

/** Extension commands run on the Swing event thread. Keep them fast. */
public interface ExtensionContext {
    /** Explicitly opened project root, or null when no project is open. Configuration browsing does not change it. */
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
    /** EDT-only canonical paths of open writable files containing unsaved edits. */
    default java.util.Set<Path> dirtyDocumentPaths() { throw new UnsupportedOperationException(); }
    /** Result of refreshing confirmed on-disk writes; skipped relative paths remain untouched. */
    record AppliedRefresh(int refreshed,java.util.List<Path> skipped) {
        public AppliedRefresh { skipped=java.util.List.copyOf(skipped); }
    }
    /** EDT-only, after a successful disk transaction. Keys are project-relative paths, values are exact accepted UTF-8 contents.
     * The host verifies the original project and disk content, and never replaces a dirty document. */
    default AppliedRefresh refreshAppliedFiles(Path project,java.util.Map<Path,String> expectedContents) {
        return new AppliedRefresh(0,java.util.List.copyOf(expectedContents.keySet()));
    }

    /** Replace a range only if the identified document is still open, writable and at the expected revision. */
    default boolean editDocument(String id, int revision, int start, int end, String replacement) { throw new UnsupportedOperationException(); }
    /** Dispatch a short UI callback; callbacks from disabled extensions are ignored. */
    default void runOnUiThread(Runnable action) { throw new UnsupportedOperationException(); }
    /** Actionable in-editor notification; action runs on the EDT while the extension is enabled. */
    default void notifyUser(String title,String message,boolean error,String actionLabel,Runnable action) { throw new UnsupportedOperationException(); }
    /** Rich notification rendered locally as safe native text. Older hosts fall back to literal source text. */
    default void notifyRich(String title,NotificationContent content,boolean error,String actionLabel,Runnable action) {
        notifyUser(title,content.source(),error,actionLabel,action);
    }
    /** Persistent extension-private data directory (shared across profiles, not inside the project). */
    default Path dataDirectory() throws java.io.IOException { throw new UnsupportedOperationException(); }
    default Optional<String> readSetting(String key) throws java.io.IOException { throw new UnsupportedOperationException(); }
    default void writeSetting(String key,String value) throws java.io.IOException { throw new UnsupportedOperationException(); }
    /** Register a typed setting during activation; Frame renders the settings form. */
    default void registerSetting(ExtensionSetting<?> setting) { throw new UnsupportedOperationException("Structured settings unavailable"); }
    /** Read the current validated value of a registered schema, or its declared default. */
    default <T> T settingValue(ExtensionSetting<T> setting) throws java.io.IOException { throw new UnsupportedOperationException("Structured settings unavailable"); }
    /** Show a dockable Swing tool panel after activation, normally from a registered command. */
    default void showToolPanel(String id,String title,javax.swing.JComponent panel) { throw new UnsupportedOperationException(); }
    /** Show a tool panel on the right by default; user docking preferences remain authoritative. */
    default void showRightToolPanel(String id,String title,javax.swing.JComponent panel) { showToolPanel(id,title,panel); }
    /** Open or reveal an extension-owned console, default bottom; EDT after activation only. */
    default ExtensionConsole openConsole(String id,String title) { throw new UnsupportedOperationException("Extension consoles are unavailable"); }
    /** Initial placement only; the user's persisted dock preference takes priority. */
    enum DockPosition { LEFT, RIGHT, BOTTOM }
    default void showToolPanel(String id,String title,javax.swing.JComponent panel,DockPosition position) { showToolPanel(id,title,panel); }
    /** Open a console with an initial dock position; saved position remains authoritative. */
    default ExtensionConsole openConsole(String id,String title,DockPosition position) { return openConsole(id,title); }
    enum ActionPlacement { MENU, TOOLBAR, ACTIVITY, EDITOR_CONTEXT }
    /** Registration during activation. Desktop shortcut is optional and never overrides an existing binding. */
    default void registerWorkbenchAction(String id,String title,java.util.Set<ActionPlacement> placements,String shortcut,Runnable action) { registerCommand(id,title,action); }
    /** Optional extension-local group and small Swing icon. Null or blank group keeps the ungrouped action. */
    default void registerWorkbenchAction(String id,String title,java.util.Set<ActionPlacement> placements,String shortcut,
                                         String group,javax.swing.Icon icon,Runnable action) {
        registerWorkbenchAction(id,title,placements,shortcut,action);
    }
    /** After the user explicitly enables this extension, invoke a lightweight EDT callback.
     * Not invoked during editor startup, automatic updates or profile switching. Do not authenticate or send requests here. */
    default void onExplicitEnable(Runnable action) {}
    enum WorkspaceEventType { PROJECT_CHANGED, ACTIVE_FILE_CHANGED, FILE_OPENED, FILE_CLOSED, FILE_SAVED }
    /** Project is null when no project is open; the active tab and lifecycle file may also be null. */
    record WorkspaceEvent(WorkspaceEventType type,java.nio.file.Path project,java.nio.file.Path activeFile,java.nio.file.Path file) {
        public WorkspaceEvent(WorkspaceEventType type,java.nio.file.Path project,java.nio.file.Path activeFile){this(type,project,activeFile,activeFile);}
    }
    /** Subscribe during activation; callbacks run on the EDT and cease when disabled. */
    default void onWorkspaceEvent(java.util.function.Consumer<WorkspaceEvent> listener) { throw new UnsupportedOperationException(); }
    /** Remove the extension-owned panel without affecting other tools. */
    default void hideToolPanel(String id) { throw new UnsupportedOperationException(); }
    /** Install a platform-selected, checksum-pinned tool into the extension's Frame-local directory. Worker thread only. */
    default Path installManagedTool(String id,java.util.List<ManagedArtifact> artifacts) throws Exception { throw new UnsupportedOperationException(); }
    /** Check for an already verified installed tool, without downloading. Worker thread only. */
    default Optional<Path> availableManagedTool(String id,java.util.List<ManagedArtifact> artifacts) throws java.io.IOException { throw new UnsupportedOperationException(); }

    /** Register an extension-local project runner during activation. Callbacks prepare
     * immutable process plans on a background thread. */
    default void registerProjectRunner(String language,String title,java.util.Set<ProjectRunner.Mode> modes,
                                       ProjectRunner runner) { throw new UnsupportedOperationException("Project runners are not supported by this Frame version"); }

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
