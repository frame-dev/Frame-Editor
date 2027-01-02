package ch.framedev.extensions;

import java.nio.file.Path;
import java.util.Optional;

/** Extension commands run on the Swing event thread. Keep them fast. */
public interface ExtensionContext {
    /**
     * Versioned host capability snapshot. Unknown on implementations without explicit negotiation.
     * @return immutable supported host capability snapshot, or unknown on older implementations
     */
    default ExtensionCapabilities capabilities() { return ExtensionCapabilities.unknown(); }
    /**
     * Explicitly opened project root, or null when no project is open. Configuration browsing does not change it.
     * @return explicit selected project root, or null when no project is open
     */
    Path projectFolder();
    /**
     * Return the active tab path, if the tab represents a file. Query from the EDT.
     * @return active file path, or empty for an untitled or absent tab
     */
    Optional<Path> activeFile();
    /**
     * Read active editor text, including unsaved changes. Query from the EDT.
     * @return active buffer contents, or empty when no document is active
     */
    Optional<String> activeText();
    /**
     * Replace the active writable selection or insert at the caret. Invoke on the EDT from a user action.
     * @param text literal or replacement text for this operation
     */
    void replaceSelection(String text);
    /**
     * Open a file in the editor using the host UI. Invoke on the EDT.
     * @param path file to open in the editor
     */
    void open(Path path);
    /**
     * Show a short status message in the editor.
     * @param message human-readable status or diagnostic text
     */
    void status(String message);
    /**
     * Register an extension-local command during activation; invocation is on the EDT and requires user action.
     * @param id stable owner-local identifier; must be valid for the contribution
     * @param title human-readable contribution title
     * @param action short action invoked by the host on the EDT
     */
    void registerCommand(String id, String title, Runnable action);
    /**
     * Import a validated Frame YAML theme so it is available after restarting.
     * @param yaml Frame YAML definition to validate before registration
     * @throws java.io.IOException if the requested persistent data, file or tool operation cannot be completed
     */
    void registerTheme(String yaml) throws java.io.IOException;
    /**
     * Register a Frame language YAML definition during activation; applies only while this extension is enabled.
     * Explicit user syntax definitions take priority. No files are written to the user's configuration.
     * @param yaml Frame YAML definition to validate before registration
     */
    default void registerSyntax(String yaml) {
        throw new UnsupportedOperationException("This Frame version does not support extension syntax definitions");
    }
    /** Feature identifiers describe actually advertised, local, or contributed integration paths. */
    enum LanguageFeature {
        /** Code completion. */ COMPLETION,
        /** Go to definition. */ DEFINITION,
        /** Go to declaration. */ DECLARATION,
        /** Go to type definition. */ TYPE_DEFINITION,
        /** Go to implementation. */ IMPLEMENTATION,
        /** Find references. */ REFERENCES,
        /** Document-local symbol navigation. */ DOCUMENT_SYMBOLS,
        /** Workspace symbol search. */ WORKSPACE_SYMBOLS,
        /** Diagnostic reporting. */ DIAGNOSTICS,
        /** Source formatting. */ FORMATTING,
        /** Code actions and quick fixes. */ CODE_ACTIONS,
        /** Symbol rename. */ RENAME,
        /** Explicit run action. */ RUN,
        /** Explicit build action. */ BUILD,
        /** Explicit debug action. */ DEBUG,
        /** Explicit test-run action. */ TEST_RUN,
        /** Test discovery and execution surface. */ TEST_EXPLORER
    }
    /**
     * The ready server's initialization capabilities, host-local paths and enabled contributions are separate.
     * Diagnostics are only observed for this exact current server/document version; pull diagnostics are not claimed.
     * @param language language identifier recognized by the host
     * @param serverName optional name of the associated language server
     * @param serverReady whether the actual language server is initialized
     * @param advertised features advertised by the ready language server
     * @param local language features supplied locally by the host
     * @param contributed features provided by enabled extensions
     * @param diagnosticsObserved whether diagnostics were observed for the matching server/document revision
     */
    record LanguageSupport(String language,Optional<String> serverName,boolean serverReady,
                           java.util.Set<LanguageFeature> advertised,java.util.Set<LanguageFeature> local,
                           java.util.Set<LanguageFeature> contributed,boolean diagnosticsObserved){
        /**
         * Creates a LanguageSupport with the documented component values.
         * @param language language identifier recognized by the host
         * @param serverName optional name of the associated language server
         * @param serverReady whether the actual language server is initialized
         * @param advertised features advertised by the ready language server
         * @param local language features supplied locally by the host
         * @param contributed features provided by enabled extensions
         * @param diagnosticsObserved whether diagnostics were observed for the matching server/document revision
         */
        public LanguageSupport{java.util.Objects.requireNonNull(language);java.util.Objects.requireNonNull(serverName);
            advertised=java.util.Set.copyOf(advertised);local=java.util.Set.copyOf(local);contributed=java.util.Set.copyOf(contributed);}
    }
    /**
     * EDT: inspect a still-open exact current document in the supplied workspace generation.
     * @param scope captured workspace and profile generation
     * @param document immutable document snapshot with exact revision
     * @return matching language integration snapshot, or empty when unavailable or stale
     */
    default Optional<LanguageSupport> languageSupport(WorkspaceSnapshot scope,DocumentSnapshot document){return Optional.empty();}
    /**
     * EDT explicit user action: invoke a supported existing editor feature only if scope/document still match.
     * Existing reviews, runtime validation, user selection and cancellation remain authoritative.
     * @param scope captured workspace and profile generation
     * @param document immutable document snapshot with exact revision
     * @param feature requested language feature
     * @return true when an eligible supported feature was dispatched
     */
    default boolean invokeLanguageFeature(WorkspaceSnapshot scope,DocumentSnapshot document,LanguageFeature feature){
        throw new UnsupportedOperationException("Language feature dispatch unavailable");
    }

