# Frame Editor 1.0.4 – planned performance and stability fix

- Check for Performance fixes
- Check for Stability Issues

Status: planned only. Complete and verify the 1.0.3 release before beginning implementation. Keep 1.0.4 focused on measured performance, reliability, and backwards-compatible fixes; no feature expansion by default.

## Performance

- [ ] Compare the released 1.0.3 baseline and 1.0.4 on the same hardware, JVM, settings and representative projects, using repeated cold/warm measurements and reporting medians and regressions.
- [ ] Establish reproducible baseline measurements on Windows, macOS and Linux: cold/warm startup, project opening, typing latency, completion latency, heap/CPU and disk use.
- [ ] Profile Swing event-dispatch-thread stalls; keep file I/O, downloads, builds, Git, indexing, formatting and extension operations off the UI thread.
- [ ] Measure large-file syntax highlighting, folding, search, open-tab scaling, and explorer performance on large workspaces; optimize only confirmed bottlenecks.
- [ ] Reduce unnecessary LSP requests, debounce indexing and completion, cancel superseded tasks, reuse healthy processes, and verify latency with real language servers.
- [ ] Measure memory and process counts after repeated project open/close, extension activation, Codex/Copilot turns and notification history; detect and fix leaks or retained workers.
- [ ] Check cache growth and avoid redundant managed-tool downloads; use bounded cleanup without deleting user projects, settings or shared dependency caches without permission.

## Stability

- [ ] Exercise project switching, tab restore, native file pickers, file watchers, external file edits, autosave/recovery and large-file editing; protect unsaved work and handle conflicts explicitly.
- [ ] Verify LSP crash/reconnect, startup failures, cancellation and malformed responses; check actual JSON/YAML/XML and optional language servers on all three platforms.
- [ ] Verify build/run/debug/stop, subprocess teardown and missing tool/PATH behavior; ensure each process is reported accurately and no orphaned processes remain.
- [ ] Stress assistant edit review, permission dialogs (allow once/deny), cancellation, reconnect and cleanup; keep sandbox and file protections intact. Never use a real account or secrets in automated fixtures.
- [ ] Test extension load/unload, incompatible or corrupt packages, profile switching, automatic updates and rollback without damaging user settings.
- [ ] Verify UI consistency across themes, DPI/zoom, multiple monitors, fast focus changes, notifications and keyboard shortcuts. Reproduce race conditions with explicit event synchronization rather than transient label polling.

## Release verification

- [ ] Preserve actionable, sanitized test-failure logs and reports (failed assertion, observed UI state, process exit and relevant diagnostics), including failed CI jobs. Never expose secrets or private source in reports.
- [ ] Add regression tests for each confirmed defect; use repeated runs where timing matters and compare performance measurements against the baseline.
- [ ] Run full clean builds, required real GUI and LSP tests, optional extension builds, custom examples and packaged application smoke tests on Windows, macOS and Linux. Run Linux GUI fixtures from the console using Xvfb.
- [ ] Verify standard install/update, extension compatibility and rollback from the published 1.0.3 release. No partial publication or skipped required tests.
- [ ] Document measured improvements and limitations in the changelog, and publish only after the user's explicit approval and all required checks pass.
