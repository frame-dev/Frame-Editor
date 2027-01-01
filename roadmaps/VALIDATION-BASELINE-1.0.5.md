# Frame Editor 1.0.6 validation baseline

Recorded 2027-01-01 from [1.0.5 Build 31](https://github.com/frame-dev/Frame-Editor/releases/tag/v1.0.5-build.31), source commit `67a64986fdaf95e1d6801f45da4d933ab5a742aa`, [successful Actions run 53083458297](https://github.com/frame-dev/Frame-Editor/actions/runs/53083458297). Earlier failed runs are excluded.

| Platform | Core | Reusable unit | Extensions | Examples | Total | Passed | Skipped | Failed/errors | Job wall time |
| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| [macOS](https://github.com/frame-dev/Frame-Editor/actions/runs/53083458297/job/164378410319) | 332 | 37 | 78 | 0 | 447 | 433 | 14 | 0 | 17m 07s |
| [Ubuntu](https://github.com/frame-dev/Frame-Editor/actions/runs/53083458297/job/164378410327) | 332 | 37 | 78 | 8 | 455 | 442 | 13 | 0 | 16m 15s |
| [Windows](https://github.com/frame-dev/Frame-Editor/actions/runs/53083458297/job/164378410371) | 332 | 37 | 78 | 0 | 447 | 436 | 11 | 0 | 15m 20s |
| Total | 996 | 111 | 234 | 8 | 1349 | 1311 | 38 | 0 | 17m 32s workflow |

Counts are executions, not unique cases. Conditional skips are not passes. Python release/cleanup, dependency repair, native archive integrity, managed LSP, assistant dock, Windows locked-file and Linux packaged runner smoke checks are additional. All 431 reported class executions are in [validation-baseline-build31.csv](validation-baseline-build31.csv).

## Phase timings (seconds)

Approximate timestamp intervals from the job logs. Preparation includes Linux native prerequisites. Managed smoke interval includes neighboring short checks; packaging is shade start to Maven install start. Extensions includes compilation and tests, not upload.

| Platform | Pinned npm server setup | Build start to core Surefire | Core Surefire | Reusable unit Surefire | Shade + native package | Managed LSP interval | Extensions |
| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| macOS | 10.2 | 10.7 | 784.4 | 9.0 | 39.3 | 30.6 | 72.4 |
| Ubuntu | 10.0 | 47.9 | 624.6 | 12.6 | 41.2 | 28.1 | 64.1 |
| Windows | 26.3 | 28.0 | 552.7 | 10.1 | 22.1 | 167.4 | 52.3 |

## Initial investigation

| Core test class | macOS (s) | Ubuntu (s) | Windows (s) |
| --- | ---: | ---: | ---: |
| ProjectReloadTest | 87.65 | 76.36 | 56.85 |
| EditorTest | 63.06 | 61.30 | 39.31 |
| LanguageServersTest | 54.45 | 54.35 | 44.97 |
| TestExplorerGuiTest | 32.96 | 30.08 | 23.04 |
| DebuggerTest | 22.51 | 20.49 | 15.69 |

macOS is the critical path (784.4s core Surefire). ProjectReloadTest is the longest class on all platforms. It includes real Maven/Gradle/JDT reload and unsaved-buffer coverage, plus a descriptor test with native paths and executable behavior. Keep these; measure methods separately before changing scheduling. The Windows managed LSP interval also merits investigation. The default tests use isolated forks; 37 unit cases already run in shared JVMs via the reviewed 11-class allowlist. Retain Build 28–30 regressions for CLI discovery, clean provisioning, path aliases, native focus and window geometry. No long-duration tests.

This is a baseline, not a speedup claim. Compare equivalent workloads on comparable runners and cache conditions.


## Windows local method timing (2027-01-01)

JDK 25.0.5.1, Gradle 9.2.1, unique test-home and build directory, full unchanged ProjectReloadTest. All 5 cases passed, zero skips/errors. Test class 97.02s; clean compile plus tests 1m51s.

| Method | Seconds |
| --- | ---: |
| actualExplorerAndEditorMenusPreserveDirtyBuffersAndUseSelectedBuildRoot | 6.616 |
| selectsNestedDescriptorAndNormalWrapperTasks | 0.025 |
| realGradleResolverOnlyChecksSelectedModuleAndFailsForUnresolvedDependency | 15.290 |
| actualGradleSavedDependencyReloadUpdatesJdtCompletion | 55.555 |
| actualMavenSavedDependencyReloadUpdatesJdtCompletion | 19.147 |

The real Gradle/JDT fixture dominates; moving the 25ms descriptor test alone would not meaningfully reduce release wall time. Compare new measurements locally with this workload, not directly with different hosted runner hardware. Keep real dependency completion, selected module failure, and untouched dirty buffer assertions.

Repeat with phase instrumentation only, same JDK/Gradle, new test-home and output directory: 5/5 passed; 58.49s class, 1m18s Maven. Gradle resolver good 6.191s, bad 6.061s. Gradle/JDT initial project ready 18.560s, explicit reload 2.475s, newly indexed completion 7.398s; Maven initial 7.549s, reload 3.090s, indexing 0.949s. Dirty-buffer verification was 0.001s each. New phase labels contain only fixed fixture/phase names and elapsed time. Second-run Gradle/JDT method 29.147s vs 55.555s previously; Maven 12.721s vs 19.147s. No behavior/scheduling changes explain the difference. Warm caches, daemon and host workload may contribute; do not claim a performance gain. Cold/warm conditions need comparable measurements.