    /**
     * Register a standard stdio LSP server command for a language ID.
     * @param language language identifier recognized by the host
     * @param command ordered executable and argument vector; no implicit shell
     */
    void registerLanguageServer(String language, java.util.List<String> command);
    /**
     * Register an optional stdio server and its npm packages. Trusted enabled extensions may provision Frame-local packages automatically.
     * @param language language identifier recognized by the host
     * @param command ordered executable and argument vector; no implicit shell
     * @param packages declared npm package names and optional pinned versions
     */
    void registerNpmLanguageServer(String language, java.util.List<String> command, java.util.List<String> packages);
    /**
     * Platform-specific, checksum-pinned native server distribution. Executable is package-relative.
     * @param os supported operating system identifier
     * @param arch supported native CPU architecture identifier
     * @param url HTTPS distribution URL for the pinned artifact
     * @param sha256 expected SHA-256 checksum of the downloadable artifact
     * @param executable package-relative executable path
     */
    record ManagedArtifact(String os, String arch, String url, String sha256, String executable) {}
    /**
     * Register a trusted native server and its platform-specific installation artifacts.
     * @param language language identifier recognized by the host
     * @param command ordered executable and argument vector; no implicit shell
     * @param artifacts platform-specific checksum-pinned artifact candidates
     */
    default void registerManagedLanguageServer(String language, java.util.List<String> command,
                                               java.util.List<ManagedArtifact> artifacts) {
        throw new UnsupportedOperationException("This Frame version does not support managed native artifacts");
    }

    /** Idempotent background preparation for a trusted enabled extension; never access Swing from this callback. */
    @FunctionalInterface interface Provisioner {
        /**
     * Prepare an explicitly approved dependency off the EDT; keep the operation idempotent.
     * @throws Exception if activation, preparation, or callback execution cannot complete successfully
     */
    void prepare() throws Exception; }
    /**
     * Register dependency preparation during activation. Users can retry failures from Notifications.
     * @param id stable owner-local identifier; must be valid for the contribution
     * @param title human-readable contribution title
     * @param provisioner background dependency preparation callback
     */
    default void registerProvisioner(String id, String title, Provisioner provisioner) {
        throw new UnsupportedOperationException("This Frame version does not support extension provisioners");
    }

    /**
     * Explicitly run/retry a registered dependency preparation, for instance from an Install command.
     * @param id stable owner-local identifier; must be valid for the contribution
     */
    default void requestProvisioning(String id) { throw new UnsupportedOperationException(); }

