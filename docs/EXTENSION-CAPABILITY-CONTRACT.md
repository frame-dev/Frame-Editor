# Versioned extension capabilities and API-1 compatibility (1.0.7 development)

Public package: `ch.framedev.extensions`. Numeric API: **1**. Capability contract: **1**. All capability revisions below are **1**.

This contract is implemented on the separate 1.0.7 development branch, not announced as a released host. The starting base is the 1.0.6 candidate commit `6ec6dab8aa77388e7143ed75289c49da79509571`; the Maven artifact still uses that inherited 1.0.6 coordinate while the 1.0.6 release gate runs independently. Do not publish these development JARs under that version. The final 1.0.7 release requires coordinated development/release coordinates and all release checks.

## Query the running host

During activation or a callback on a live extension context, use `ExtensionContext.capabilities()` to get an immutable `ExtensionCapabilities` snapshot:

```java
var capabilities = context.capabilities();
if (capabilities.supports("documents.edit-revision", 1)) {
    // The host implements revision-checked edits. A document still must be open,
    // writable and at the expected revision; only edit after appropriate review.
    context.registerCommand("insert-note", "Insert reviewed note", () -> {
        var doc = context.activeDocument().orElse(null);
        if (doc == null || doc.readOnly()) return;
        context.editDocument(doc.id(), doc.revision(), 0, 0, "// Note\n");
    });
}
```

- `apiVersion()` is the numeric plugin ABI version, currently 1. `FrameExtension.apiVersion()` continues to default to 1.
- `contractVersion()` describes the format/meaning of this snapshot; 1 is the first negotiated contract. An implementation without explicit capabilities returns contract 0 and an empty map.
- `revisions()` is an immutable, sorted map of stable host capability IDs to positive integer revisions. `supports(id, minimumRevision)` returns false for an unknown ID, unsupported/newer minimum, unknown contract format or invalid minimum. A known ID describes an actually implemented API, not successful runtime installation, authorization, token/account state, or current context eligibility.
- Capability revisions grow compatibly; a higher revision must retain previous revision behavior. New optional capabilities may add IDs and default methods. A genuinely incompatible feature contract needs a separately named capability or an explicitly reviewed API migration, not a misleading higher revision.
- Querying the snapshot initiates no networking, process execution, data transfer, tool download, registration or security approval.

## Inventory of the implemented public surface

The following keys correspond to the current host implementation, not planned roadmap items. For method signatures, parameter constraints and threading see the [API reference](EXTENSION-API.md), [runner API](RUNNER-API.md) and [language-server provisioning](LANGUAGE-SERVER-PROVISIONING.md).

