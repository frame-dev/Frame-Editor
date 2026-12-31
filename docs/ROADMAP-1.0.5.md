# Frame Editor 1.0.5 - developer experience, tooling and performance

Status: planned (2026-12-31). Baseline: published [1.0.4 Build 27](https://github.com/frame-dev/Frame-Editor/releases/tag/v1.0.4-build.27). This is a roadmap, not a release announcement. Carry forward the verified features and security guarantees of 1.0.4. Existing capabilities below are to be improved, not unnecessarily reimplemented.

## 1. Git and source control

- [ ] Improve the existing Git changes view with a responsive file tree, status filters, staged/unstaged grouping, branch and ahead/behind indicators, and refresh/cancellation.
- [ ] Improve the existing diff viewer with side-by-side and unified views, line navigation, syntax highlighting, whitespace toggle and keyboard shortcuts.
- [ ] Add reviewable individual hunk staging/unstaging; preserve unrelated index and working-tree changes, including dirty editor tabs.
- [ ] Improve the existing three-way conflict editor (Base/Ours/Theirs), clear unresolved markers, preview and explicit save; never stage or commit automatically.
- [ ] Improve log/commit history with search, author/date filters, commit details and file history/navigation.
- [ ] Add safe branch switching/creation and remote fetch/pull/push controls with clear progress and conflict handling; use existing Git credentials without displaying secrets. Confirm operations that can overwrite or discard data; no force-push defaults.
- [ ] Test repositories with no commits, detached HEAD, nested worktrees, Unicode paths, renamed/binary files and merge conflicts; keep command execution off the EDT.

## 2. Workspace search, navigation and editing

- [ ] Improve existing project search with incremental cancellable results, match counts, case/whole-word/regex controls, include/exclude globs and configurable limits.
- [ ] Add project-wide Find and Replace with per-file/per-match selection, before/after preview, exact revision checks and safe undo/recovery; respect unsaved buffers, exclusions and file encoding.
- [ ] Improve Quick Open and existing Command Palette ranking, fuzzy matching, aliases, categories, shortcuts, recent/project actions and discoverability of extension commands.
- [ ] Improve workspace symbol/file navigation, breadcrumbs, recent locations and keyboard-only navigation; use actual LSP results where available, with a clear fallback.
- [ ] Improve diagnostics navigation, grouped Problems filters and actionable quick fixes; prevent stale results after editing or project switches.
- [ ] Improve multi-file navigation, tab pinning/order, split editors and saved layouts where feasible; preserve dirty documents on layout/profile changes.
- [ ] Review configurable snippets, editor shortcuts and indentation; maintain existing settings and language-specific defaults.

## 3. Run, Debug and Test Explorer

- [ ] Improve run configuration discovery and editing: executable, arguments, working directory, environment overrides and toolchain; validate effective configuration before launch.
- [ ] Improve Debug panel with clearer stack, variables, watches/evaluate where supported, breakpoint list and navigation; show explicit unsupported capabilities, never invent values.
- [ ] Verify Java JDI stepping, breakpoint lifecycle and dependency resolution for real Maven/Gradle projects; preserve standalone Java.
- [ ] Improve Test Explorer discovery, grouping, filtering, rerun failed/selected tests, progress, duration, failure stack traces and source navigation.
- [ ] Ensure stale output, missing reports, canceled runs and failed discovery cannot be displayed as passing results; isolate concurrent runs.
- [ ] Improve process output readability, search, copy, scrolling and cancellation; verify owned subprocess cleanup and PATH behavior.
- [ ] Exercise official language runners and supported debug adapters with real projects; document native/platform limitations honestly.

## 4. Codex extension

- [ ] Add an explicit conversation history/session browser (new, resume, rename, delete with confirmation, export sanitized transcript if requested); scope histories by profile and workspace, persist safely without credentials.
- [ ] Add explicit context selection for open/current files, selection, project files and user-attached snippets; show effective context and exclude secrets/unapproved out-of-project files.
- [ ] Add reasoning-effort selection based on capabilities advertised by the actual selected model/App Server; keep automatic/default option, no unsupported hard-coded choices.
- [ ] Preserve existing account-provided model picker, independent chat text zoom, modern dialog design, explicit sign-in and managed CLI checksum verification.
- [ ] Improve streaming transcript rendering, Markdown/code/diff readability, copy actions, status, cancellation, reconnect and actionable errors; keep UI responsive for long replies.
- [ ] Improve proposed-change review with per-file/hunk navigation, clear context and protected dirty/revision-changed files; maintain staged-only edits, explicit apply/discard and existing approval/sandbox settings.
- [ ] Test real App Server protocol/model discovery, cancellation, connection failure and fail-closed permissions on supported native platforms; use non-secret fixtures and never rely on production user credentials in automated tests.

## 5. Workbench, settings and extensions

- [ ] Polish theme-consistent Git/Search/Debug/Test/Command Palette views with dark/light modes, DPI scaling, keyboard accessibility and layout persistence.
- [ ] Improve Settings discoverability and profile-specific shortcuts/settings; preserve advanced YAML, existing user choices and compatible extension settings.
- [ ] Improve Extension Browser search/filtering, compatibility/update status, failure messages and safe rollback; keep custom extensions manual and isolate profile changes.
- [ ] Extend public extension interfaces only where needed for the new functionality; maintain backwards compatibility or document explicit versioned migration.
- [ ] Update API reference, capabilities (DE/EN), examples and compatibility metadata; build and test all official extensions and third-party example JARs.

## 6. Performance and stability

- [ ] Use the published 1.0.4 Build 27 as the reference. Repeat paired short cold/warm startup, project/file opening, editing, search, structure and completion measurements on identical inputs, JVM and hardware.
- [ ] Profile startup (including splash overhead), synchronous restore and Swing EDT text materialization; investigate the documented warm macOS startup regression. Defer optional work where safe without compromising readiness.
- [ ] Optimize confirmed search/indexing/large-file bottlenecks, debounce and cancel obsolete work; preserve search results, typing, syntax and folding correctness.
- [ ] Measure real LSP completion latency, bounded caches, heap and process counts after repeated project/extension open-close cycles; fix confirmed leaks and avoid redundant downloads.
- [ ] Verify watch events, external edits, crash recovery, autosave checkpoints, Windows sharing locks, rapid project switches and UI responsiveness; preserve unsaved work.
- [ ] Verify no-project handling, profile switching, native high-DPI/keyboard handling (including real Linux typing and completion), sandbox fail-closed behavior and clean process teardown.
- [ ] Carry forward unresolved exploratory checks from [1.0.4](ROADMAP-1.0.4.md); report measured improvements, regressions and limitations separately. No multi-hour/long-duration soak tests.

## 7. Validation and release

- [ ] Implement in testable increments. Check off an individual item only when its scope has been implemented and acceptance checks are documented; record partially completed work and conditional skips explicitly.
- [ ] Add deterministic regression tests for each defect; run short targeted tests and complete clean native platform builds on Windows, macOS and Ubuntu (console with Xvfb where needed).
- [ ] Verify real LSP, completion, Git, run/debug/test, UI, packaged application smoke tests, all official extensions and custom examples; do not skip required checks.
- [ ] Preserve sanitized failure logs; validate existing updater, checksum-protected downloads, compatibility and rollback from 1.0.4.
- [ ] Update README with actual core-editor screenshots only (no Codex screenshots or private data), relevant source build instructions, changelog and developer documentation.
- [ ] Prepare a local preview for Darryl and incorporate feedback. Push/release only when authorized; publish only after all required platform checks pass. Preserve last working release and clean up only failed unpublished drafts.

## Implementation order

1. Workspace search/replace and Git improvements.
2. Debugger, Test Explorer and Command Palette improvements.
3. Codex conversation/context/reasoning improvements.
4. Workbench/API polish, performance profiling and compatibility.
5. Integrated preview and full platform validation, documentation and separately approved release.

## Implementation progress

Record dated test evidence here as work progresses. Broad roadmap items remain open unless their entire acceptance scope is verified.

### 2026-12-31 — test execution and Codex preview work

- [x] Separate 11 reviewed independent unit-test classes into one reusable JVM; other tests retain isolated forks, and explicit Maven test selections retain their original behavior. Windows JDK 25 paired sample: 32 tests, 9.65 s to 4.15 s (57% reduction for this subset).
- [x] Verify full split execution on Windows: all 87 test-class reports present, 262 tests, zero failures/errors, 18 environment-dependent skips. No required test removed. Cross-platform timing and further CI optimizations remain open.
- [x] Implement and locally verify GFM table rendering, responsive narrow layout and styled Markdown; 5 focused renderer tests passed.
- [x] Implement bounded literal App Server activity projection for command/output/file changes/tool status and plan/public summary; 4 focused activity tests passed. Integrated preview and real authenticated turn still open.
- [x] Implement explicit per-turn Full access option with clear warning and safe default; 17 focused Codex tests, zero failures/errors, one optional native-runtime check skipped. Verified modal confirmation/cancel and protocol with fake server; no real unrestricted execution.
- [ ] Verify integrated multi-chat history, per-chat mode preference (not persisted authority), profile/workspace isolation, error cases and combined preview with final source.
### Extension platform and Codex expansion (2026-12-31)

- [x] Add `registerSyntax(String yaml)` with extension ownership, activation/cleanup, user YAML precedence, refresh of open buffers, and DE/EN documentation. Real compiled JAR lifecycle and working HelloScript sample tested (Windows).
- [x] Add public registration/opening of custom extension-owned configuration windows with explicit save, theme-native host, and cleanup. Six configuration/settings/syntax lifecycle tests and four example tests passed locally; other native platforms remain open.
- [ ] Audit remaining useful extension points (editor context and selection snapshots, inline suggestions, context menus, diagnostics, project/runner/formatter hooks, and configuration), support stable versioned interfaces, preserve user settings and cleanly remove contributions. Trusted in-process Java extensions are not OS security sandboxes.
- [x] Extend managed runtime provisioning for Ruby on Windows x64: checksum-pinned RubyInstaller, safe local extraction, bundled native gems and locked Ruby LSP bundle; real JSON-RPC initialization verified in an isolated fresh Frame home. See [provisioning matrix](LANGUAGE-SERVER-PROVISIONING.md).
- [ ] Verify fresh-OS server and runtime provisioning for every supported language/architecture; address remaining Linux/macOS Ruby and Swift toolchain prerequisites where officially supported. Do not silently install system software or claim unsupported combinations are verified.
- [x] Add Codex local multi-chat history scoped by profile/workspace, with last-used access metadata but no persisted permission grants. Multiple-chat restore and profile switch tests passed.
- [x] Add Codex configuration dialog (account, runtime, chat/zoom, supported model/reasoning, access); verify startup selector behavior before first prompt, offline preference, per-turn Full Access consent, model loading/retry. Windows aggregate 31 tests green, one opt-in native test skipped; real account-free Debian App Server verified all three permission profiles without issuing a turn. macOS native still open.
- [ ] Fix live chat rendering: compact collapsible per-action summaries, full selectable code/output on demand at any dock width, readable Markdown/code cards and working vertical scroll that follows only at bottom.
- [ ] Add explicit current-file and selected-code context attachments with visible review/removal, bounded data and no implicit extra file sharing; chat rename/delete with explicit confirmation.
- [ ] Verify Codex inline code suggestions in a live authenticated editor: automatic mode ready by default with first-use informed consent, a disable switch, bounded read-only editor context, ghost text, Tab/Escape, independent LSP completion, latest stable-caret retry and quiet status. Keep revision/caret and privacy checks internal; no silent source sharing or unrestricted model turns.
- [ ] Evaluate additional features from the [official IDE extension](https://developers.openai.com/codex/ide), [commands](https://learn.chatgpt.com/docs/developer-commands?surface=ide) and [settings](https://learn.chatgpt.com/docs/developer-settings?surface=ide): review/plan/status commands, optional startup focus, configurable composer Enter behavior, chat fork/compaction and richer change summaries. Keep unsupported features explicit; cloud delegation, MCP configuration and automatic background context need their own capability and permission review.
- [ ] Verify final integrated preview (including actual user-facing UI, reported problems and separately confirmed native platform tests); version, tests and release gate still pending.

### Integrated AI extensions, theme and Linux launcher (2026-12-31, evening)

- [x] Implement theme-adaptive Markdown, GFM tables, compact human-readable expandable activity/output cards and code blocks; verify scrolling and selection, dark/light theme changes, narrow dock widths (320–440 px), and rendered contrast. Actual Windows and macOS focused theme tests passed.
- [x] Add context chips, local account/profile/workspace history and chat rename/delete, model/effort and access choices before first prompt, end-of-turn status and file-level additions/deletions where exact diff evidence exists. Full Access requires explicit confirmation and no persisted grant; reconnect on Send uses existing account only and does not duplicate turns. Unknown diff counts are identified rather than fabricated.
- [x] Add generic host inline-suggestion registration, bounded context and revision-checked preview, dim syntax ghost in the editor, Tab acceptance and Escape dismissal. Passive LSP completion can yield to a valid ghost while explicit/navigated completion retains priority; retain latest valid caret retry on slow/cancelled responses. Windows GUI tests verified typing, modal focus, stale rejection, popup precedence and light/dark rendering.
- [x] Fast/quiet inline implementation: 250 ms host debounce, 750 ms minimum request spacing, no routine cancellation spam, genuine failures remain visible. Eight focused host and thirteen focused Codex tests passed separately; final combined package and authenticated live preview remain open.
- [x] Extend existing GitHub Copilot module: theme-aware chat, account/workspace-scoped local history, context, settings, official supported model/effort options, staged change review and consent-gated restricted chat-inference inline proposals. Preserve tool-free SDK restrictions; do not claim native completion or Codex Full Access parity. Nine tests including native account-free negotiation passed on Windows and macOS; actual authenticated inference remains open.
- [x] Verify prior integrated snapshot on macOS Apple Silicon: 19 focused editor tests, 51 Codex tests including native official App Server, and nine Copilot tests including native CLI negotiation, all with zero failures/errors/skips. Windows previous snapshot full core 278 tests with 18 environment-dependent skips, zero failures/errors; final focused host eight and Codex 51 zero skips. Latest fast/quiet changes require final combined platform validation.
- [x] Linux portable desktop archives include Frame PNG and a user-local desktop-entry installer; optional adjacent branded launcher visible in KDE Dolphin. Real Debian WSL package and EndeavourOS KDE/Wayland launcher validated. Bare executable/ZIP icons remain file-manager controlled.
- [ ] Complete actual live-account inline suggestion test, Linux EndeavourOS native keyboard and GUI tests, latest Windows/macOS/Linux platform and all extension builds; keep release/push gated on explicit approval.

### Source-only development preview (2026-12-31)

- [x] Latest focused Linux Codex suite: 53/53 passed; Copilot suite: 9/9 passed. Final compact/header ghost fallback tests passed on Windows with dark/light rendering and real Tab acceptance using a synthetic provider.
- [ ] Ordinary core suite on Linux: 250 total, one KDE window-geometry failure and 21 environment-dependent skips. XWayland Robot-generated input remains unverified in the real desktop; authenticated live inline acceptance remains pending. These are open validation items, not a completed 1.0.5 release.
- [ ] Final combined packages and platform checks, extension compatibility/version updates, and release approval remain pending. This source-only push does not publish a release or start a workflow.