    /**
     * Immutable document snapshot; offsets use Java UTF-16 indices.
     * @param id stable open-document identifier
     * @param path optional file path; empty for an untitled tab
     * @param language language identifier recognized by the host
     * @param text literal or replacement text for this operation
     * @param revision exact captured document revision
     * @param readOnly whether the captured document cannot be edited
     */
    record DocumentSnapshot(String id, Optional<Path> path, String language, String text, int revision, boolean readOnly) {}
    /**
     * EDT-only document access, including untitled and read-only tabs.
     * @return current immutable active document, or empty when no document is open
     */
    default Optional<DocumentSnapshot> activeDocument() { throw new UnsupportedOperationException(); }
    /**
     * Immutable active editor selection; offsets use the same UTF-16 document revision as the snapshot.
     * @param document immutable document snapshot with exact revision
     * @param start inclusive UTF-16 start offset
     * @param end exclusive UTF-16 end offset
     */
    record DocumentSelection(DocumentSnapshot document,int start,int end) {
        /**
         * Creates a DocumentSelection with the documented component values.
         * @param document immutable document snapshot with exact revision
         * @param start inclusive UTF-16 start offset
         * @param end exclusive UTF-16 end offset
         */
        public DocumentSelection { java.util.Objects.requireNonNull(document);if(start<0||end<=start||end>document.text().length())throw new IllegalArgumentException("Invalid selection"); }
        /**
         * Extract the nonempty selected substring from the immutable captured revision.
         * @return the captured selected substring
         */
        public String selectedText(){return document.text().substring(start,end);}
    }
    /**
     * EDT-only selection access. Empty means no nonempty selection or an older host.
     * @return immutable nonempty selection, or empty when absent
     */
    default Optional<DocumentSelection> activeSelection(){return Optional.empty();}
    /**
     * Capture immutable snapshots of currently open documents on the EDT.
     * @return immutable snapshots of all open documents
     */
    default java.util.List<DocumentSnapshot> openDocuments() { throw new UnsupportedOperationException(); }
    /**
     * EDT-only canonical paths of open writable files containing unsaved edits.
     * @return canonical paths of open writable dirty documents
     */
    default java.util.Set<Path> dirtyDocumentPaths() { throw new UnsupportedOperationException(); }
    /**
     * Result of refreshing confirmed on-disk writes; skipped relative paths remain untouched.
     * @param refreshed number of documents refreshed successfully
     * @param skipped project-relative paths that were not refreshed
     */
    record AppliedRefresh(int refreshed,java.util.List<Path> skipped) {
        /**
         * Creates an AppliedRefresh with the documented component values.
         * @param refreshed number of documents refreshed successfully
         * @param skipped project-relative paths that were not refreshed
         */
        public AppliedRefresh { skipped=java.util.List.copyOf(skipped); }
    }
    /** Source-free document lifecycle/change notices including untitled tabs. Callback on EDT. */
    enum DocumentEventType {
        /** Document opened. */ OPENED,
        /** Document revision changed. */ CHANGED,
        /** Document saved. */ SAVED,
        /** Document closed. */ CLOSED
    }
    /**
     * Source-free lifecycle notice for a single editor document and revision.
     * @param type lifecycle event category
     * @param id stable open-document identifier
     * @param path optional file path; empty for an untitled tab
     * @param revision exact captured document revision
     */
    record DocumentEvent(DocumentEventType type, String id, Optional<Path> path, int revision) {}
    /**
     * Subscribe during activation to document lifecycle notices on the EDT; the host removes the listener on unload.
     * @param listener callback owned by the active extension
     */
    default void onDocumentEvent(java.util.function.Consumer<DocumentEvent> listener) {
        throw new UnsupportedOperationException("Document events unavailable");
    }
    /**
     * Bounded immutable contents of open project buffers only. Omitted documents are counted.
     * @param project explicit selected project path; null where the contract permits no project
     * @param profile active extension profile identifier
     * @param generation workspace generation used to reject stale work
     * @param documents immutable captured document snapshots
     * @param omitted number of documents omitted by snapshot limits
     */
    record WorkspaceSnapshot(Path project, String profile, long generation,
                             java.util.List<DocumentSnapshot> documents, int omitted) {
        /**
         * Creates a WorkspaceSnapshot with the documented component values.
         * @param project explicit selected project path; null where the contract permits no project
         * @param profile active extension profile identifier
         * @param generation workspace generation used to reject stale work
         * @param documents immutable captured document snapshots
         * @param omitted number of documents omitted by snapshot limits
         */
        public WorkspaceSnapshot { documents=java.util.List.copyOf(documents); }
    }
    /**
     * Capture the bounded current workspace and open project buffers on the EDT.
     * @return bounded immutable snapshot of current workspace and open project buffers
     */
    default WorkspaceSnapshot workspaceSnapshot() { throw new UnsupportedOperationException("Workspace snapshots unavailable"); }
    /**
     * Work is cooperative: check cancellation and promptly return when interrupted. Never access Swing here.
     * @param <T> typed value or task result type
     */
    @FunctionalInterface interface TaskWork<T> {
        /**
     * Perform cooperative background work using only the captured snapshot and cancellation token.
     * @param snapshot immutable bounded captured workspace
     * @param cancellation cooperative cancellation token
     * @return local task result for the live-scope success callback
     * @throws Exception if activation, preparation, or callback execution cannot complete successfully
     */
    T run(WorkspaceSnapshot snapshot, Cancellation cancellation) throws Exception; }
    /** Cooperative cancellation token for background tasks. Do not access the editor or Swing from workers. */
    interface Cancellation {
        /**
         * Check whether cancellation has been requested.
         * @return true if cancellation was requested
         */
        boolean isCancelled();
        /** Throw a cancellation exception when cancellation is requested. */
        default void checkCancelled() { if(isCancelled())throw new java.util.concurrent.CancellationException(); }
    }
    /** Lifecycle-owned handle for an asynchronous task; cancellation suppresses completion callbacks. */
    interface TaskHandle { /** Request cooperative cancellation of the task. */
    void cancel(); /**
     * Check whether cancellation has been requested.
     * @return true if cancellation was requested
     */
    boolean isCancelled(); /**
     * Check whether task execution has ended.
     * @return true when the task has finished
     */
    boolean isDone(); }
    /**
     * Start from an EDT user action. Completion/error runs on EDT only while this scope remains live.
     * Cancellation suppresses completion; bounded immutable snapshot is captured by the host.
     * @param <T> typed value or task result type
     * @param work cooperative task receiving an immutable captured workspace
     * @param success EDT completion callback while scope remains active
     * @param failure EDT error callback while scope remains active
     * @return lifecycle-owned cancellation and completion handle
     */
    default <T> TaskHandle submitTask(TaskWork<T> work, java.util.function.Consumer<T> success,
                                      java.util.function.Consumer<Exception> failure) {
        throw new UnsupportedOperationException("Extension tasks unavailable");
    }
    /**
     * One replacement per open project document; UTF-16 offsets and exact captured revision.
     * @param documentId stable open-document identifier
     * @param revision exact captured document revision
     * @param start inclusive UTF-16 start offset
     * @param end exclusive UTF-16 end offset
     * @param text literal or replacement text for this operation
     */
    record WorkspaceReplacement(String documentId, int revision, int start, int end, String text) {
        /**
         * Creates a WorkspaceReplacement with the documented component values.
         * @param documentId stable open-document identifier
         * @param revision exact captured document revision
         * @param start inclusive UTF-16 start offset
         * @param end exclusive UTF-16 end offset
         * @param text literal or replacement text for this operation
         */
        public WorkspaceReplacement { java.util.Objects.requireNonNull(documentId); java.util.Objects.requireNonNull(text); }
    }
    /** Outcome of a reviewed workspace edit; only APPLIED means the editor buffers changed. */
    enum WorkspaceEditResult {
        /** Reviewed edits were applied to matching editor buffers. */ APPLIED,
        /** The operation was cancelled; no successful result is implied. */ CANCELLED,
        /** The captured context or revision is no longer current. */ STALE,
        /** The supplied edits are invalid. */ INVALID
    }
    /**
     * EDT, explicit user action. Reviews every changed buffer before applying; never writes disk.
     * Revalidates scope and revisions after the review dialog.
     * @param snapshot immutable bounded captured workspace
     * @param edits reviewable replacements against captured revisions
     * @return outcome indicating applied, cancelled, stale or invalid edits
     */
    default WorkspaceEditResult reviewWorkspaceEdits(WorkspaceSnapshot snapshot,
                                                     java.util.List<WorkspaceReplacement> edits) {
        throw new UnsupportedOperationException("Reviewed workspace edits unavailable");
    }

    /**
     * EDT-only, after a successful disk transaction. Keys are project-relative paths, values are exact accepted UTF-8 contents.
     * The host verifies the original project and disk content, and never replaces a dirty document.
     * @param project explicit selected project path; null where the contract permits no project
     * @param expectedContents project-relative paths and exact accepted UTF-8 contents
     * @return counts and skipped paths for the validated refresh
     */
    default AppliedRefresh refreshAppliedFiles(Path project,java.util.Map<Path,String> expectedContents) {
        return new AppliedRefresh(0,java.util.List.copyOf(expectedContents.keySet()));
    }