| Capability | Revision 1 operation(s) |
| --- | --- |
| `commands.palette` | `registerCommand` with extension-local IDs |
| `commands.metadata` | `registerCommand(CommandContribution, Runnable)`, searchable aliases, category, description and explicit shortcut collision handling |
| `commands.context` | `registerContextAction`, declarative project/language/document/selection availability |
| `editor.snippets` | `registerSnippet`, language completion and explicit insertion with tab stops |
| `editor.templates` | `registerTemplate`, unsaved new-file templates |
| `tasks.project-contributions` | `registerProjectTask`, explicit run/cancel commands using scoped workers |
| `commands.workbench` | `registerWorkbenchAction`, existing placements/groups/icons/shortcut conflict behavior |
| `documents.workspace` | `projectFolder`, `activeFile`, `activeText`, `replaceSelection`, `open` |
| `documents.snapshots` | `activeDocument`, `openDocuments`, `dirtyDocumentPaths` |
| `documents.selection` | `activeSelection`, revision-bound UTF-16 selection |
| `documents.edit-revision` | `editDocument` checks exact open-document identity/revision/writability |
| `documents.refresh-confirmed-files` | `refreshAppliedFiles` verifies expected saved disk content and skips dirty documents |
| `events.document` | `onDocumentEvent`, metadata-only open/change/save/close notices, including untitled buffers |
| `tasks.scoped` | `submitTask`, cooperative cancellation and lifecycle-filtered EDT completion |
| `documents.bounded-project` | `workspaceSnapshot`, bounded immutable project buffers |
| `documents.reviewed-workspace-edits` | `reviewWorkspaceEdits`, revision-checked editor-buffer review |
| `events.workspace` | `onWorkspaceEvent`: existing project, active-file, open/close/save notifications |
| `profile.active` | `activeProfileName` |
| `settings.private` | `dataDirectory`, `readSetting`, `writeSetting` |
| `settings.typed` | `registerSetting`, `settingValue`, `ExtensionSetting` |
| `settings.configuration-page` | `registerConfiguration`, `showConfiguration`, `ConfigurationPage` |
| `views.tree` | `registerTreeView`, `publishTree`, bounded typed explorer-adjacent tree dock |
| `status.items` | `registerStatusItem`, `publishStatus`, scope-owned compact status menu |
| `editor.markers` | `registerMarkerProvider`, `publishMarkers`, exact-revision decorations |
| `diagnostics.extension` | MarkerKind.DIAGNOSTIC, separately attributed diagnostics dock and guarded navigation |
| `views.tool-panel` | `showToolPanel`, `showRightToolPanel`, `hideToolPanel`, initial dock position |
| `views.console` | `openConsole`, `ExtensionConsole` operations, explicit process argument vector and cleanup |
| `notifications.actions` | `status`, `notifyUser` and lifecycle-owned actions |
| `notifications.rich` | `notifyRich`, safe native rendering of `NotificationContent` |
| `themes.import` | `registerTheme`, validated persistent theme import |
| `editor.syntax` | `registerSyntax`, activation-owned syntax definitions; user's YAML wins |
| `languages.project-packages` | `openProjectPackages`, explicit C# NuGet host dialog; user review, scoped SDK/process and project checks |
| `languages.features` | `languageSupport`, separate advertised server, local and contributed features, observed current diagnostics |
| `languages.dispatch` | `invokeLanguageFeature`, guarded explicit existing editor command dispatch and LSP formatting |
| `runners.tests` | `registerProjectTestRunner`, explicit project-scoped host-owned test tasks |
| `languages.stdio` | `registerLanguageServer`, `openLanguageExtensions`; declared stdio providers |
| `languages.npm` | `registerNpmLanguageServer`, Frame-local dependency preparation |
| `languages.managed` | `registerManagedLanguageServer`, platform-selected checksum-pinned native artifacts |
| `tools.provisioner` | `registerProvisioner`, explicit retry via `requestProvisioning` |
| `tools.managed` | `installManagedTool`, `availableManagedTool` |
| `runners.project` | `registerProjectRunner`, existing `ProjectRunner` run/build/debug descriptors, command plans and `Tools` |
| `runners.diagnostics` | `ProjectRunner.onEvent`, existing process phases and structured diagnostics |
| `formatters.text` | `registerFormatter`, text-only formatter callback off EDT |
| `inline.preview` | `beginInlineSuggestion(Runnable)`, `showInlineSuggestion`, `cancelInlineSuggestion` |
| `inline.cancel-reason` | `beginInlineSuggestion(Consumer<InlineSuggestionCancelReason>)` |
| `inline.typing` | `onInlineSuggestionTrigger`, source-free notification; provider opt-in remains separate |
| `inline.typing-retry` | `onInlineSuggestionTriggerRetry`, bounded retry for unchanged idle caret |
| `lifecycle.explicit-enable` | `onExplicitEnable`, only explicit user enable |
| `lifecycle.ui-dispatch` | `runOnUiThread`, stale disabled-extension callbacks ignored |

The six preexisting public top-level types are `FrameExtension`, `ExtensionContext`, `ExtensionConsole`, `ExtensionSetting`, `NotificationContent`, and `ProjectRunner`, including their public nested interfaces, records and enums. `ExtensionCapabilities` and `ExtensionContext.capabilities()` are the additive negotiation surface. Their host inventory is not a manifest trust token. It deliberately does **not** advertise future arbitrary filesystem Explorer mutations or direct editor internals, additional debugger protocols, third-party per-case test discovery/result parsers, or external provider-specific features: those need their own later implementation and contract revision.

## Scoped work and reviewed edits (1.0.7)

