# Frame Editor 1.0.6 - faster, precise validation

Status: planned (2027-01-01). Start after the approved 1.0.5 release is published. Do not change the running 1.0.5 release gates. No release without separate approval.

## 1. Test performance and coverage

- [ ] Record the 1.0.5 release baseline on Windows, macOS and Ubuntu: total tests, passed/failed/skipped, wall-clock job time, per-class timings, dependency setup, builds, packaging and native smoke tests. Separate repeated runs and conditional skips.
- [ ] Classify each test as platform-independent unit/contract, native platform integration, real toolchain/LSP/provisioning, UI/keyboard/rendering or package/update regression. Document what behavior each covers and retain the Build 28/29 defect regressions.
- [ ] Create a fast validation path for ordinary changes: compile and run reviewed deterministic unit/contract tests plus changed-area regressions; fail closed on missing coverage. Preserve isolated JVMs for tests that mutate global profile, language registry or UI state; reuse forks only when independence is demonstrated.
- [ ] Reduce redundant execution across platforms only when equivalent behavior is demonstrably platform-independent. Retain native Windows/macOS/Ubuntu checks for paths and aliases, locks, window/focus/DPI, real language servers, external processes, packaging, updater and official extension behavior. Keep all required security and regression assertions; consolidate genuinely overlapping tests rather than disabling them.
- [ ] Improve slow prerequisites and test scheduling: reuse verified dependency/package download caches, avoid repeated unnecessary setup, parallelize independent suites safely, bound subprocesses and waits, and isolate profile/fixture state. Never share mutable state, real user data or credentials.
- [ ] Measure before/after using comparable workloads and native runners. Aim for a substantially faster fast-check path and shorter full release wall time; fewer repeated cases only if the coverage comparison proves equivalence. Investigate failures and flaky results instead of increasing timeouts blindly or lowering assertions.
- [ ] Verify the new fast and release paths with representative injected faults / targeted negative cases. Ensure every required release gate and actual packaged artifact remains independently verified. Publish test counts, timings, coverage decisions and limitations in the roadmap and CI summary.

## 2. Editor performance and memory

- [ ] Establish short same-machine 1.0.5 versus 1.0.6 baselines for cold/warm startup, first useful editor view, reused profiles, large files and projects, search/index/navigation, typing and completion. Measure RSS/heap and owned processes; do not claim a speedup without repeatable evidence.
- [ ] Profile slow startup and large-file editing before optimizing. Move or defer optional work only where measured benefit is reliable; preserve first-use readiness, syntax/folding, caret behavior, live previews and UI responsiveness. Retain platform-specific policy where appropriate.
- [ ] Reduce unnecessary indexing, repeat parsing and background work through bounded caches, cancellation, debouncing and cleanup. Verify short repeated project/profile transitions with no retained owned server processes, watchers or growing unbounded caches. No multi-hour soak tests.

## 3. Language servers, extensions and live preview reliability

- [ ] Verify real managed server start/stop, dependency provisioning, cancellation/reconnect, offline reuse, retryable failures, project/profile switches and stale-result rejection. Keep explicit user settings, trust and permission boundaries.
- [ ] Harden official extension lifecycle, compatibility errors, failed install/update rollback and scoped process cleanup. Test mixed official extensions and supported custom examples; never auto-enable an unreviewed JAR or overwrite external tools.
- [ ] Review live Markdown/website preview startup, relevant live edits, local links, session persistence, stop/restart and native browser failure/recovery. Preserve approved root and resource restrictions, explicit script consent, all bundled themes and existing split layout.

## 4. Diagnostics and usability

- [ ] Introduce or improve a unified Diagnostics/Status view for language servers, extension activation, runner/debugger/test and live preview problems. Show actionable failure reason, relevant version/state, retry or settings action and sanitized details on demand.
- [ ] Improve error reporting and safe recovery for missing SDKs, failed downloads, process exits, offline state and timeouts. Avoid exposing tokens, private paths/source or credentials; do not mislabel unavailable capability as working.
- [ ] Test readable, theme-consistent diagnostics on Windows, macOS and Linux, including keyboard navigation, narrow docks, copyable sanitized reports and clear recovery actions.

## 5. Portable profiles

- [ ] Add explicit profile export/import for selected theme, keyboard shortcuts, editor preferences and compatible extension settings; use a versioned, documented portable format, validate imported data and show a preview before applying.
- [ ] Exclude credentials, tokens, private chats, account sessions, machine-specific executable paths and trust approvals by default. Never silently activate imported extensions; verify compatibility and require fresh review where necessary.
- [ ] Support safe conflict handling, new-profile import and rollback without overwriting the current profile or dirty documents. Verify cross-platform Windows/macOS/Linux round trips, invalid data and older format migration.

## 6. Accessibility and high-DPI usability

- [ ] Audit keyboard-only navigation, focus visibility, accessible names, menus/dialogs, editor and tool-window actions, and shortcuts; improve gaps without breaking existing keybindings.
- [ ] Verify readable typography, contrast and button states in bundled light/dark themes, high-DPI scaling, narrow docks and enlarged text, including live theme changes. Preserve custom theme choices and OS accessibility settings.
- [ ] Add representative keyboard and visual regression checks; document screen-reader and physical multi-monitor limitations rather than asserting untested support.

## 7. Public extension API and developer experience

- [ ] Audit the existing public API and versioned compatibility contract. Extend capabilities additively where justified; keep existing supported third-party JARs working, document deprecated features and provide explicit versioned migration only when unavoidable.
- [ ] Improve documented, opt-in extension points for workspace/project events, current editor/document context, commands, menus, settings, dock/tool views, diagnostics, language tooling and runner/test integrations where the current API lacks a safe hook. Keep callbacks cancellable, bounded and lifecycle-aware; protect unsaved documents and private data.
- [ ] Provide explicit capability/permission metadata and clear compatibility/failure diagnostics for developers, including safe installation, enable/disable and unloading. No automatic trust or unrestricted access expansion for existing extensions.
- [ ] Improve the extension starter examples and developer workflow: minimal Maven project/template, sample commands, settings, dock and language/runner contributions; clear build/package/debug instructions, versioned API reference and DE/EN compatibility guidance.
- [ ] Verify source and binary compatibility with previously supported official and third-party examples, plus newly documented extension points; real lifecycle, failure isolation and compatibility tests on all three platforms. Publish precise capability/limitation documentation.

## 8. Release acceptance

- [ ] Show the measured improvement and documented retained coverage, with a local preview when production behavior changes. Obtain release authorization before publication.
