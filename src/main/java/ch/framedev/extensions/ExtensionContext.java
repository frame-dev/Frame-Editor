package ch.framedev.extensions;

import java.nio.file.Path;
import java.util.Optional;

/** Extension commands run on the Swing event thread. Keep them fast. */
public interface ExtensionContext {
    /** Versioned host capability snapshot. Unknown on implementations without explicit negotiation. */
    default ExtensionCapabilities capabilities() { return ExtensionCapabilities.unknown(); }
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
    /** Register a Frame language YAML definition during activation; applies only while this extension is enabled.
     * Explicit user syntax definitions take priority. No files are written to the user's configuration. */
    default void registerSyntax(String yaml) {
        throw new UnsupportedOperationException("This Frame version does not support extension syntax definitions");
    }
    /** Feature identifiers describe actually advertised, local, or contributed integration paths. */
    enum LanguageFeature { COMPLETION, DEFINITION, DECLARATION, TYPE_DEFINITION, IMPLEMENTATION, REFERENCES,
        DOCUMENT_SYMBOLS, WORKSPACE_SYMBOLS, DIAGNOSTICS, FORMATTING, CODE_ACTIONS, RENAME,
        RUN, BUILD, DEBUG, TEST_RUN, TEST_EXPLORER }
    /** The ready server's initialization capabilities, host-local paths and enabled contributions are separate.
     * Diagnostics are only observed for this exact current server/document version; pull diagnostics are not claimed. */
    record LanguageSupport(String language,Optional<String> serverName,boolean serverReady,
                           java.util.Set<LanguageFeature> advertised,java.util.Set<LanguageFeature> local,
                           java.util.Set<LanguageFeature> contributed,boolean diagnosticsObserved){
        public LanguageSupport{java.util.Objects.requireNonNull(language);java.util.Objects.requireNonNull(serverName);
            advertised=java.util.Set.copyOf(advertised);local=java.util.Set.copyOf(local);contributed=java.util.Set.copyOf(contributed);}
    }
    /** EDT: inspect a still-open exact current document in the supplied workspace generation. */
    default Optional<LanguageSupport> languageSupport(WorkspaceSnapshot scope,DocumentSnapshot document){return Optional.empty();}
    /** EDT explicit user action: invoke a supported existing editor feature only if scope/document still match.
     * Existing reviews, runtime validation, user selection and cancellation remain authoritative. */
    default boolean invokeLanguageFeature(WorkspaceSnapshot scope,DocumentSnapshot document,LanguageFeature feature){
        throw new UnsupportedOperationException("Language feature dispatch unavailable");
    }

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
    /** Immutable active editor selection; offsets use the same UTF-16 document revision as the snapshot. */
    record DocumentSelection(DocumentSnapshot document,int start,int end) {
        public DocumentSelection { java.util.Objects.requireNonNull(document);if(start<0||end<=start||end>document.text().length())throw new IllegalArgumentException("Invalid selection"); }
        public String selectedText(){return document.text().substring(start,end);}
    }
    /** EDT-only selection access. Empty means no nonempty selection or an older host. */
    default Optional<DocumentSelection> activeSelection(){return Optional.empty();}
    default java.util.List<DocumentSnapshot> openDocuments() { throw new UnsupportedOperationException(); }
    /** EDT-only canonical paths of open writable files containing unsaved edits. */
    default java.util.Set<Path> dirtyDocumentPaths() { throw new UnsupportedOperationException(); }
    /** Result of refreshing confirmed on-disk writes; skipped relative paths remain untouched. */
    record AppliedRefresh(int refreshed,java.util.List<Path> skipped) {
        public AppliedRefresh { skipped=java.util.List.copyOf(skipped); }
    }
    /** Source-free document lifecycle/change notices including untitled tabs. Callback on EDT. */
    enum DocumentEventType { OPENED, CHANGED, SAVED, CLOSED }
    record DocumentEvent(DocumentEventType type, String id, Optional<Path> path, int revision) {}
    default void onDocumentEvent(java.util.function.Consumer<DocumentEvent> listener) {
        throw new UnsupportedOperationException("Document events unavailable");
    }
    /** Bounded immutable contents of open project buffers only. Omitted documents are counted. */
    record WorkspaceSnapshot(Path project, String profile, long generation,
                             java.util.List<DocumentSnapshot> documents, int omitted) {
        public WorkspaceSnapshot { documents=java.util.List.copyOf(documents); }
    }
    default WorkspaceSnapshot workspaceSnapshot() { throw new UnsupportedOperationException("Workspace snapshots unavailable"); }
    /** Work is cooperative: check cancellation and promptly return when interrupted. Never access Swing here. */
    @FunctionalInterface interface TaskWork<T> { T run(WorkspaceSnapshot snapshot, Cancellation cancellation) throws Exception; }
    interface Cancellation {
        boolean isCancelled();
        default void checkCancelled() { if(isCancelled())throw new java.util.concurrent.CancellationException(); }
    }
    interface TaskHandle { void cancel(); boolean isCancelled(); boolean isDone(); }
    /** Start from an EDT user action. Completion/error runs on EDT only while this scope remains live.
     * Cancellation suppresses completion; bounded immutable snapshot is captured by the host. */
    default <T> TaskHandle submitTask(TaskWork<T> work, java.util.function.Consumer<T> success,
                                      java.util.function.Consumer<Exception> failure) {
        throw new UnsupportedOperationException("Extension tasks unavailable");
    }
    /** One replacement per open project document; UTF-16 offsets and exact captured revision. */
    record WorkspaceReplacement(String documentId, int revision, int start, int end, String text) {
        public WorkspaceReplacement { java.util.Objects.requireNonNull(documentId); java.util.Objects.requireNonNull(text); }
    }
    enum WorkspaceEditResult { APPLIED, CANCELLED, STALE, INVALID }
    /** EDT, explicit user action. Reviews every changed buffer before applying; never writes disk.
     * Revalidates scope and revisions after the review dialog. */
    default WorkspaceEditResult reviewWorkspaceEdits(WorkspaceSnapshot snapshot,
                                                     java.util.List<WorkspaceReplacement> edits) {
        throw new UnsupportedOperationException("Reviewed workspace edits unavailable");
    }