The new API is additive: existing API-1 document access and workspace event methods remain available and keep their signatures. A provider must query the new capability IDs before use.

- Register document events in activation, not from a worker. The EDT notification carries an owner-local opaque document ID, an optional path and a current revision, not source. Changes during a single EDT burst are coalesced; obsolete queued callbacks are dropped on project/profile changes and unload. This is a notification API, not a durable event log. Legacy workspace events remain separate.
- From an explicit command, `workspaceSnapshot()` captures at most 16 open, existing files canonically inside the selected project and at most 1,000,000 UTF-16 characters in total. It is immutable, records the profile and generation, and counts eligible buffers skipped because of the bounds. Closed files, missing paths, unrelated tabs and untitled documents are excluded. Existing unbounded API-1 methods are not retroactively changed.
- `submitTask(work, success, failure)` captures that same scoped context on the EDT and runs work on a virtual thread. There are at most eight outstanding tasks per loaded JAR; cancellation interrupts the worker and prevents queued results after cancellation, project/profile transition, disable or unload. Cancellation is cooperative: a blocking or uncooperative provider must promptly return, observe interruption and call `checkCancelled()`. Task callbacks on Swing must be short. Exceptions are reported through the error callback; the task never implicitly sends source, launches external programs, or grants permissions.
- `reviewWorkspaceEdits(snapshot, replacements)` is EDT-only and invoked by an explicit action. Each replacement identifies one already-open captured project buffer, its revision and UTF-16 range. At most 16 distinct documents and 1,000,000 characters of original/replacement content are admitted per request. Unknown, duplicate, read-only, out-of-scope, stale or invalid ranges are rejected. The native before/after dialog shows all changed files; Cancel is the default. After the modal dialog all target identity, path, revision, content, scope, profile and lifetime checks are repeated. Only ordinary unsaved open buffers are edited, with one undo group each; no file creation/deletion/rename, closed-file edits, or disk writes. On editor failure the host attempts to undo affected buffers and reports any interrupted application; explicit save remains the user's decision.
- The host guards its own lifecycle and review APIs; it is not a Java sandbox and cannot prevent an already-trusted extension from independently accessing the system. Existing API-1 single-document edit behavior is preserved. New async and review APIs do not implicitly extend trust, consent or network access.
- Focused Windows JDK 25 verification (2027-01-02): 12/12 tests, zero failures/errors/skips. An actual dynamically compiled ServiceLoader JAR registered events, queried bounded immutable context (18 project documents, 16 retained, two omitted; an out-of-project tab excluded), ran worker success/error callbacks on the correct threads, cancelled a task on profile transition with the same extension still enabled, and was disabled/uninstalled. The native before/after dialog was exercised with cancel, approve and modification during review; stale edits were not applied, and approved changes remained unsaved in two buffers. The frozen 329-entry API-1 ABI guard and legacy/example JAR lifecycle tests also passed. Native final release coverage remains separate.

## Snippets, templates, project tasks and context actions (1.0.7)

- Register these contribution points during activation. Commands are namespaced by the existing extension ID and contribution ID, with the same menu/context/palette/shortcut resources and unload ownership as other extension actions. Ineligible actions are disabled and omitted from the current palette; invocation rechecks eligibility against the actual current document. Declarative language, explicit project, project document, writable buffer and nonempty selection checks do not execute arbitrary provider predicates on every caret update.
- Snippets are language-scoped, bounded to 64 contributions per JAR and 65,536 input characters each. The existing user-configured vocabulary takes priority; conflicting extension triggers for the same language are rejected. The host merges contributions without modifying configuration files. Completion and explicit Insert Snippet actions both use existing local snippet formats (literal, numbered placeholders, legacy caret marker) and indentation/tab-stop handling. Read-only buffers do not get contributed snippets; no insertion occurs merely by enabling an extension.
- Templates open a new untitled dirty buffer with syntax selected by extension suffix. They never overwrite, create or save a project file. The user chooses the eventual destination through the existing Save workflow. Project-required templates are unavailable without an explicitly opened project.
- Project task registrations expose separate Run and Cancel commands. They require an explicitly selected project, use the immutable scope and cooperative cancellation from the scoped task API, and return a local status string. The host does not interpret that string as a shell command or start a process automatically. Task completion and cancellation follow the same disable, unload and project/profile scope rules; an extension must obtain explicit review for any resulting workspace edits through the relevant review API.
- Shortcuts use existing Swing binding syntax (for example, ctrl alt shift J); existing bindings take precedence. The feature does not change the general command-palette inventory or introduce the next roadmap item's full command metadata.
- Focused Windows JDK 25 verification: 21 tests passed, no failures/errors/skips (LocalSnippets, CommandPalette, API contract and frozen ABI, metadata, actual example JAR lifecycle, extension syntax). A dynamically compiled real third-party JAR contributed a language completion accepted through the editor and undone, explicit snippet insertion with selected placeholder, an eligible selection action and unavailable out-of-project action, a shortcut and menu/palette registration, a new unsaved Java template and a genuinely interrupted project worker. Profile switching removed and restored contributions without changing dirty buffer text; uninstall removed commands. The built-in user snippet retained precedence. Full native release qualification still belongs to section 7.

