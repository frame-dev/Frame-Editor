# Command Palette inventory (1.0.7)

The Command Palette uses the existing live Swing action registry. This is a discoverability and eligibility change, not an alternate executor. The canonical built-in inventory is [PaletteCatalog.java](../src/main/java/ch/framedev/ui/PaletteCatalog.java); its explicit entries include titles, categories, searchable descriptions and aliases. A live editor regression test verifies the inventory matches every registered built-in action. There are now 107 exposed built-in IDs (106 in the original 1.4 checkpoint; 1.7 added explicit language-server formatting) and two intentionally omitted IDs: the palette itself and the duplicate Search Everywhere action (the canonical Go to File / Search Everywhere command still opens the same picker and matches both names). Enabled third-party extension commands remain discoverable from the same registry; do not infer additional public command metadata support from this change. The subsequent additive extension metadata API is documented in [the capability contract](EXTENSION-CAPABILITY-CONTRACT.md#discoverable-extension-commands-107).

| Category | Count | Canonical action IDs |
|---|---:|---|
| Files & Workspace | 10 | `new`, `open`, `folder`, `newJava`, `save`, `saveAs`, `close`, `closeProject`, `recent`, `exit` |
| Editing | 12 | `undo`, `redo`, `cut`, `copy`, `paste`, `pasteOrganizeImports`, `selectAll`, `find`, `complete`, `duplicate`, `syntax`, `clearCarets` |
| Navigation | 13 | `quickOpen`, `goLine`, `structure`, `workspaceSymbols`, `recentLocations`, `back`, `forward`, `definition`, `declaration`, `typeDefinition`, `implementation`, `references`, `focusBreadcrumbs` |
| Code & Language | 11 | `renameSymbol`, `format`, `formatWith`, `formatLanguageServer`, `quickFix`, `parameterInfo`, `javaSymbolDocumentation`, `inspectJavaProject`, `organizeJavaImports`, `problems`, `servers` |
| Git & Search | 2 | `git`, `searchProject` |
| Run, Build & Test | 11 | `run`, `stopRun`, `runConfig`, `runProject`, `build`, `gradle`, `addJars`, `refreshDependencies`, `forceRefreshDependencies`, `cleanWorkspace`, `testExplorer` |
| Debug | 8 | `breakpoint`, `debug`, `resume`, `step`, `stepInto`, `stepOut`, `stopDebug`, `clearBreakpoints` |
| Terminal | 2 | `terminal`, `newTerminal` |
| Workbench | 19 | `explorer`, `focusExplorer`, `focusEditor`, `wrap`, `resetZoom`, `splitRight`, `splitDown`, `unsplit`, `pinTab`, `nextTab`, `previousTab`, `moveTabLeft`, `moveTabRight`, `focusOtherGroup`, `moveOtherGroup`, `rainbow`, `guides`, `minimap`, `breadcrumbs` |
| Preview | 4 | `preview`, `previewCode`, `previewOnly`, `previewSide` |
| Settings & Profiles | 8 | `settings`, `themes`, `icons`, `config`, `backToProject`, `reload`, `memorySettings`, `switchProfile` |
| Extensions | 3 | `extensions`, `browseExtensions`, `checkExtensionUpdates` |
| Help & Status | 4 | `diagnostics`, `notifications`, `checkUpdates`, `whatsNew` |

## Availability and behavior

- Existing Action enabled state remains authoritative. The palette further checks the current document, read-only state, selection, undo/redo, explicit workspace, repository/build markers, selected runner identity/source/mode, active navigation history, editor groups, preview support and active profile as applicable. A build or Git marker identifies an eligible workflow; it does not promise external tools or project build inputs are usable. These workflows retain their own validation, reviews and actionable errors.
- Semantic navigation, rename, explicit language-server formatting and code actions use the current ready language-server transport's **advertised initialization capabilities** (boolean support or present provider options). Unknown capabilities and unready/disconnected servers are not advertised as supported. Dynamic-only registrations and provider-specific features not reported in initialize are conservatively omitted for these palette commands until supported; no protocol behavior is changed.
- New direct entries for the profile chooser, official extension catalog/update checking, and three source/preview modes delegate to the existing profile, extension and preview workflows. No changes to trust, install/update review, file-save confirmation, execution, Git mutation or build approval are bypassed.
- Names, categories, descriptions, aliases and displayed actual key bindings are searchable. Existing exact, prefix, acronym, token and fuzzy ranking remains, recent actions break ranking ties, and only successfully dispatched actions enter the recent list. The recent list is cleared on profile change. Actions and eligibility are rechecked before queuing and again at actual dispatch, including current document, project, profile and Action object identity.
- The selected command's plain-text description is visible and accessible in the palette. Arrow/Page keys, Enter and Escape work from the search field; list selection and double-click remain supported. While the modal palette is open, a bounded 600 ms refresh reflects asynchronous action/server availability without resetting unchanged results. The timer stops when the dialog closes.

## Verification

Focused Windows JDK 25 run: 18 tests, 18 passes, zero errors/failures/skips. Tests comprise CommandPaletteTest (4), PaletteServerCapabilitiesTest (1), ExtensionExampleJarLifecycleTest (5), ExtensionApiContractTest (2), ExtensionCapabilityContractTest (2), ExtensionMetadataTest (4). The real isolated editor test inventories every action, checks empty/active project and plain/Markdown document differences, checks selected text, undo, Maven and Git marker availability, switches actual preview mode, refuses a replaced stale registered command, switches profile through the actual chooser, and checks recency isolation. The real palette dialog exercises searchable descriptions, selection navigation and Enter dispatch, and real compiled extension JAR tests still pass. Server capability fixtures verify absent, false, true and options-valued providers. Final native Windows/macOS/Linux qualification and the full matrix remain in section 7. These tests do not perform network extension installation or mutate Git repositories.
