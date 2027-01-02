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
| `commands.workbench` | `registerWorkbenchAction`, existing placements/groups/icons/shortcut conflict behavior |
| `documents.workspace` | `projectFolder`, `activeFile`, `activeText`, `replaceSelection`, `open` |
| `documents.snapshots` | `activeDocument`, `openDocuments`, `dirtyDocumentPaths` |
| `documents.selection` | `activeSelection`, revision-bound UTF-16 selection |
| `documents.edit-revision` | `editDocument` checks exact open-document identity/revision/writability |
| `documents.refresh-confirmed-files` | `refreshAppliedFiles` verifies expected saved disk content and skips dirty documents |
| `events.workspace` | `onWorkspaceEvent`: existing project, active-file, open/close/save notifications |
| `profile.active` | `activeProfileName` |
| `settings.private` | `dataDirectory`, `readSetting`, `writeSetting` |
| `settings.typed` | `registerSetting`, `settingValue`, `ExtensionSetting` |
| `settings.configuration-page` | `registerConfiguration`, `showConfiguration`, `ConfigurationPage` |
| `views.tool-panel` | `showToolPanel`, `showRightToolPanel`, `hideToolPanel`, initial dock position |
| `views.console` | `openConsole`, `ExtensionConsole` operations, explicit process argument vector and cleanup |
| `notifications.actions` | `status`, `notifyUser` and lifecycle-owned actions |
| `notifications.rich` | `notifyRich`, safe native rendering of `NotificationContent` |
| `themes.import` | `registerTheme`, validated persistent theme import |
| `editor.syntax` | `registerSyntax`, activation-owned syntax definitions; user's YAML wins |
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

The six preexisting public top-level types are `FrameExtension`, `ExtensionContext`, `ExtensionConsole`, `ExtensionSetting`, `NotificationContent`, and `ProjectRunner`, including their public nested interfaces, records and enums. `ExtensionCapabilities` and `ExtensionContext.capabilities()` are the additive negotiation surface. Their host inventory is not a manifest trust token. It deliberately does **not** advertise future general-purpose cancellable task handles, reviewed multi-file editing, snippets/templates, arbitrary tree/decorations, additional command metadata, debugger protocols, test providers, or external provider-specific features: those need their own later implementation and contract revision.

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