## Discoverable extension commands (1.0.7)

Metadata-aware providers register CommandContribution during activation through the additive registerCommand overload, gated by commands.metadata revision 1. The existing API-1 registerCommand(String, String, Runnable) and workbench actions remain linkable and discoverable. Local IDs use the existing extension namespace (extension.EXTENSION_ID.LOCAL_ID); duplicate full IDs reject activation rather than replacing another action. Aliases (up to 16, bounded strings) and optional category/description are validated and copied. Categories are displayed under Extension / category, preserving the extension identity in the visible title. Optional context uses the existing declarative eligibility rules; omitted context is unrestricted. Placements and shortcut are optional, with palette-only discovery by default.

The actual effective shortcut is shown, not an unavailable requested key. Existing configured and already-owned bindings take precedence; a conflict leaves the command usable from the palette, with an explanatory collision status in the selected description. Explicit configuration may override or disable an extension default. Registration owns the same action and bindings until unload or profile disable; stale Action objects recheck lifetime, registry identity and eligibility. Palette invocation additionally rechecks the current document/project/profile before dispatch. Provider exceptions surface as actionable local notifications and do not make other commands fail. No command is executed just because a JAR is installed, discovered or activated; trusted Java code remains subject to the existing review and permission boundary. Metadata is not authority for process execution, source transfer or workspace edits.

The official Python adapter opts into the metadata capability for its existing Install or configure Python server command, with Pyright/Python LSP aliases. It remains optional on older API-1 hosts through a guarded legacy fallback, and its independent extension artifact version is bumped from 1.2.0 to 1.2.1. The original minimum host floor is preserved because metadata is optional. No release artifact is published by this development checkpoint.

### Native evidence

Identical implementation checkpoint 4c4aef9c9076761eca9626c68a3a0d1069f63419 was verified with focused Maven tests (release 25 compilation) on the user's actual devices:

| Platform | Runtime and GUI | Passed | Errors / failures / skips |
|---|---|---:|---|
| Windows | Darryl-PC JDK 25, real Swing GUI | 18/18 | 0 / 0 / 0 |
| macOS | MacBook Air arm64 JDK 27, real Swing GUI | 18/18 | 0 / 0 / 0 |
| Arch Hyprland | x86_64 JDK 25, actual XWayland DISPLAY=:0 | 18/18 | 0 / 0 / 0 |

Each run comprised ExtensionExampleJarLifecycleTest (6), CommandPaletteTest (4), frozen API binary contract (2), ExtensionApiContractTest (2), ExtensionMetadataTest (4). Actual generated third-party ServiceLoader JARs exercised alias/category/description search and Enter through the native palette, contextual selection, a rejected duplicate command ID without overriding the owner, an unavailable Save shortcut and a free assigned shortcut, isolated command failure, legacy invocation, profile disable/re-enable, stale action identity rejection, and uninstall. The real compiled official Python adapter's metadata and pre-existing actual JAR examples also passed. All test editor profiles were isolated.

