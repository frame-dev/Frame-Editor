# Frame Editor 1.0.4 - performance and stability

- Check for Performance fixes
- Check for Stability Issues

Status: Frame Editor 1.0.4 Build 27 was officially published on 2026-12-31 following release approval and successful required platform validation: <https://github.com/frame-dev/Frame-Editor/releases/tag/v1.0.4-build.27>. Unchecked exploratory performance and compatibility items remain documented rather than claiming unverified results.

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
- [x] Run full clean builds, required real GUI and LSP tests, optional extension builds, custom examples and packaged application smoke tests on Windows, macOS and Linux. Linux GUI fixtures ran from the console using Xvfb; Build 27 required platform jobs all passed.
- [ ] Verify standard install/update, extension compatibility and rollback from the published 1.0.3 release. No partial publication or skipped required tests.
- [x] Document measured improvements and limitations in the changelog, and publish only after explicit release approval and required checks pass. Build 27 published and verified.

## Implementation progress (2026-12-31)

- [x] Build the released 1.0.3 Build 25 tag (`ed508e9`) separately using Windows and JDK 27.0.1.1, without modifying the installed editor or active checkout.
- [x] Extend `scripts/WorkbenchPerformanceProbe.java` and run it against Build 25 with isolated profiles, two document sizes, actual text insert/remove pairs and explorer readiness. Three short runs per size; no multi-hour soak test.
- [x] Add a sanitized Surefire failure summary generator and two passing Python regression tests. Workflow integration must still be verified in CI.
- [x] Run the identical performance probe against the first 1.0.4 Windows candidate, on the same hardware, JVM and input; three alternating pairs per file size. No unsupported performance claim.
- [x] Windows: measure fresh and reused profiles (same JDK 25, three paired runs), including process CPU time, heap snapshot and isolated profile disk footprint.
- [ ] Extend coverage for real completion, retained heap/process counts and macOS/Linux; investigate fresh-profile timing/CPU variance and repeat on final candidate.

- [x] Windows: targeted LSP cancellation, completion presentation, lifecycle/recovery, actual PTY Run/Stop and session recovery regressions: 34 tests, no failures or errors, one existing conditional skip (31 December). This does not close the broader three-platform roadmap items.
- [x] Windows GUI: explicit project session identity, no-project extension scope and recovery verified with the real extension JAR. Second targeted run: 11 tests, no failures, errors or skips; candidate JAR packaged.

- [x] Verify 1.0.2 Build 20 runner API binary compatibility against the first candidate: all four RunnerContributionTest cases passed without skips.
- [x] Diagnose and retest the first broad Windows run's two failures: formatter toolchain must use compatible JDK 25 in the isolated profile; live Stop test now waits for a real child PID before stopping and proves it exits. Four targeted EditorTest cases passed under JDK 25.
- [x] Resolve both failures from the first broad Windows run (241 tests, 2 failures, 21 conditional skips); final clean JDK-25 core run: 259 tests, zero failures/errors, 21 conditional skips. No release.
- [x] Verify new profile write locking, staged runner cleanup and large asynchronous outline in the targeted JDK 25 run: 51 tests, no failures or errors, 2 optional live catalog/update skips; JAR packaged as development version 1.0.4.
- [x] Benchmark large asynchronous outline against the released JAR: all 8,000 expected symbols and filter results verified; EDT response and overall population improve in three alternating pairs.
- [x] Repeat the complete Windows core suite for the final integrated candidate: 259 tests, 0 failures/errors, 21 conditional skips. Packaged JAR self-test passed. Required cross-platform release verification remains open.
- [x] Validate workflow YAML locally: new default validate-all mode selects all three platform jobs while release/draft/asset-upload steps require explicit release or artifact mode. Hosted CI validation was pending at this checkpoint; final Build 27 passed all required jobs.

