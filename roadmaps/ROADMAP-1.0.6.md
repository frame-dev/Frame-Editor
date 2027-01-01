# Frame Editor 1.0.6 - faster, precise validation

Status: in progress (2027-01-01). 1.0.5 Build 31 is published. Current focus: test performance and coverage, item 1.5 (slow prerequisites and scheduling). See [the measured release baseline](VALIDATION-BASELINE-1.0.5.md) and [coverage inventory](VALIDATION-COVERAGE-1.0.6.md). Keep the previously published 1.0.5 release and its gates unchanged. No release without separate approval.

## 1. Test performance and coverage

- [x] Record the 1.0.5 release baseline on Windows, macOS and Ubuntu: total tests, passed/failed/skipped, wall-clock job time, per-class timings, dependency setup, builds, packaging and native smoke tests. Separate repeated runs and conditional skips.
- [x] Classify each test as platform-independent unit/contract, native platform integration, real toolchain/LSP/provisioning, UI/keyboard/rendering or package/update regression. Document what behavior each covers and retain the Build 28/29 defect regressions.
- [x] Create a fast validation path for ordinary changes: compile and run reviewed deterministic unit/contract tests plus changed-area regressions; fail closed on missing coverage. Preserve isolated JVMs for tests that mutate global profile, language registry or UI state; reuse forks only when independence is demonstrated.
- [x] Reduce unnecessary repeated executions during ordinary development through a separate smoke/changed-area workflow. Hosted Ubuntu smoke verified (14 Maven + 7 policy tests, no failures/skips, 19.57s); changed-area selection fails closed for unmapped changes. Retain all final release tests on Windows/macOS/Ubuntu, including paths and aliases, locks, native window/focus/DPI, real servers, external processes, packaging, updater and official extensions. Keep required security and regression assertions; optimize equivalent setup and scheduling rather than disabling release tests.
- [x] Improve slow prerequisites and test scheduling (local ProjectReloadTest phase timings, 45-case shared-fork and 26-case serial/parallel experiments recorded; cache/startup variance confirmed; native comparison 26/26 on each mode and platform; integrated test schedule implemented; hosted and native Mac smoke passed; full matrix run 53175262337 blocked on all three platforms only by mismatched Build 32/31 changelog metadata; validation-only metadata selection corrected and Mac WhatsNewTest 2/2 plus Python release/scheduling policy 13/13 verified; corrected full rerun 53179288523 succeeded on all three platforms; exact Build31 class/count/skip inventory retained: 1,349 cases, 1,311 passed, 38 conditional skips, 0 errors/failures): reuse verified dependency/package download caches, avoid repeated unnecessary setup, parallelize independent suites safely, bound subprocesses and waits, and isolate profile/fixture state. Never share mutable state, real user data or credentials.
- [x] Measure before/after using comparable workloads and native runners (two hosted same-case fork comparisons recorded; whole-matrix phase comparison recorded; Windows full-run slowdown recorded twice; same-runner paired diagnostic 36 identical cases in both orders, second run consistently faster regardless of revision, no production-source difference; Windows whole-suite speedup not established). Aim for a substantially faster fast-check path and shorter full release wall time; fewer repeated cases only if the coverage comparison proves equivalence. Investigate failures and flaky results instead of increasing timeouts blindly or lowering assertions.
- [x] Verify the new fast and release paths with representative injected faults / targeted negative cases. Local Mac and hosted Ubuntu fault probe 53188603234 passed: unknown change refused, deliberate Java assertion failed the real smoke command, restored 14-case smoke passed, 19 release/scheduling/summary policy cases passed; full native coverage and release-skipped branch behavior independently confirmed. Ensure every required release gate and actual packaged artifact remains independently verified. Publish test counts, timings, coverage decisions and limitations in the roadmap and CI summary.

## 2. Editor performance and memory

- [ ] Establish short same-machine 1.0.5 versus 1.0.6 baselines (initial Mac 36-probe measurement and peak RSS recorded; native matrix 53189351681 running; live completion and first-view/process metrics remain open) for cold/warm startup, first useful editor view, reused profiles, large files and projects, search/index/navigation, typing and completion. Measure RSS/heap and owned processes; do not claim a speedup without repeatable evidence.
- [ ] Profile slow startup and large-file editing before optimizing. Move or defer optional work only where measured benefit is reliable; preserve first-use readiness, syntax/folding, caret behavior, live previews and UI responsiveness. Retain platform-specific policy where appropriate.
- [ ] Reduce unnecessary indexing, repeat parsing and background work through bounded caches, cancellation, debouncing and cleanup. Verify short repeated project/profile transitions with no retained owned server processes, watchers or growing unbounded caches. No multi-hour soak tests.

- [ ] Measure and improve input-to-paint latency, scrolling, completion popup and cancellation under concurrent indexing or extension work. Compare short median and tail-latency measurements on ordinary and large projects; never suppress syntax, diagnostics, or completion to make measurements favorable.
- [ ] Reduce idle CPU, memory and unnecessary watchers/process wakeups; verify many open tabs, rapid project switches and constrained heap with bounded caches, safe lazy initialization and reliable cleanup. Measure actual memory and native process ownership; avoid long-duration soak tests.
- [ ] Audit generated/output directory exclusions and incremental indexing across Maven, Gradle, Node and other project types; avoid repeated scans while preserving correct invalidation, search results and navigation when files are created, renamed or changed.

- [ ] Audit and remove demonstrably unused imports, unreachable/dead code, obsolete helpers, duplicate implementations and unnecessary dependencies where confirmed by source analysis and builds. Preserve public APIs, ServiceLoader/reflective extension hooks, dynamic resources and platform-specific paths; do not delete solely because a static search finds no direct caller. Run focused and complete native regression tests, document necessary retained code and keep changes reviewable. Resolve compiler and IDE warnings at their source wherever practical. For necessary, reviewed code with an intentional warning, use narrowly scoped @SuppressWarnings with the precise supported warning key and a short justification. Never suppress genuine null-safety, security or compatibility defects or use blanket all-warning suppression; verify warning changes in builds and tests.

## 3. Language servers, extensions and live preview reliability

- [ ] Verify real managed server start/stop, dependency provisioning, cancellation/reconnect, offline reuse, retryable failures, project/profile switches and stale-result rejection. Keep explicit user settings, trust and permission boundaries.
- [ ] Harden official extension lifecycle, compatibility errors, failed install/update rollback and scoped process cleanup. Verify existing API binary/source compatibility and supported older JARs without introducing new public API or extension feature scope; API expansion and developer documentation are planned for 1.0.7. Test mixed official extensions and supported custom examples; never auto-enable an unreviewed JAR or overwrite external tools.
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

## 7. Release acceptance

- [ ] Automate concise, structured GitHub release notes in the release workflow: current-version changes from CHANGELOG, platform-specific direct downloads and sizes, runtime requirements, optional extensions/index, native validation results, documented limitations, source/roadmap/API links and checksum manifest. Generate from the exact release commit and verified assets; preserve earlier release notes and publish only after the complete three-platform release gate and explicit release authorization. Preliminary receipt helper has three passing policy tests; integrate it only after preceding sections are complete.

- [ ] Show the measured improvement and documented retained coverage, with a local preview when production behavior changes. Obtain release authorization before publication.