The initial Mac run at fa5b9bb exposed path aliases (/var/folders versus /private/var/folders) in the earlier project-scoped eligibility and test comparison. It was fixed by real-path containment for project-document actions, canonical review labels, and canonical fixture file comparisons. The corrected matching checkpoint passed all 54 focused test cases. The complete release matrix and native product acceptance remain separate; no full GitHub run or publication was started here.

## Scoped presentation resources (1.0.7)

Evaluation and deliberate boundaries:

| Need | Public interface decision |
|---|---|
| Explorer tree nodes | Do not inject arbitrary nodes into the filesystem Explorer or hand out its private JTree/model. Its entries, context menus, refresh workers and file mutations assume actual filesystem paths. A typed extension-owned tree dock alongside the Explorer provides custom hierarchy using immutable TreeNode data and local commands; no synthetic node impersonates a file. |
| Status elements | The legacy status(String) remains a transient message. A new compact extension status menu exposes registered scope-owned plain-text values and optional owner-local commands without permitting arbitrary components to push out the editor status bar. |
| Views | Keep the existing showToolPanel/hideToolPanel/console APIs for custom trusted Java Swing content. No new duplicate generic component factory or private dock API. Typed tree and diagnostic views cover stable common use cases. |
| Decorations and diagnostics | Use an immutable UTF-16 EditorMarker model, exact current revision and owned highlighter tags. Do not expose RSyntaxTextArea or LSP parser internals. Extension diagnostics have their own attributed dock, navigation and severity; they never enter LSP Quick Fix requests or impersonate server diagnostics. |

Register tree views, status items and marker providers during activation only; resources become visible only after successful provider activation. Each provider owns at most eight registrations of each kind. Tree views require an explicit project and a current WorkspaceSnapshot; each tree publication admits up to 256 unique nodes and eight levels of depth, with bounded labels and optional local command IDs. Invalid/duplicate publication is rejected without replacing the current tree. The associated open command is in the existing menu and Command Palette. Enter or explicit double-click invokes only the selected current node's own enabled registered action. Status items use the exact current workspace/profile generation (a null project is valid); blank text clears the value. The status button aggregates only published values, and its menu activates an item only when its local command is eligible.

Marker publication uses a current WorkspaceSnapshot and an exact owner-issued open editable DocumentSnapshot. A document inside the selected project is checked by canonical containment; untitled editable documents may be marked in the current generation. A provider can publish at most 128 nonempty valid UTF-16 ranges per document across at most 16 open documents. A publication replaces only its owner's marks for that document; empty clears them. Bounds and revision/content/path/scope are rechecked, so stale or invalid requests do not modify existing marks. Highlight colors are derived from the current editor background and severity. A diagnostic also appears in the provider's own diagnostic dock with a guarded Go To action, separate from LSP Problems and code actions. No source or file content changes as a side effect of presentation. Editing, closing or saving a document invalidates its owned markers; project/profile transitions clear all published data and close typed docks, and disabling/uninstalling removes only owner resources and registered commands. An extension must republish current data after transition. These are lifecycle guards for trusted Java APIs, not a sandbox against arbitrary Java code.

### Native evidence

Identical code checkpoint b55d3988ee21a8ae07b48f8acf10530fd8b3f3f9 was verified on the user's actual Windows PC JDK 25, macOS arm64 JDK 27, and Arch Hyprland JDK 25 via XWayland DISPLAY=:0. Each platform passed 19/19 focused tests, no failures/errors/skips (57/57 total). The real dynamically compiled ServiceLoader presentation JAR exercised a project-only tree command, duplicate node rejection, typed tree dock and keyboard activation of its owner command, published status and popup action, two exact-range owned highlights and one separately attributed diagnostic, invalid range rejection, diagnostic navigation, untouched disk/buffer contents, unrelated highlighter preservation, edit invalidation, stale scope/revision rejection, profile disable/re-enable and uninstall. The 329-entry frozen API-1 binary contract, legacy/example and metadata-contributed JAR test set remained green. Isolated test fixtures restore their actual original test profile to avoid order dependence. No full GitHub test or release was started.

## Language features and test-runner contributions (1.0.7)

The extension-facing languageSupport(scope, document) returns an immutable LanguageSupport record for an owned, still-open matching document and current workspace/profile generation. It maintains three separate feature sets:

- **advertised:** only explicitly advertised initialize capabilities on the current ready stdio transport (completion, definition/declaration/type definition/implementation/references, rename, document/workspace symbols, formatting and code actions; boolean false/absent does not count). Provider options count only when present. No method support inferred merely from language ID, provider executable, extension enablement or connection existence. Unknown/unready and dynamic-only registrations are conservative; no pull-diagnostics implementation is claimed. The diagnosticsObserved flag identifies an actual accepted push notification for the current transport generation, document version and text (including an empty diagnostic list), not a guessed language capability.
- **local:** existing editor workflows and their known fallbacks, such as vocabulary completion, lexical outline/workspace symbol search, generic text formatting, and the existing Test Explorer. Local action availability or a registered build workflow is not a guarantee that a tool is installed, a specific code action is available, or a project successfully builds.
- **contributed:** enabled language-specific formatter(s), declared Run/Build/Debug runner modes, and registered test runners. These represent actual provider registrations and eligibility, not successful external process startup or debugger protocol support. Existing ProjectRunner API-1 modes remain unchanged.

invokeLanguageFeature is an explicit EDT action bridge, not a raw LSP proxy. It rechecks the owner-issued document, revision, current active tab, project/profile generation, operation and editor eligibility; existing review dialogs, save rules, source ownership, provider checks and cancellation still apply. No hidden file edits, process starts, credentials or extra access are granted by this API. Completion and document symbol requests on an initialized connection no longer send requests for absent advertisements; while a server initializes, the existing fallback remains. Workspace symbol requests already check the real workspace-symbol advertisement. The dedicated Format with language server command (now also searchable in the palette) is only eligible on a ready formatting provider. Its returned text edits are bounded, checked using the existing strict UTF-16 overlap/range validator, applied as one unsaved undoable buffer replacement only if profile, project, document, path, revision and transport still match. Built-in and contributed formatters are not replaced; code actions and semantic refactors retain the existing review flow.

registerProjectTestRunner provides a separately named, language- and project-scoped **explicit test command**, reusing the existing host-owned argument-vector runner, terminal, diagnostic output and cancellation. A registered test runner receives Mode.RUN to prepare its test execution; this intentionally does not add a new enum constant or disguise the provider as a normal Run/Build/Debug runner. It requires an open matching project source and clean project buffers; users save explicitly, and preparation is cancelled if project/profile changes, the extension unloads, or relevant buffers become dirty before launch. Test plan working directories must remain canonically inside the selected project. Test-run contributions report actual process execution/output through the existing runner contract; they do not invent per-test discovery, counts, status or generic debugger support. The existing built-in JUnit/pytest test explorer remains available independently and is not duplicated.

### Targeted native evidence

Identical code checkpoint dcb9f47190f24fa9b34108ba3f9e9ca564b28aeb was tested with isolated profiles. Windows expanded affected-area tests: 48 cases, 47 passed, one existing conditional old API 1.0.2 runner-JAR test skipped because frame.runner.oldApi was not supplied, zero failures/errors. macOS arm64 JDK 27 and Arch Hyprland JDK 25 each passed 21/21 core tests, zero failures/errors/skips, including visible native Swing/terminal fixture. The dynamically compiled real extension JAR registered syntax, a real stdio LSP peer, formatter and test runner, then verified the exact initialized capabilities, accepted version-matched push diagnostic, actual sent completion/definition/reference/document-symbol/formatting RPCs, absence of unsupported code-action/declaration RPCs, real unsaved formatting result and explicit save, and a host-owned actual test process receipt. Stale scope/revision and unloaded commands were rejected. Existing local snippet, cancellation, LSP edits, completion presentation, real stdio completion, Properties LSP and runner contribution regression coverage passed.

Additional Windows test-only strengthening: the actual installed JDT LS 1.64.0 on JDK 25 advertised completion and returned all three project/own/library-method suggestions through the newly guarded public completion request; 1/1 passed without skips, using the isolated test cache and read-only shared server configuration. This protects the existing Java completion workflow rather than assuming its capabilities. Native package/full GitHub qualification remains in section 7.

## Compatibility policy