    /** EDT-only, after a successful disk transaction. Keys are project-relative paths, values are exact accepted UTF-8 contents.
     * The host verifies the original project and disk content, and never replaces a dirty document. */
    default AppliedRefresh refreshAppliedFiles(Path project,java.util.Map<Path,String> expectedContents) {
        return new AppliedRefresh(0,java.util.List.copyOf(expectedContents.keySet()));
    }

    /** An immutable, explicit request for a single insertion at the active caret.
     * The host checks request identity, document, revision, project and caret before display or acceptance. */
    record InlineSuggestionRequest(DocumentSnapshot document,int caretOffset,String requestId) {}
    /** Safe, source-free reason why an active inline suggestion was invalidated. */
    enum InlineSuggestionCancelReason { CARET_OR_SELECTION_CHANGED, DOCUMENT_EDITED, FOCUS_LOST, WORKSPACE_CHANGED, ESCAPE, COMPLETION_INTERACTION, PROVIDER_REPLACED, PROVIDER_CANCELLED, EXTENSION_CLOSED, STALE_CONTEXT, PREVIEW_UNAVAILABLE }
    /** EDT-only: capture an active writable document with a single unselected caret.
     * Invoke from an explicit user command or an opt-in automatic typing callback. onCancel must be short and release provider work. */
    default Optional<InlineSuggestionRequest> beginInlineSuggestion(Runnable onCancel) {
        throw new UnsupportedOperationException("Inline suggestions unavailable");
    }
    /** EDT-only request with a source-free cancellation reason; older hosts report generic stale context. */
    default Optional<InlineSuggestionRequest> beginInlineSuggestion(java.util.function.Consumer<InlineSuggestionCancelReason> onCancel) {
        java.util.Objects.requireNonNull(onCancel);
        return beginInlineSuggestion(()->onCancel.accept(InlineSuggestionCancelReason.STALE_CONTEXT));
    }
    /** EDT-only: show an insertion preview for this exact request, without changing the document.
     * False means stale, cancelled or not safely displayable. User accepts with Tab (or Ctrl+Alt+Enter), or rejects with Escape. */
    default boolean showInlineSuggestion(InlineSuggestionRequest request,String insertion) {
        throw new UnsupportedOperationException("Inline suggestions unavailable");
    }
    /** EDT-only: cancel this extension's request and clear any preview. */
    default void cancelInlineSuggestion(InlineSuggestionRequest request) {
        throw new UnsupportedOperationException("Inline suggestions unavailable");
    }
    /** Register an EDT notification after ordinary editor typing settles. No source text is provided or copied until the extension explicitly begins a suggestion. Register during activation; disabled extensions receive no callbacks. The extension must independently respect its user opt-in, privacy settings and throttling. */
    default void onInlineSuggestionTrigger(Runnable callback) { throw new UnsupportedOperationException("Automatic inline suggestions unavailable"); }
    /** Like onInlineSuggestionTrigger, but return false to retry the same unchanged idle caret briefly (e.g. provider still cancelling/throttled). Return true when consumed or disabled. No text is copied by host retries. */
    default void onInlineSuggestionTriggerRetry(java.util.function.BooleanSupplier callback) {
        java.util.Objects.requireNonNull(callback);onInlineSuggestionTrigger(()->{callback.getAsBoolean();});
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
    /** Active extension profile name; empty on older hosts. Query on the EDT. */
    default Optional<String> activeProfileName() { return Optional.empty(); }
    /** Persistent extension-private data directory (shared across profiles, not inside the project). */
    default Path dataDirectory() throws java.io.IOException { throw new UnsupportedOperationException(); }
    default Optional<String> readSetting(String key) throws java.io.IOException { throw new UnsupportedOperationException(); }
    default void writeSetting(String key,String value) throws java.io.IOException { throw new UnsupportedOperationException(); }
    /** Register a private, versioned typed schema during activation; incompatible migration fails closed. */
    default void registerSettingsSchema(ExtensionSettingsSchema schema) throws java.io.IOException { throw new UnsupportedOperationException("Versioned settings unavailable"); }
    /** Register a typed setting during activation; Frame renders the settings form. */
    default void registerSetting(ExtensionSetting<?> setting) { throw new UnsupportedOperationException("Structured settings unavailable"); }
    /** A custom configuration panel and its window-lifetime cleanup callback.
     * Return a new, unparented component for each opening; cleanup releases listeners and timers.
     * The host owns the window. The extension controls validation and explicit saving through its public settings API. */
    record ConfigurationPage(javax.swing.JComponent component, Runnable onClose) {
        public ConfigurationPage {
            java.util.Objects.requireNonNull(component,"Configuration component");
            java.util.Objects.requireNonNull(onClose,"Configuration cleanup");
        }
        public ConfigurationPage(javax.swing.JComponent component) { this(component,()->{}); }
    }
    @FunctionalInterface interface ConfigurationFactory { ConfigurationPage create() throws Exception; }
    /** Register a custom configuration page during activation, shown from Extension settings. Factory runs on EDT only when opened. */
    default void registerConfiguration(String id,String title,ConfigurationFactory factory) {
        throw new UnsupportedOperationException("Custom extension configuration is unavailable");
    }
    /** Open/reveal this extension's registered configuration page on the EDT after activation, normally from a command. */
    default void showConfiguration(String id) {
        throw new UnsupportedOperationException("Custom extension configuration is unavailable");
    }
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
    /** Declarative eligibility for a command. Empty languages match any language.
     * Project document means a saved, open document within the explicitly selected project. */
    record ActionContext(java.util.Set<String> languages, boolean projectRequired,
                         boolean projectDocument, boolean writableDocument, boolean selectionRequired) {
        public ActionContext { languages=java.util.Set.copyOf(languages); }
        public static ActionContext any(){return new ActionContext(java.util.Set.of(),false,false,false,false);}
    }
    /** Activation-owned namespaced command metadata. ID is local to the extension.
     * Null category, description, aliases, placements, context and shortcut select conservative defaults.
     * The action always requires an explicit user invocation; metadata does not grant permission. */
    record CommandContribution(String id,String title,String description,String category,
                               java.util.List<String> aliases,ActionContext context,
                               java.util.Set<ActionPlacement> placements,String shortcut) {
        public CommandContribution {
            java.util.Objects.requireNonNull(id);java.util.Objects.requireNonNull(title);
            description=java.util.Objects.requireNonNullElse(description,"");
            category=java.util.Objects.requireNonNullElse(category,"");
            aliases=aliases==null?java.util.List.of():java.util.List.copyOf(aliases);
            context=context==null?ActionContext.any():context;
            placements=placements==null?java.util.Set.of():java.util.Set.copyOf(placements);
        }
        /** A palette-only command with no additional eligibility restrictions. */
        public CommandContribution(String id,String title){this(id,title,null,null,null,null,null,null);}
    }
    /** Register a metadata-rich command during activation. Duplicate command IDs are rejected;
     * unavailable shortcuts do not override an existing binding. Older hosts can use registerCommand(String,...). */
    default void registerCommand(CommandContribution command,Runnable action){
        throw new UnsupportedOperationException("Command metadata unavailable");
    }
    /** Register an activation-owned action. Ineligible actions are disabled and omitted from the palette; invocation is rechecked. */
    default void registerContextAction(String id,String title,ActionContext context,
                                       java.util.Set<ActionPlacement> placements,String shortcut,Runnable action) {
        throw new UnsupportedOperationException("Context actions unavailable");
    }
    enum SnippetStyle { LITERAL, PLACEHOLDERS, LEGACY }
    /** A language-scoped snippet offered through editor completion and an explicit insertion command. */
    record SnippetContribution(String id,String title,String language,String trigger,String body,
                               SnippetStyle style,boolean relativeIndent,String shortcut) {}
    default void registerSnippet(SnippetContribution snippet){
        throw new UnsupportedOperationException("Snippet contributions unavailable");
    }
    /** A file template opens a new untitled, unsaved buffer; no workspace file is created automatically. */
    record TemplateContribution(String id,String title,String fileExtension,String body,
                                boolean projectRequired,String shortcut) {}
    default void registerTemplate(TemplateContribution template){
        throw new UnsupportedOperationException("Template contributions unavailable");
    }
    /** A user-invoked, cancellable project task; runs on a worker using the bounded project snapshot.
     * The returned String is a local completion status, not an executable shell command. */
    default void registerProjectTask(String id,String title,String shortcut,TaskWork<String> work){
        throw new UnsupportedOperationException("Project task contributions unavailable");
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
    /** Immutable nodes for an extension-owned tree view, not the filesystem Explorer.
     * Optional command is a local registered command ID; activation always requires user input. */
    record TreeNode(String id,String label,String commandId,java.util.List<TreeNode> children){
        public TreeNode {java.util.Objects.requireNonNull(id);java.util.Objects.requireNonNull(label);
            children=children==null?java.util.List.of():java.util.List.copyOf(children);}
        public TreeNode(String id,String label,String commandId){this(id,label,commandId,java.util.List.of());}
    }
    /** Register a project-scoped read-only tree dock and explicit open command during activation. */
    default void registerTreeView(String id,String title){throw new UnsupportedOperationException("Extension tree views unavailable");}
    /** EDT: publish a bounded tree for the exact current workspace/profile; never opens a view automatically. */
    default boolean publishTree(String id,WorkspaceSnapshot scope,java.util.List<TreeNode> nodes){throw new UnsupportedOperationException("Extension tree views unavailable");}
    /** Register a compact status item with optional local command; user activates it from the status menu. */
    default void registerStatusItem(String id,String title,String commandId){throw new UnsupportedOperationException("Extension status unavailable");}
    /** EDT: update status for current scope. Empty text removes it from the status menu. */
    default boolean publishStatus(String id,WorkspaceSnapshot scope,String text){throw new UnsupportedOperationException("Extension status unavailable");}
    enum MarkerKind { DECORATION, DIAGNOSTIC }
    enum MarkerSeverity { ERROR, WARNING, INFORMATION, HINT }
    /** Revision-specific UTF-16 range. Diagnostics are attributed to the extension, not an LSP provider. */
    record EditorMarker(MarkerKind kind,MarkerSeverity severity,int start,int end,String message){
        public EditorMarker {java.util.Objects.requireNonNull(kind);java.util.Objects.requireNonNull(severity);java.util.Objects.requireNonNull(message);}
    }
    /** Register owner-local markers and a separately attributed diagnostic dock during activation. */
    default void registerMarkerProvider(String id,String title){throw new UnsupportedOperationException("Extension markers unavailable");}
    /** EDT: replace this provider's markers for a still-open editable matching document and revision.
     * Empty list clears that provider's marks. No document content or LSP diagnostics are modified. */
    default boolean publishMarkers(String id,WorkspaceSnapshot scope,DocumentSnapshot document,java.util.List<EditorMarker> markers){
        throw new UnsupportedOperationException("Extension markers unavailable");
    }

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

    /** Register an explicit language-scoped test command using host-owned runner planning/lifecycle.
     * The runner receives Mode.RUN for execution of the test task; no test case discovery or result counts are implied.
     * A test runner is not registered as an ordinary Run or Build adapter. */
    default void registerProjectTestRunner(String id,String language,String title,ProjectRunner runner){
        throw new UnsupportedOperationException("Project test runner contributions unavailable");
    }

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