    /**
     * An immutable, explicit request for a single insertion at the active caret.
     * The host checks request identity, document, revision, project and caret before display or acceptance.
     * @param document immutable document snapshot with exact revision
     * @param caretOffset UTF-16 caret offset in the captured document
     * @param requestId unique host request identity used to detect stale requests
     */
    record InlineSuggestionRequest(DocumentSnapshot document,int caretOffset,String requestId) {}
    /** Safe, source-free reason why an active inline suggestion was invalidated. */
    enum InlineSuggestionCancelReason {
        /** Caret or selection changed. */ CARET_OR_SELECTION_CHANGED,
        /** Document text was edited. */ DOCUMENT_EDITED,
        /** Editor lost focus. */ FOCUS_LOST,
        /** Workspace or profile changed. */ WORKSPACE_CHANGED,
        /** User rejected the suggestion with Escape. */ ESCAPE,
        /** Completion interaction invalidated the preview. */ COMPLETION_INTERACTION,
        /** Another provider request replaced this one. */ PROVIDER_REPLACED,
        /** The provider cancelled the request. */ PROVIDER_CANCELLED,
        /** The owning extension closed or was disabled. */ EXTENSION_CLOSED,
        /** The request no longer matches editor context. */ STALE_CONTEXT,
        /** The preview cannot safely be displayed. */ PREVIEW_UNAVAILABLE
    }
    /**
     * EDT-only: capture an active writable document with a single unselected caret.
     * Invoke from an explicit user command or an opt-in automatic typing callback. onCancel must be short and release provider work.
     * @param onCancel short provider cancellation callback; release pending work
     * @return exact captured request, or empty when no eligible caret exists
     */
    default Optional<InlineSuggestionRequest> beginInlineSuggestion(Runnable onCancel) {
        throw new UnsupportedOperationException("Inline suggestions unavailable");
    }
    /**
     * EDT-only request with a source-free cancellation reason; older hosts report generic stale context.
     * @param onCancel short provider cancellation callback; release pending work
     * @return exact captured request, or empty when no eligible caret exists
     */
    default Optional<InlineSuggestionRequest> beginInlineSuggestion(java.util.function.Consumer<InlineSuggestionCancelReason> onCancel) {
        java.util.Objects.requireNonNull(onCancel);
        return beginInlineSuggestion(()->onCancel.accept(InlineSuggestionCancelReason.STALE_CONTEXT));
    }
    /**
     * EDT-only: show an insertion preview for this exact request, without changing the document.
     * False means stale, cancelled or not safely displayable. User accepts with Tab (or Ctrl+Alt+Enter), or rejects with Escape.
     * @param request immutable explicit request for this operation
     * @param insertion proposed text to insert only after user acceptance
     * @return true if the matching preview was safely displayed
     */
    default boolean showInlineSuggestion(InlineSuggestionRequest request,String insertion) {
        throw new UnsupportedOperationException("Inline suggestions unavailable");
    }
    /**
     * EDT-only: cancel this extension's request and clear any preview.
     * @param request immutable explicit request for this operation
     */
    default void cancelInlineSuggestion(InlineSuggestionRequest request) {
        throw new UnsupportedOperationException("Inline suggestions unavailable");
    }
    /**
     * Register an EDT notification after ordinary editor typing settles. No source text is provided or copied until the extension explicitly begins a suggestion. Register during activation; disabled extensions receive no callbacks. The extension must independently respect its user opt-in, privacy settings and throttling.
     * @param callback short host-invoked callback
     */
    default void onInlineSuggestionTrigger(Runnable callback) { throw new UnsupportedOperationException("Automatic inline suggestions unavailable"); }
    /**
     * Like onInlineSuggestionTrigger, but return false to retry the same unchanged idle caret briefly (e.g. provider still cancelling/throttled). Return true when consumed or disabled. No text is copied by host retries.
     * @param callback short host-invoked callback
     */
    default void onInlineSuggestionTriggerRetry(java.util.function.BooleanSupplier callback) {
        java.util.Objects.requireNonNull(callback);onInlineSuggestionTrigger(()->{callback.getAsBoolean();});
    }
    /**
     * Replace a range only if the identified document is still open, writable and at the expected revision.
     * @param id stable open-document identifier
     * @param revision exact captured document revision
     * @param start inclusive UTF-16 start offset
     * @param end exclusive UTF-16 end offset
     * @param replacement text replacing the identified UTF-16 range
     * @return true if the identified writable matching revision was edited
     */
    default boolean editDocument(String id, int revision, int start, int end, String replacement) { throw new UnsupportedOperationException(); }
    /**
     * Dispatch a short UI callback; callbacks from disabled extensions are ignored.
     * @param action short action invoked by the host on the EDT
     */
    default void runOnUiThread(Runnable action) { throw new UnsupportedOperationException(); }
    /**
     * Actionable in-editor notification; action runs on the EDT while the extension is enabled.
     * @param title human-readable contribution title
     * @param message human-readable status or diagnostic text
     * @param error whether to present the notification as an error
     * @param actionLabel optional label for the explicit notification action
     * @param action short action invoked by the host on the EDT
     */
    default void notifyUser(String title,String message,boolean error,String actionLabel,Runnable action) { throw new UnsupportedOperationException(); }
    /**
     * Rich notification rendered locally as safe native text. Older hosts fall back to literal source text.
     * @param title human-readable contribution title
     * @param content notification content to render locally
     * @param error whether to present the notification as an error
     * @param actionLabel optional label for the explicit notification action
     * @param action short action invoked by the host on the EDT
     */
    default void notifyRich(String title,NotificationContent content,boolean error,String actionLabel,Runnable action) {
        notifyUser(title,content.source(),error,actionLabel,action);
    }
    /**
     * Active extension profile name; empty on older hosts. Query on the EDT.
     * @return active profile name, or empty if unavailable
     */
    default Optional<String> activeProfileName() { return Optional.empty(); }
    /**
     * Persistent extension-private data directory (shared across profiles, not inside the project).
     * @return extension-private persistent directory
     * @throws java.io.IOException if the requested persistent data, file or tool operation cannot be completed
     */
    default Path dataDirectory() throws java.io.IOException { throw new UnsupportedOperationException(); }
    /**
     * Read an extension-private persistent text value. Never store credentials or approval state here.
     * @param key extension-private setting key
     * @return stored value, or empty when absent
     * @throws java.io.IOException if the requested persistent data, file or tool operation cannot be completed
     */
    default Optional<String> readSetting(String key) throws java.io.IOException { throw new UnsupportedOperationException(); }
    /**
     * Write an extension-private persistent text value; use registered typed schemas when available.
     * @param key extension-private setting key
     * @param value stored or user-entered setting value
     * @throws java.io.IOException if the requested persistent data, file or tool operation cannot be completed
     */
    default void writeSetting(String key,String value) throws java.io.IOException { throw new UnsupportedOperationException(); }
    /**
     * Register a private, versioned typed schema during activation; incompatible migration fails closed.
     * @param schema versioned private settings declaration
     * @throws java.io.IOException if the requested persistent data, file or tool operation cannot be completed
     */
    default void registerSettingsSchema(ExtensionSettingsSchema schema) throws java.io.IOException { throw new UnsupportedOperationException("Versioned settings unavailable"); }
    /**
     * Register a typed setting during activation; Frame renders the settings form.
     * @param setting registered typed setting declaration
     */
    default void registerSetting(ExtensionSetting<?> setting) { throw new UnsupportedOperationException("Structured settings unavailable"); }
    /**
     * A custom configuration panel and its window-lifetime cleanup callback.
     * Return a new, unparented component for each opening; cleanup releases listeners and timers.
     * The host owns the window. The extension controls validation and explicit saving through its public settings API.
     * @param component new unparented Swing component
     * @param onClose cleanup callback releasing configuration resources
     */
    record ConfigurationPage(javax.swing.JComponent component, Runnable onClose) {
        /**
         * Creates a ConfigurationPage with the documented component values.
         * @param component new unparented Swing component
         * @param onClose cleanup callback releasing configuration resources
         */
        public ConfigurationPage {
            java.util.Objects.requireNonNull(component,"Configuration component");
            java.util.Objects.requireNonNull(onClose,"Configuration cleanup");
        }
        /**
         * Creates a ConfigurationPage with the documented component values.
         * @param component new unparented Swing component
         */
        public ConfigurationPage(javax.swing.JComponent component) { this(component,()->{}); }
    }
    /** Factory invoked on the EDT whenever this extension configuration page opens. */
    @FunctionalInterface interface ConfigurationFactory {
        /**
     * Create a fresh configuration component and optional cleanup callback for the current window.
     * @return fresh configuration component and cleanup callback
     * @throws Exception if activation, preparation, or callback execution cannot complete successfully
     */
    ConfigurationPage create() throws Exception; }
    /**
     * Register a custom configuration page during activation, shown from Extension settings. Factory runs on EDT only when opened.
     * @param id stable owner-local identifier; must be valid for the contribution
     * @param title human-readable contribution title
     * @param factory factory creating a fresh configuration page
     */
    default void registerConfiguration(String id,String title,ConfigurationFactory factory) {
        throw new UnsupportedOperationException("Custom extension configuration is unavailable");
    }
    /**
     * Open/reveal this extension's registered configuration page on the EDT after activation, normally from a command.
     * @param id stable owner-local identifier; must be valid for the contribution
     */
    default void showConfiguration(String id) {
        throw new UnsupportedOperationException("Custom extension configuration is unavailable");
    }
    /**
     * Read the current validated value of a registered schema, or its declared default.
     * @param <T> typed value or task result type
     * @param setting registered typed setting declaration
     * @return validated typed value or declared default
     * @throws java.io.IOException if the requested persistent data, file or tool operation cannot be completed
     */
    default <T> T settingValue(ExtensionSetting<T> setting) throws java.io.IOException { throw new UnsupportedOperationException("Structured settings unavailable"); }
    /**
     * Show a dockable Swing tool panel after activation, normally from a registered command.
     * @param id stable owner-local identifier; must be valid for the contribution
     * @param title human-readable contribution title
     * @param panel extension-owned Swing component
     */
    default void showToolPanel(String id,String title,javax.swing.JComponent panel) { throw new UnsupportedOperationException(); }
    /**
     * Show a tool panel on the right by default; user docking preferences remain authoritative.
     * @param id stable owner-local identifier; must be valid for the contribution
     * @param title human-readable contribution title
     * @param panel extension-owned Swing component
     */
    default void showRightToolPanel(String id,String title,javax.swing.JComponent panel) { showToolPanel(id,title,panel); }
    /**
     * Open or reveal an extension-owned console, default bottom; EDT after activation only.
     * @param id stable owner-local identifier; must be valid for the contribution
     * @param title human-readable contribution title
     * @return extension-owned dockable console
     */
    default ExtensionConsole openConsole(String id,String title) { throw new UnsupportedOperationException("Extension consoles are unavailable"); }
    /** Initial placement only; the user's persisted dock preference takes priority. */
    enum DockPosition {
        /** Initial left dock placement. */ LEFT,
        /** Initial right dock placement. */ RIGHT,
        /** Initial bottom dock placement. */ BOTTOM
    }
    /**
     * Show an extension-owned dockable panel after activation on the EDT; saved placement takes precedence.
     * @param id stable owner-local identifier; must be valid for the contribution
     * @param title human-readable contribution title
     * @param panel extension-owned Swing component
     * @param position initial dock placement, subject to saved preferences
     */
    default void showToolPanel(String id,String title,javax.swing.JComponent panel,DockPosition position) { showToolPanel(id,title,panel); }
    /**
     * Open a console with an initial dock position; saved position remains authoritative.
     * @param id stable owner-local identifier; must be valid for the contribution
     * @param title human-readable contribution title
     * @param position initial dock placement, subject to saved preferences
     * @return extension-owned dockable console
     */
    default ExtensionConsole openConsole(String id,String title,DockPosition position) { return openConsole(id,title); }
    /** Optional surfaces on which an extension action may be offered. */
    enum ActionPlacement {
        /** Main menu action. */ MENU,
        /** Toolbar action. */ TOOLBAR,
        /** Activity bar action. */ ACTIVITY,
        /** Editor context menu action. */ EDITOR_CONTEXT
    }
    /**
     * Registration during activation. Desktop shortcut is optional and never overrides an existing binding.
     * @param id stable owner-local identifier; must be valid for the contribution
     * @param title human-readable contribution title
     * @param placements optional user-visible action surfaces
     * @param shortcut optional requested desktop shortcut, subject to collisions
     * @param action short action invoked by the host on the EDT
     */
    default void registerWorkbenchAction(String id,String title,java.util.Set<ActionPlacement> placements,String shortcut,Runnable action) { registerCommand(id,title,action); }
    /**
     * Optional extension-local group and small Swing icon. Null or blank group keeps the ungrouped action.
     * @param id stable owner-local identifier; must be valid for the contribution
     * @param title human-readable contribution title
     * @param placements optional user-visible action surfaces
     * @param shortcut optional requested desktop shortcut, subject to collisions
     * @param group optional extension-local action group
     * @param icon optional small Swing icon
     * @param action short action invoked by the host on the EDT
     */
    default void registerWorkbenchAction(String id,String title,java.util.Set<ActionPlacement> placements,String shortcut,
                                         String group,javax.swing.Icon icon,Runnable action) {
        registerWorkbenchAction(id,title,placements,shortcut,action);
    }
    /**
     * Declarative eligibility for a command. Empty languages match any language.
     * Project document means a saved, open document within the explicitly selected project.
     * @param languages allowed language identifiers; empty means any
     * @param projectRequired whether an explicit project is required
     * @param projectDocument whether a saved project document is required
     * @param writableDocument whether an editable document is required
     * @param selectionRequired whether a nonempty editor selection is required
     */
    record ActionContext(java.util.Set<String> languages, boolean projectRequired,
                         boolean projectDocument, boolean writableDocument, boolean selectionRequired) {
        /**
         * Creates an ActionContext with the documented component values.
         * @param languages allowed language identifiers; empty means any
         * @param projectRequired whether an explicit project is required
         * @param projectDocument whether a saved project document is required
         * @param writableDocument whether an editable document is required
         * @param selectionRequired whether a nonempty editor selection is required
         */
        public ActionContext { languages=java.util.Set.copyOf(languages); }
        /**
         * Create a context which does not impose additional document or language requirements.
         * @return unrestricted declarative context
         */
        public static ActionContext any(){return new ActionContext(java.util.Set.of(),false,false,false,false);}
    }
    /**
     * Activation-owned namespaced command metadata. ID is local to the extension.
     * Null category, description, aliases, placements, context and shortcut select conservative defaults.
     * The action always requires an explicit user invocation; metadata does not grant permission.
     * @param id stable owner-local identifier; must be valid for the contribution
     * @param title human-readable contribution title
     * @param description searchable descriptive metadata
     * @param category searchable command category; blank selects a default
     * @param aliases additional searchable command terms
     * @param context activation context or declarative eligibility restrictions
     * @param placements optional user-visible action surfaces
     * @param shortcut optional requested desktop shortcut, subject to collisions
     */
    record CommandContribution(String id,String title,String description,String category,
                               java.util.List<String> aliases,ActionContext context,
                               java.util.Set<ActionPlacement> placements,String shortcut) {
        /**
         * Creates a CommandContribution with the documented component values.
         * @param id stable owner-local identifier; must be valid for the contribution
         * @param title human-readable contribution title
         * @param description searchable descriptive metadata
         * @param category searchable command category; blank selects a default
         * @param aliases additional searchable command terms
         * @param context activation context or declarative eligibility restrictions
         * @param placements optional user-visible action surfaces
         * @param shortcut optional requested desktop shortcut, subject to collisions
         */
        public CommandContribution {
            java.util.Objects.requireNonNull(id);java.util.Objects.requireNonNull(title);
            description=java.util.Objects.requireNonNullElse(description,"");
            category=java.util.Objects.requireNonNullElse(category,"");
            aliases=aliases==null?java.util.List.of():java.util.List.copyOf(aliases);
            context=context==null?ActionContext.any():context;
            placements=placements==null?java.util.Set.of():java.util.Set.copyOf(placements);
        }
        /**
         * A palette-only command with no additional eligibility restrictions.
         * @param id stable owner-local identifier; must be valid for the contribution
         * @param title human-readable contribution title
         */
        public CommandContribution(String id,String title){this(id,title,null,null,null,null,null,null);}
    }
    /**
     * Register a metadata-rich command during activation. Duplicate command IDs are rejected;
     * unavailable shortcuts do not override an existing binding. Older hosts can use registerCommand(String,...).
     * @param command ordered executable and argument vector; no implicit shell
     * @param action short action invoked by the host on the EDT
     */
    default void registerCommand(CommandContribution command,Runnable action){
        throw new UnsupportedOperationException("Command metadata unavailable");
    }
    /**
     * Register an activation-owned action. Ineligible actions are disabled and omitted from the palette; invocation is rechecked.
     * @param id stable owner-local identifier; must be valid for the contribution
     * @param title human-readable contribution title
     * @param context activation context or declarative eligibility restrictions
     * @param placements optional user-visible action surfaces
     * @param shortcut optional requested desktop shortcut, subject to collisions
     * @param action short action invoked by the host on the EDT
     */
    default void registerContextAction(String id,String title,ActionContext context,
                                       java.util.Set<ActionPlacement> placements,String shortcut,Runnable action) {
        throw new UnsupportedOperationException("Context actions unavailable");
    }
    /** Defines how the host interprets contributed snippet bodies. */
    enum SnippetStyle {
        /** Treat the snippet as literal text. */ LITERAL,
        /** Interpret supported snippet placeholder syntax. */ PLACEHOLDERS,
        /** Use legacy snippet interpretation for compatibility. */ LEGACY
    }
    /**
     * A language-scoped snippet offered through editor completion and an explicit insertion command.
     * @param id stable owner-local identifier; must be valid for the contribution
     * @param title human-readable contribution title
     * @param language language identifier recognized by the host
     * @param trigger snippet completion trigger
     * @param body literal or placeholder-aware contributed text body
     * @param style snippet interpretation style
     * @param relativeIndent whether snippet indentation is relative to its insertion context
     * @param shortcut optional requested desktop shortcut, subject to collisions
     */
    record SnippetContribution(String id,String title,String language,String trigger,String body,
                               SnippetStyle style,boolean relativeIndent,String shortcut) {}
    /**
     * Register a language-scoped snippet during activation for completion and explicit insertion.
     * @param snippet language-scoped snippet contribution
     */
    default void registerSnippet(SnippetContribution snippet){
        throw new UnsupportedOperationException("Snippet contributions unavailable");
    }
    /**
     * A file template opens a new untitled, unsaved buffer; no workspace file is created automatically.
     * @param id stable owner-local identifier; must be valid for the contribution
     * @param title human-readable contribution title
     * @param fileExtension suggested file extension for the untitled template
     * @param body literal or placeholder-aware contributed text body
     * @param projectRequired whether an explicit project is required
     * @param shortcut optional requested desktop shortcut, subject to collisions
     */
    record TemplateContribution(String id,String title,String fileExtension,String body,
                                boolean projectRequired,String shortcut) {}
    /**
     * Register a file template during activation; explicit invocation opens an unsaved buffer.
     * @param template untitled file template contribution
     */
    default void registerTemplate(TemplateContribution template){
        throw new UnsupportedOperationException("Template contributions unavailable");
    }
    /**
     * A user-invoked, cancellable project task; runs on a worker using the bounded project snapshot.
     * The returned String is a local completion status, not an executable shell command.
     * @param id stable owner-local identifier; must be valid for the contribution
     * @param title human-readable contribution title
     * @param shortcut optional requested desktop shortcut, subject to collisions
     * @param work cooperative task receiving an immutable captured workspace
     */
    default void registerProjectTask(String id,String title,String shortcut,TaskWork<String> work){
        throw new UnsupportedOperationException("Project task contributions unavailable");
    }