1. Keep existing API-1 providers linkable and preserve existing behavior. No removed/renamed public methods or types; no changed JVM descriptors or new mandatory abstract interface methods. Extend with new default methods or new types. Keep existing record constructors/accessors and enum constants; do not reinterpret them.
2. Keep ABI, host version, capability revision and extension artifact version independent. Metadata `minFrameVersion`/`minApiVersion` are inclusive; `maxFrameVersion`/`maxApiVersion` exclusive. Use a 1.0.7 minimum for a published plugin that requires this negotiation API. A plugin that only opportunistically uses the new contract can retain its true earlier host floor, provided its new code is isolated and safely guarded (an older binary may not even contain `ExtensionCapabilities`; a default method in the newer binary cannot repair missing symbols on the old one). Prefer an isolated optional class loaded after the host check; catch `UnsupportedOperationException` and `LinkageError` at that optional boundary. Do not infer capability support from API 1 or from a broad host version alone.
3. Unknown optional features fall back conservatively; missing required features cause a clear compatibility error, not a partial install or approval bypass. New official extension functionality that changes an existing artifact requires an independent version bump and correct minimum host floor.
4. Before activation the real loader checks identity, metadata compatibility and exact reviewed JAR fingerprint. Legacy manifestless API-1 JARs still use the existing explicit review and loader checks; do not auto-trust them. A custom JAR is never an automatic-update target just because its filename resembles an official JAR.
5. The public Java API is for **trusted code**, not a security sandbox. Querying capability support does not grant permission to send source, authenticate, install a system SDK, launch processes, modify files or execute requests. Follow original project/profile isolation, lifetime, EDT/worker and explicit consent rules. Even host-owned cleanup cannot promise cancellation of arbitrary trusted Java code.
6. Any later breaking migration needs an explicit decision and new compatibility plan, with a representative old binary, actual third-party examples, source compilation and native release qualification. Never mark unsupported or untested behavior as supported.

## Starting baseline and evidence

- `git diff f8ffae0 6ec6dab -- src/main/java/ch/framedev/extensions` is empty: the prior published 1.0.5 Build 31 and current 1.0.6 candidate have the same public API source package. 1.0.6 improved behavior and safeguards (including official extension identity/digest validation, update rollback, scoped process cleanup, JDT/LSP recovery and profiles), not the numeric extension ABI. See the [1.0.6 reliability findings](../roadmaps/RELIABILITY-1.0.6.md): validation-only run 53241569187 contained 1,430 cases, 1,395 passes and 35 conditional skips; genuine pinned Build 17 → Build 31 upgrade tests passed across native platforms, equal-version official replacements were rejected, and renamed custom JARs remained manual. This evidence concerns that earlier tested commit, not the still-running final 1.0.6 release validation.
- The frozen [public ABI inventory](../src/test/resources/extension-api-1.0.6.txt) contains 329 binary-surface entries compiled directly from the unmodified 1.0.6 candidate sources with JDK 25 before the 1.0.7 API change. `ExtensionCapabilityContractTest` compares the declared public types/constructors/method descriptors/fields, default and abstract status with the new SDK, rejects loss or changed signatures and rejects new abstract obligations in existing public interfaces. This is a binary-surface guard, not proof of every generic source compatibility nuance or every third-party provider's behavior.
- Focused Windows JDK 25 test run (2027-01-02, isolated Maven/Swing profile): `ExtensionCapabilityContractTest` 2/2; `ExtensionApiContractTest` 2/2; `ExtensionMetadataTest` 4/4; `ExtensionExampleJarLifecycleTest` 3/3; total 11/11, zero failures/errors/skips. The lifecycle test builds and loads the actual Hello and Lua examples, official Python adapter and legacy binary compiled against older API stubs; the new capability-aware third-party ServiceLoader JAR queries the real host, runs a command and disables/uninstalls cleanly. Representative old/future provider behavior and native Windows/macOS/Linux package/catalog checks remain part of the final separate 1.0.7 acceptance/release gate; this is not a release or comprehensive cross-platform execution claim.

## Kurzfassung (DE)