- [x] Windows targeted test: saved run configuration PATH resolves and runs the exact tool in a path with spaces, rejects empty/missing/relative overrides, retains explicit absolute and system default behavior; no global environment edit.
- [x] Interactive file open reads/decodes/fingerprints off the EDT using a bounded worker; 3 blocked-loader GUI regressions passed (responsiveness, FIFO, duplicate dirty tab/focus and stale switch/close handling). Internal synchronous navigation/restore contracts and EDT Swing text materialization remain.
- [x] Core staging cleanup retry and exact ownership protections verified with deterministic failure tests (11 ProjectEditSessionTest cases, zero failures/skips). Codex extension integration and native App Server protocol tests passed.
- [x] Add repeatable cross-platform paired-performance harness and parser unit tests; both manual workflows parse locally, with no publication or artifact uploads in performance mode.
- [x] Run the performance harness end to end on Windows and Debian 13 WSLg, with fresh/reused fixtures and actual 8,000-symbol comparison.
- [ ] Compare on hosted Windows/macOS/Ubuntu, separately from genuine LSP completion and native WSLg.

- [x] Clean Windows JDK-25 core build for the first integrated 1.0.4 stability candidate: 250 tests, 0 failures/errors, 21 conditional skips. Additional subsequent changes still require revalidation.
- [x] Run the reusable paired-performance harness end to end on Windows (one smoke pair, both fresh/reused and 8,000-symbol fixtures).
- [x] Add and verify a modern in-process Frame splash screen: original logo, concise status and honest completed-phase progress, no artificial delay or extra launcher JVM; visual fixture and disposal regression passed.
- [ ] Confirm packaged self-test and actual launcher startup remain isolated; measure splash overhead separately from actual startup time.

- [x] Latest focused core install under JDK 25: 58 tests, zero failures, errors or skips; includes SplashScreen, InteractiveOpen, PATH, runner callback cancellation and staging cleanup.
- [x] Add real, current Frame Editor screenshots to README (core editor only; no Codex chat or approvals), generated using a synthetic Java/Maven project in a neutral fixture directory. Java, Structure, and local completion PNGs visually checked.

### Windows baseline (three fresh isolated profiles for each size, JVM -Xmx1024m)

| Fixture | Editor construction median | Project ready median | File open median | 3,000 caret moves median | Insert/remove pair median | Median of run p95 |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| 37,200 chars | 1,308 ms | 81 ms | 355 ms | 10.48 ms | 0.93 ms | 1.69 ms |
| 372,000 chars | 1,219 ms | 60 ms | 386 ms | 8.81 ms | 4.21 ms | 6.17 ms |

These measure the existing editor constructor, explorer population, file opening and synchronous document mutations, not end-to-end visible startup or physical typing. The pure edit benchmark disables language servers; real LSP completion is a separate gate. A short JFR sample of the large fixture identifies repeated RSyntaxTextArea longest-line recalculation when removing text; do not change syntax/wrapping behaviour merely to improve this synthetic measurement. Cold/warm and all-platform comparisons remain open.

The same probe can be compiled against either shaded JAR and run with a fresh directory per trial:

```text
javac --release 25 -cp target/FrameEditor.jar -d target/probe scripts/WorkbenchPerformanceProbe.java
java -Xmx1024m -cp "target/probe;target/FrameEditor.jar" ch.framedev.ui.WorkbenchPerformanceProbe <isolated-dir> 1200
```

Use `:` instead of `;` in the classpath on Linux/macOS, and Xvfb on console-only Linux. Use the same JDK and fixed heap setting in both variants; vary the second argument to 12000 for the large fixture. No installed/user account is used.

### Paired Windows comparison (same JDK, input, settings and 1 GiB heap)

| Fixture | Variant | Construction median | Project ready | Open file | Caret movement | Edit pair median | Edit pair p95 |
| --- | --- | ---: | ---: | ---: | ---: | ---: | ---: |
| 37,200 chars | Build 25 | 1253 ms | 71 ms | 333 ms | 9.85 ms | 0.99 ms | 1.92 ms |
| 37,200 chars | Candidate | 1192 ms | 58 ms | 332 ms | 9.46 ms | 1.00 ms | 2.30 ms |
| 372,000 chars | Build 25 | 1211 ms | 57 ms | 387 ms | 8.92 ms | 4.26 ms | 5.83 ms |
| 372,000 chars | Candidate | 1219 ms | 59 ms | 384 ms | 9.81 ms | 4.33 ms | 5.85 ms |

Three alternating pairs per size, fresh isolated home per run; no assertion that noisy differences are improvements. Large-file edit median is essentially unchanged; small-file tail latency merits repeat measurements. This compares the first stability candidate, not the final 1.0.4 release. Warm profile, real completion, CPU/disk and other platforms remain open.