    /**
     * After the user explicitly enables this extension, invoke a lightweight EDT callback.
     * Not invoked during editor startup, automatic updates or profile switching. Do not authenticate or send requests here.
     * @param action short action invoked by the host on the EDT
     */
    default void onExplicitEnable(Runnable action) {}
    /** Source-free project, active-file and file lifecycle event categories. */
    enum WorkspaceEventType {
        /** Explicit workspace project changed. */ PROJECT_CHANGED,
        /** Active file or tab changed. */ ACTIVE_FILE_CHANGED,
        /** A file was opened. */ FILE_OPENED,
        /** A file was closed. */ FILE_CLOSED,
        /** A file was saved. */ FILE_SAVED
    }
    /**
     * Project is null when no project is open; the active tab and lifecycle file may also be null.
     * @param type lifecycle event category
     * @param project explicit selected project path; null where the contract permits no project
     * @param activeFile active file path, or null for a non-file tab
     * @param file file associated with the event or diagnostic
     */
    record WorkspaceEvent(WorkspaceEventType type,java.nio.file.Path project,java.nio.file.Path activeFile,java.nio.file.Path file) {
        /**
         * Creates a WorkspaceEvent with the documented component values.
         * @param type lifecycle event category
         * @param project explicit selected project path; null where the contract permits no project
         * @param activeFile active file path, or null for a non-file tab
         */
        public WorkspaceEvent(WorkspaceEventType type,java.nio.file.Path project,java.nio.file.Path activeFile){this(type,project,activeFile,activeFile);}
    }
    /**
     * Subscribe during activation; callbacks run on the EDT and cease when disabled.
     * @param listener callback owned by the active extension
     */
    default void onWorkspaceEvent(java.util.function.Consumer<WorkspaceEvent> listener) { throw new UnsupportedOperationException(); }
    /**
     * Immutable nodes for an extension-owned tree view, not the filesystem Explorer.
     * Optional command is a local registered command ID; activation always requires user input.
     * @param id stable owner-local identifier; must be valid for the contribution
     * @param label human-readable display label
     * @param commandId optional local registered command ID
     * @param children immutable child tree nodes
     */
    record TreeNode(String id,String label,String commandId,java.util.List<TreeNode> children){
        /**
         * Creates a TreeNode with the documented component values.
         * @param id stable owner-local identifier; must be valid for the contribution
         * @param label human-readable display label
         * @param commandId optional local registered command ID
         * @param children immutable child tree nodes
         */
        public TreeNode {java.util.Objects.requireNonNull(id);java.util.Objects.requireNonNull(label);
            children=children==null?java.util.List.of():java.util.List.copyOf(children);}
        /**
         * Creates a TreeNode with the documented component values.
         * @param id stable owner-local identifier; must be valid for the contribution
         * @param label human-readable display label
         * @param commandId optional local registered command ID
         */
        public TreeNode(String id,String label,String commandId){this(id,label,commandId,java.util.List.of());}
    }
    /**
     * Register a project-scoped read-only tree dock and explicit open command during activation.
     * @param id stable owner-local identifier; must be valid for the contribution
     * @param title human-readable contribution title
     */
    default void registerTreeView(String id,String title){throw new UnsupportedOperationException("Extension tree views unavailable");}
    /**
     * EDT: publish a bounded tree for the exact current workspace/profile; never opens a view automatically.
     * @param id stable owner-local identifier; must be valid for the contribution
     * @param scope captured workspace and profile generation
     * @param nodes complete bounded tree root list
     * @return true if the matching workspace tree was updated
     */
    default boolean publishTree(String id,WorkspaceSnapshot scope,java.util.List<TreeNode> nodes){throw new UnsupportedOperationException("Extension tree views unavailable");}
    /**
     * Register a compact status item with optional local command; user activates it from the status menu.
     * @param id stable owner-local identifier; must be valid for the contribution
     * @param title human-readable contribution title
     * @param commandId optional local registered command ID
     */
    default void registerStatusItem(String id,String title,String commandId){throw new UnsupportedOperationException("Extension status unavailable");}
    /**
     * EDT: update status for current scope. Empty text removes it from the status menu.
     * @param id stable owner-local identifier; must be valid for the contribution
     * @param scope captured workspace and profile generation
     * @param text literal or replacement text for this operation
     * @return true if the matching scoped status was updated
     */
    default boolean publishStatus(String id,WorkspaceSnapshot scope,String text){throw new UnsupportedOperationException("Extension status unavailable");}
    /** Distinguishes editor decorations from extension-owned diagnostics. */
    enum MarkerKind {
        /** Revision-scoped visual decoration. */ DECORATION,
        /** Extension-owned source diagnostic. */ DIAGNOSTIC
    }
    /** Severity of an extension-owned marker or diagnostic. */
    enum MarkerSeverity {
        /** Error severity. */ ERROR,
        /** Warning severity. */ WARNING,
        /** Informational severity. */ INFORMATION,
        /** Hint severity. */ HINT
    }
    /**
     * Revision-specific UTF-16 range. Diagnostics are attributed to the extension, not an LSP provider.
     * @param kind declared type or marker kind
     * @param severity display severity of the marker or diagnostic
     * @param start inclusive UTF-16 start offset
     * @param end exclusive UTF-16 end offset
     * @param message human-readable status or diagnostic text
     */
    record EditorMarker(MarkerKind kind,MarkerSeverity severity,int start,int end,String message){
        /**
         * Creates an EditorMarker with the documented component values.
         * @param kind declared type or marker kind
         * @param severity display severity of the marker or diagnostic
         * @param start inclusive UTF-16 start offset
         * @param end exclusive UTF-16 end offset
         * @param message human-readable status or diagnostic text
         */
        public EditorMarker {java.util.Objects.requireNonNull(kind);java.util.Objects.requireNonNull(severity);java.util.Objects.requireNonNull(message);}
    }
    /**
     * Register owner-local markers and a separately attributed diagnostic dock during activation.
     * @param id stable owner-local identifier; must be valid for the contribution
     * @param title human-readable contribution title
     */
    default void registerMarkerProvider(String id,String title){throw new UnsupportedOperationException("Extension markers unavailable");}
    /**
     * EDT: replace this provider's markers for a still-open editable matching document and revision.
     * Empty list clears that provider's marks. No document content or LSP diagnostics are modified.
     * @param id stable owner-local identifier; must be valid for the contribution
     * @param scope captured workspace and profile generation
     * @param document immutable document snapshot with exact revision
     * @param markers complete replacement list of provider-owned markers
     * @return true if the matching document markers were updated
     */
    default boolean publishMarkers(String id,WorkspaceSnapshot scope,DocumentSnapshot document,java.util.List<EditorMarker> markers){
        throw new UnsupportedOperationException("Extension markers unavailable");
    }