Die numerische API bleibt **1**. `ExtensionContext.capabilities()` liefert den tatsächlich implementierten, unveränderlichen Capability-Vertrag; unbekannte IDs und nicht verstandene Vertragsversionen werden nicht als unterstützt behandelt. Eine Capability ist keine Berechtigung und kein Nachweis, dass ein externes Tool installiert oder ein Benutzer angemeldet ist. Ältere JARs behalten ihre Metadaten-, Review- und Kompatibilitätsregeln; neu notwendige Schnittstellen erfordern die passende minimale Frame-Version. Bestehende Signaturen, Konstruktoren und Enum-Konstanten werden nicht entfernt. Die erste neue Verhandlungsschnittstelle ist additiv und wird mit der 1.0.7-Version veröffentlicht. Der Entwicklungsbranch folgt zunächst dem noch nicht final veröffentlichten 1.0.6-Kandidaten. Vollständige native Kompatibilitäts- und Release-Tests folgen erst der separaten Abnahme.

## Versioned private settings and metadata (1.0.7)

Advertised host capabilities: `settings.versioned-private:1` and `metadata.prerequisites:1`. Existing API-1 `registerSetting` and existing per-owner reviewed portable primitive settings remain compatible. New extensions can instead call `registerSettingsSchema(new ExtensionSettingsSchema(version, fields, migrations))` once during activation, before any legacy setting registration. Fields keep the existing typed String, Boolean, Integer and Choice descriptors, range and enum validation, and the Frame-owned settings manager. Read with the same registered field via `settingValue`. Unregistered fields cannot be read through this API.

A versioned store is private to its extension ID and separate from projects and other extension owners; it is shared across editor profiles just like the established structured settings. Its values are not included in portable profiles, even primitives. No key, trust decision, consent or account information is copied across extension IDs; these settings are ordinary local preferences, not a secret vault. Direct Java code has the user's privileges: this is not a sandbox. Never put credentials or consent state into an extension settings schema; keep such data in provider-controlled secure storage and preserve the existing JAR trust/review mechanism.

An absent store starts at the declared version; a nonempty unversioned legacy store is version 0. Explicit forward steps are bounded immutable rename/removal declarations with a single source version; a complete chain is required for existing stores. Rename collisions, overlapping keys, sensitive-key renames, malformed current/migrated values, missing steps and downgrades fail closed. All steps are applied atomically after validation, unknown old keys remain private unless explicitly removed, and failed migration does not modify the settings file. No arbitrary migration code runs as a storage hook. An explicitly enabled/trusted extension can migrate its own settings during activation; migration is not an import action or a transfer of approval, and an extension's subsequent activation failure is distinct from migration failure.

Optional manifest properties (legacy manifests need not change):
- `platforms=windows,macos,linux` and `architectures=x86_64,aarch64`: a comma-separated allowlist; omitted is unrestricted.
- `minJavaVersion=25`: minimum actual host Java feature version. External language tools still use their existing runtime/provisioning checks, not claims inferred from this property.
- `requiresCapabilities=settings.versioned-private:1,commands.metadata:1`: host contract revisions, checked before executing a JAR.
- `declaresCapabilities=example.format,example.test`: declarative extension-provided metadata only, not verified runtime support, permission, or tool availability.

Metadata is validated consistently before activation/install and in the digest-bound official catalog; release index generation preserves optional properties. None of the properties initiates downloads, grants permissions or executes external code. Existing API-1 capability/ABI contract tests remain green.

Focused evidence at code checkpoint `b1e73a848edfe976fab5a789dc93b1e279ce9536`: Windows 28 cases (26 passed; one conditional symlink privilege skip and one live catalog access skip; no failures/errors), Mac 20/20 and Arch Hyprland 20/20 (actual settings manager dialogs and real compiled JARs, no skips/errors). The versioned fixture starts with a legacy persisted value, activates a JAR with declared prerequisites, reads the migrated value via the public API, exercises actual manager Cancel, validation and Save, then disables/re-enables and confirms persistence. Additional tests cover atomic invalid migration and separate owners, export rejection, valid/missing prerequisites, legacy metadata and API-1 ABI. Release metadata generator unit tests: 12/12; synthetic staging only, no publication. Full release matrix is deferred to the approved final gate.
