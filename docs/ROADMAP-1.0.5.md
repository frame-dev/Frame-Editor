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

No 1.0.5 features are marked complete. Record dated test evidence here as work progresses.