    /**
     * Remove the extension-owned panel without affecting other tools.
     * @param id stable owner-local identifier; must be valid for the contribution
     */
    default void hideToolPanel(String id) { throw new UnsupportedOperationException(); }
    /**
     * Install a platform-selected, checksum-pinned tool into the extension's Frame-local directory. Worker thread only.
     * @param id stable owner-local identifier; must be valid for the contribution
     * @param artifacts platform-specific checksum-pinned artifact candidates
     * @return verified installed executable path
     * @throws Exception if activation, preparation, or callback execution cannot complete successfully
     */
    default Path installManagedTool(String id,java.util.List<ManagedArtifact> artifacts) throws Exception { throw new UnsupportedOperationException(); }
    /**
     * Check for an already verified installed tool, without downloading. Worker thread only.
     * @param id stable owner-local identifier; must be valid for the contribution
     * @param artifacts platform-specific checksum-pinned artifact candidates
     * @return verified installed executable path, or empty when absent
     * @throws java.io.IOException if the requested persistent data, file or tool operation cannot be completed
     */
    default Optional<Path> availableManagedTool(String id,java.util.List<ManagedArtifact> artifacts) throws java.io.IOException { throw new UnsupportedOperationException(); }

    /**
     * Register an extension-local project runner during activation. Callbacks prepare
     * immutable process plans on a background thread.
     * @param language language identifier recognized by the host
     * @param title human-readable contribution title
     * @param modes supported runner modes
     * @param runner extension-owned runner planning callback
     */
    default void registerProjectRunner(String language,String title,java.util.Set<ProjectRunner.Mode> modes,
                                       ProjectRunner runner) { throw new UnsupportedOperationException("Project runners are not supported by this Frame version"); }