### Structure panel performance

JDK 25.0.5.1, Windows, fixed 1 GiB heap, 8,000 synthetic Python functions (184,000 characters); three alternating pairs, each with one warm-up and five measured runs, isolated user homes.

| Metric | Build 25 | 1.0.4 candidate |
| --- | ---: | ---: |
| Populate EDT return | 39.32 ms | 0.44 ms |
| All 8,000 symbols ready | 41.11 ms | 14.72 ms |
| Filter EDT return | 2.08 ms | 0.41 ms |
| Filter result ready | 2.16 ms | 7.27 ms |

Off-EDT lexical parsing and detached large-tree model construction make the UI available sooner. Filter result latency increased by about 5 ms as a small trade-off for responsiveness. All trials verify every expected symbol and the final filtered match. These are controlled synthetic measurements, not universal speed claims.

### Fresh / reused test profile comparison (372,000 chars, JDK 25)

Three alternating pairs; each variant runs a fresh fixture and then a second process with the same fixture. Medians:

| Profile | Variant | Constructor | Open file | Edit pair | Edit p95 | CPU time | Used heap (snapshot) | Profile disk |
| --- | --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| Fresh | Build 25 | 1222 ms | 433 ms | 4.87 ms | 6.26 ms | 6047 ms | 26.90 MiB | 41,543 bytes |
| Fresh | Candidate | 1278 ms | 472 ms | 5.02 ms | 6.07 ms | 6844 ms | 26.69 MiB | 41,543 bytes |
| Reused | Build 25 | 1240 ms | 430 ms | 5.34 ms | 6.87 ms | 6797 ms | 25.57 MiB | 41,543 bytes |
| Reused | Candidate | 1263 ms | 436 ms | 4.52 ms | 6.29 ms | 6766 ms | 27.99 MiB | 41,543 bytes |

This is fresh/reused *application profile*, not a purged OS file cache. CPU totals include the measured short editor workload; heap is a point-in-time JVM measurement (not retained heap). Candidate fresh-profile open/CPU warrants another controlled run, and warm profile edit results are promising but not a universal win. Profile footprint unchanged.

### Debian 13 WSLg comparison (console-launched, existing WSLg display, JDK 25.0.5.1)

Same synthetic probes, three alternating pairs, copied JARs on the same native Linux filesystem, fresh/reused isolated profiles. This is not a substitute for the required console-only Xvfb CI validation.

| Metric | Build 25 | 1.0.4 candidate |
| --- | ---: | ---: |
| Structure 8,000 symbols EDT return | 43.86 ms | 0.51 ms |
| Structure symbols ready | 44.59 ms | 17.77 ms |
| Filter EDT return | 1.30 ms | 0.48 ms |
| Filter result ready | 1.43 ms | 6.69 ms |
| Fresh-profile construction | 847.28 ms | 813.03 ms |
| Fresh-profile file open | 286.15 ms | 276.39 ms |
| Fresh-profile edits | 5.28 ms | 5.28 ms |
| Fresh-profile CPU time | 6440 ms | 5960 ms |
| Reused-profile construction | 802.49 ms | 775.81 ms |
| Reused-profile file open | 292.04 ms | 270.88 ms |
| Reused-profile edits | 4.32 ms | 6.50 ms |
| Isolated profile disk | 208,464 bytes | 208,464 bytes |

Structure gains reproduce on Debian; mixed reused-profile typing results require further investigation. No system packages were installed for this measurement.

## Codex follow-up and parallel UI refinement

- [ ] Review and expand the Codex extension after performance/stability verification; choose useful features based on current live and fixture behaviour. Maintain staged edit review, explicit project-boundary approvals, cancellation and fail-closed protection. Verify actual account flows only with explicit account consent. No publication until explicit approval.
- [x] Redesign the Codex chat panel and all Codex approval/selection/review dialogs to match Frame's theme (compact connection/model header, legible messages/composer and coherent modal controls). Keep exact readable requested permissions and separate explicit allow-once/deny actions; never broaden granted access or auto-apply a proposal. Verify light/dark and narrow dock layout.

- [x] Windows candidate: 18 targeted review, startup, workspace and session tests passed with no failures/errors/skips. Codex UI suite: 15 tests, no failures/errors, one conditional native runtime skip; dark/light approval cards and narrow chat layout verified. Native test required separately; no authenticated inference.

- [x] Native Codex follow-up: 15 tests, 0 failures/errors/skips, including official App Server protocol without user account or model inference. All 20 extension modules and both examples packaged successfully (one optional environmental skip each in Copilot and Lua examples).
- [x] Integrate the locally verified candidate into the main checkout; preserve the existing roadmap and user files. No release.

- [x] Fix the reproduced Windows long-path Codex launch error: retain normal managed package names, compact deeply nested Windows paths; full pinned checksum marker still required. Five managed-tool tests (one conditional skip); actual short-path app-server version and user Connect confirmed.
- [x] Add account-provided model selection and independent Ctrl+wheel / Ctrl+plus/minus / Ctrl+0 chat zoom; validate no changes to restricted thread parameters, dark/light narrow UI and preservation of rendered content. 16 Codex tests, no failures/errors/skips (native server included); authenticated model list/turn to be verified by user.

- [x] Final clean Windows JDK-25 source build after model picker, chat zoom and compact runtime fix: 260 tests, 0 failures/errors, 21 conditional skips. Packaged self-test passed, all 20 extension packages built, Codex native 16/16 with no skips. Preview acceptance was recorded; release remained gated on required platform checks at this checkpoint.

- [x] Build 26 XML server download failure diagnosed: old Eclipse Maven repository returns HTTP 403. Official Eclipse release URL serves the identical LemMinX 0.31.2 JAR with unchanged pinned SHA-256. Reproduced failing real XML test, then verified automatic download, schema completion, diagnostics and Maven modelVersion on Windows and Debian (1 test each, no failures/skips). Required GitHub rerun was pending at this checkpoint; Build 27 subsequently passed all required jobs.
- [x] Three-platform short performance comparison workflow succeeded for Build 26 source (Windows/macOS/Linux). No long-duration tests or release artifacts from this workflow.

- [x] Build 26 Windows session checkpoint failure: deterministic real Windows sharing-lock fixture reproduced AccessDeniedException during atomic replacement, causing an unnecessary emergency snapshot. Bounded retry rechecks the exact file version before every attempt; real external changes and persistent failures still preserve emergency data. Three complete SessionRecoveryTest runs (9 tests each, 0 failures/errors/skips), including the forced JVM termination restore, short lock and concurrent external edit regressions. Previous unpublished draft cleaned by workflow.

### GitHub cross-platform benchmark, Build 26 source

Three alternating paired synthetic runs per fixture. Full reports: <https://github.com/frame-dev/Frame-Editor/actions/runs/53005547098>. These are comparative measurements, not pass/fail speed promises.

| 8,000-symbol structure panel | Baseline EDT | Candidate EDT | Baseline ready | Candidate ready |
| --- | ---: | ---: | ---: | ---: |
| Windows | 79.64 ms | 0.93 ms | 81.02 ms | 27.98 ms |
| macOS | 95.18 ms | 0.72 ms | 97.57 ms | 28.64 ms |
| Ubuntu | 51.54 ms | 0.39 ms | 53.26 ms | 17.49 ms |

Filter result readiness is slower (Windows 3.55 to 7.87 ms, macOS 4.64 to 25.71 ms, Ubuntu 3.30 to 6.79 ms), while EDT responsiveness improves. Fresh 372k-character typing median: Windows 5.66 to 7.91 ms, macOS 6.86 to 7.40 ms, Ubuntu 4.46 to 5.09 ms. Reused macOS profile shows slower constructor (1736.89 to 2293.62 ms) and edit pair (7.31 to 9.41 ms); Windows and Ubuntu reused large editing improve modestly. Investigate these mixed timings in future optimization, no general speedup claim. Profile size is unchanged for like-for-like large reused fixtures on all platforms.

- [x] Build 27 final release verified: all three required platform jobs and Publish job succeeded; latest regular release, not a draft/prerelease. 27 release assets including 20 individual extension JARs, extension ZIP/index, four platform archives and SHA256SUMS.txt. <https://github.com/frame-dev/Frame-Editor/actions/runs/53009386921>