    /**
     * Register an explicit language-scoped test command using host-owned runner planning/lifecycle.
     * The runner receives Mode.RUN for execution of the test task; no test case discovery or result counts are implied.
     * A test runner is not registered as an ordinary Run or Build adapter.
     * @param id stable owner-local identifier; must be valid for the contribution
     * @param language language identifier recognized by the host
     * @param title human-readable contribution title
     * @param runner extension-owned runner planning callback
     */
    default void registerProjectTestRunner(String id,String language,String title,ProjectRunner runner){
        throw new UnsupportedOperationException("Project test runner contributions unavailable");
    }

    /** A formatter transforms text off the Swing thread; no editor UI access from the callback. */
    @FunctionalInterface interface Formatter {
        /**
         * Transform immutable source text on a worker thread; do not access Swing or write the document.
         * @param source immutable source text for formatting
         * @param tabWidth editor configured indentation width
         * @return formatted source text without directly writing any document
         * @throws Exception if activation, preparation, or callback execution cannot complete successfully
         */
        String format(String source, int tabWidth) throws Exception;
    }
    /**
     * Register a language-specific formatter callback during activation; host applies results only to the matching revision.
     * @param language language identifier recognized by the host
     * @param title human-readable contribution title
     * @param formatter background formatter callback
     */
    default void registerFormatter(String language, String title, Formatter formatter) {
        throw new UnsupportedOperationException("This Frame version does not support formatter extensions");
    }
    /**
     * Open the optional server installer; the user confirms any download.
     * @param language language identifier recognized by the host
     */
    void openLanguageExtensions(String language);
    /**
     * Open the host-owned project package manager from an explicit user command.
     * Currently supported for C# / NuGet; the user reviews all edits and selects a source.
     * @param language language identifier recognized by the host
     */
    default void openProjectPackages(String language){throw new UnsupportedOperationException("Project package manager unavailable");}
}
