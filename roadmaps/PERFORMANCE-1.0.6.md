# Frame Editor 1.0.6 editor performance baseline

Section 2.1, initial checkpoint; not a release result. Compare the actual published 1.0.5 Build 31 package with the current candidate on the same host and JVM. The candidate still uses version/build metadata 1.0.5/31 for validation only; no new release.

## Native Apple Silicon local comparison, 2027-01-01

- The published macOS ZIP matched `SHA256SUMS.txt`; extracted baseline JAR SHA-256 `f05f6a19086204a0db8ee14176471c0386c7b3591396f459de06b659c33b811d`.
- Candidate built from `45d6c12` with `mvn -B -DskipTests -Dframe.build.number=31 package` for measurement only, SHA-256 `2556c04c4b6bc39ce076f7bb00dd27dc65f386176ffb482ff350879eb342803c`. All 621 `ch/framedev` class files have exactly matching names and identical bytes between JARs. Do not attribute timing noise to application changes that do not exist.
- Same bundled JDK25, 1 GiB JVM heap, native Swing peer without foreground window, synthetic projects only. Three alternating-order pairs, new JVM for each probe. The workbench repeats a 1,200-line multiplier (37,200 chars) and 12,000 multiplier (372,000 chars) with fresh and reused fixture profiles; language servers, session restore and accounts disabled. Index/search uses 1,500 synthetic files and expected 300 hits. Outline uses 8,000 symbols. No OS cache purge and no long-duration soak. Each process was measured with macOS `/usr/bin/time -l` maximum resident bytes, converted to MiB. All 36 JVM executions passed their correctness checks. Raw numeric measurements: [CSV](editor-performance-1.0.6-macos.csv). Compare medians, not isolated samples.

| Workload | Baseline startup / open (ms) | Candidate startup / open (ms) | Baseline typing median / P95 (ms) | Candidate typing median / P95 (ms) | Baseline / candidate peak RSS (MiB) |
|---|---:|---:|---:|---:|---:|
| 37,200, fresh | 864.47 / 86.04 | 856.13 / 86.18 | 0.73 / 1.32 | 0.74 / 1.17 | 272.16 / 265.62 |
| 37,200, reused | 849.90 / 86.25 | 846.37 / 84.83 | 0.70 / 1.22 | 0.76 / 1.16 | 253.28 / 272.11 |
| 372,000, fresh | 842.17 / 149.80 | 845.19 / 150.23 | 5.06 / 6.49 | 4.63 / 6.32 | 284.23 / 274.95 |
| 372,000, reused | 845.47 / 146.35 | 851.66 / 154.71 | 4.66 / 7.16 | 5.05 / 6.51 | 282.20 / 277.08 |

| Workload | Baseline median | Candidate median |
|---|---:|---:|
| Index 1,500 files | 6.81 ms | 6.38 ms |
| Search 300 hits | 31.70 ms | 32.55 ms |
| 8,000-symbol outline ready | 16.09 ms | 16.07 ms |

Heap samples are live allocation snapshots, not retained-heap measurements; RSS is peak per process, not a leak claim. This establishes reproducibility/noise and the higher cost of large-file typing. It does not establish a performance improvement. Actual first-visible paint, real completion/owned-process measurements and native Windows/Linux comparisons remain outstanding. The first native benchmark workflow [53189351681](https://github.com/frame-dev/Frame-Editor/actions/runs/53189351681) failed before measurement on all three runners due to a literal escaped Bash array expansion (exit 127). Corrected in `5ad1be55`; all three jobs in [53192641425](https://github.com/frame-dev/Frame-Editor/actions/runs/53192641425) succeeded. No release or artifacts were published.


## Hosted native comparisons, 2027-01-01

All three native runners completed 36 probe JVMs each (108 total), with identical workload and JDK within each runner, and package checksum verification. These are medians of three alternating pairs per workload. Synthetic GUI peers, not physical first-visible rendering; live completion, process ownership and native peak RSS remain open. The candidate has no production-source optimization at this point. Variation is measurement noise, not evidence of a speedup.

### Windows

- **outline, 8000, fresh, baseline** (3 runs): chars=184000.0, filter_edt_median_ms=0.39, filter_ready_median_ms=8.76, populate_edt_median_ms=0.67, populate_ready_median_ms=26.72, symbols=8000.0
- **outline, 8000, fresh, candidate** (3 runs): chars=184000.0, filter_edt_median_ms=0.44, filter_ready_median_ms=8.49, populate_edt_median_ms=0.68, populate_ready_median_ms=21.28, symbols=8000.0
- **project-files, 1500, same-process-median, baseline** (3 runs): bytes=1534875.0, files=1500.0, hits=300.0, index_median_ms=7.0, literal_search_median_ms=90.39, top100_median_ms=5.69
- **project-files, 1500, same-process-median, candidate** (3 runs): bytes=1534875.0, files=1500.0, hits=300.0, index_median_ms=7.25, literal_search_median_ms=79.86, top100_median_ms=5.83
- **workbench, 1200, fresh, baseline** (3 runs): caret_3000_median_ms=18.4, chars=37200.0, heap_max_mib=1024.0, heap_used_mib=25.64, isolated_home_bytes=42990.0, open_ms=290.34, process_cpu_ms=5390.63, project_ready_ms=66.55, startup_ms=1350.32, typing_pair_median_ms=1.66, typing_pair_p95_ms=2.43
- **workbench, 1200, fresh, candidate** (3 runs): caret_3000_median_ms=15.78, chars=37200.0, heap_max_mib=1024.0, heap_used_mib=26.09, isolated_home_bytes=42990.0, open_ms=293.55, process_cpu_ms=5484.38, project_ready_ms=68.0, startup_ms=1329.63, typing_pair_median_ms=1.6, typing_pair_p95_ms=2.56
- **workbench, 1200, reused, baseline** (3 runs): caret_3000_median_ms=14.47, chars=37200.0, heap_max_mib=1024.0, heap_used_mib=26.14, isolated_home_bytes=42990.0, open_ms=279.97, process_cpu_ms=5609.38, project_ready_ms=74.92, startup_ms=1373.01, typing_pair_median_ms=1.34, typing_pair_p95_ms=2.74
- **workbench, 1200, reused, candidate** (3 runs): caret_3000_median_ms=13.78, chars=37200.0, heap_max_mib=1024.0, heap_used_mib=26.87, isolated_home_bytes=42990.0, open_ms=274.53, process_cpu_ms=5703.13, project_ready_ms=71.5, startup_ms=1386.43, typing_pair_median_ms=1.61, typing_pair_p95_ms=2.62
- **workbench, 12000, fresh, baseline** (3 runs): caret_3000_median_ms=16.39, chars=372000.0, heap_max_mib=1024.0, heap_used_mib=30.45, isolated_home_bytes=42990.0, open_ms=411.32, process_cpu_ms=6390.63, project_ready_ms=68.41, startup_ms=1341.93, typing_pair_median_ms=5.67, typing_pair_p95_ms=13.04
- **workbench, 12000, fresh, candidate** (3 runs): caret_3000_median_ms=23.5, chars=372000.0, heap_max_mib=1024.0, heap_used_mib=29.16, isolated_home_bytes=42990.0, open_ms=426.69, process_cpu_ms=6500.0, project_ready_ms=66.44, startup_ms=1300.3, typing_pair_median_ms=5.96, typing_pair_p95_ms=11.47
- **workbench, 12000, reused, baseline** (3 runs): caret_3000_median_ms=24.9, chars=372000.0, heap_max_mib=1024.0, heap_used_mib=29.07, isolated_home_bytes=42990.0, open_ms=403.38, process_cpu_ms=6890.63, project_ready_ms=73.03, startup_ms=1458.63, typing_pair_median_ms=8.91, typing_pair_p95_ms=11.14
- **workbench, 12000, reused, candidate** (3 runs): caret_3000_median_ms=22.78, chars=372000.0, heap_max_mib=1024.0, heap_used_mib=29.07, isolated_home_bytes=42990.0, open_ms=427.1, process_cpu_ms=6640.63, project_ready_ms=73.16, startup_ms=1401.55, typing_pair_median_ms=5.63, typing_pair_p95_ms=10.58

### macOS

- **outline, 8000, fresh, baseline** (3 runs): chars=184000.0, filter_edt_median_ms=0.31, filter_ready_median_ms=22.5, populate_edt_median_ms=0.68, populate_ready_median_ms=32.34, symbols=8000.0
- **outline, 8000, fresh, candidate** (3 runs): chars=184000.0, filter_edt_median_ms=0.55, filter_ready_median_ms=18.37, populate_edt_median_ms=0.62, populate_ready_median_ms=31.65, symbols=8000.0
- **project-files, 1500, same-process-median, baseline** (3 runs): bytes=1534875.0, files=1500.0, hits=300.0, index_median_ms=8.45, literal_search_median_ms=44.48, top100_median_ms=9.1
- **project-files, 1500, same-process-median, candidate** (3 runs): bytes=1534875.0, files=1500.0, hits=300.0, index_median_ms=8.0, literal_search_median_ms=38.94, top100_median_ms=6.45
- **workbench, 1200, fresh, baseline** (3 runs): caret_3000_median_ms=23.07, chars=37200.0, heap_max_mib=1024.0, heap_used_mib=26.24, isolated_home_bytes=42051.0, open_ms=172.39, process_cpu_ms=3680.78, project_ready_ms=75.57, startup_ms=1790.52, typing_pair_median_ms=1.22, typing_pair_p95_ms=2.94
- **workbench, 1200, fresh, candidate** (3 runs): caret_3000_median_ms=25.23, chars=37200.0, heap_max_mib=1024.0, heap_used_mib=26.05, isolated_home_bytes=42051.0, open_ms=149.65, process_cpu_ms=3798.49, project_ready_ms=55.83, startup_ms=1759.97, typing_pair_median_ms=0.99, typing_pair_p95_ms=3.04
- **workbench, 1200, reused, baseline** (3 runs): caret_3000_median_ms=16.72, chars=37200.0, heap_max_mib=1024.0, heap_used_mib=24.46, isolated_home_bytes=42355.0, open_ms=130.59, process_cpu_ms=3264.54, project_ready_ms=56.6, startup_ms=1724.58, typing_pair_median_ms=0.97, typing_pair_p95_ms=3.01
- **workbench, 1200, reused, candidate** (3 runs): caret_3000_median_ms=13.55, chars=37200.0, heap_max_mib=1024.0, heap_used_mib=24.23, isolated_home_bytes=42355.0, open_ms=168.44, process_cpu_ms=3520.4, project_ready_ms=46.06, startup_ms=1621.47, typing_pair_median_ms=1.05, typing_pair_p95_ms=2.16
- **workbench, 12000, fresh, baseline** (3 runs): caret_3000_median_ms=33.44, chars=372000.0, heap_max_mib=1024.0, heap_used_mib=31.01, isolated_home_bytes=42355.0, open_ms=318.38, process_cpu_ms=5437.19, project_ready_ms=63.25, startup_ms=2201.86, typing_pair_median_ms=9.06, typing_pair_p95_ms=14.76
- **workbench, 12000, fresh, candidate** (3 runs): caret_3000_median_ms=18.89, chars=372000.0, heap_max_mib=1024.0, heap_used_mib=29.91, isolated_home_bytes=42355.0, open_ms=309.38, process_cpu_ms=4581.6, project_ready_ms=64.92, startup_ms=1828.73, typing_pair_median_ms=5.99, typing_pair_p95_ms=12.99
- **workbench, 12000, reused, baseline** (3 runs): caret_3000_median_ms=18.95, chars=372000.0, heap_max_mib=1024.0, heap_used_mib=30.94, isolated_home_bytes=42355.0, open_ms=209.8, process_cpu_ms=3895.54, project_ready_ms=59.61, startup_ms=1582.82, typing_pair_median_ms=6.55, typing_pair_p95_ms=11.92
- **workbench, 12000, reused, candidate** (3 runs): caret_3000_median_ms=25.99, chars=372000.0, heap_max_mib=1024.0, heap_used_mib=31.03, isolated_home_bytes=42355.0, open_ms=306.78, process_cpu_ms=4344.12, project_ready_ms=70.04, startup_ms=1936.63, typing_pair_median_ms=8.37, typing_pair_p95_ms=14.33

### Ubuntu

- **outline, 8000, fresh, baseline** (3 runs): chars=184000.0, filter_edt_median_ms=0.23, filter_ready_median_ms=6.21, populate_edt_median_ms=0.3, populate_ready_median_ms=22.14, symbols=8000.0
- **outline, 8000, fresh, candidate** (3 runs): chars=184000.0, filter_edt_median_ms=0.24, filter_ready_median_ms=6.37, populate_edt_median_ms=0.3, populate_ready_median_ms=15.38, symbols=8000.0
- **project-files, 1500, same-process-median, baseline** (3 runs): bytes=1534875.0, files=1500.0, hits=300.0, index_median_ms=5.66, literal_search_median_ms=16.68, top100_median_ms=3.26
- **project-files, 1500, same-process-median, candidate** (3 runs): bytes=1534875.0, files=1500.0, hits=300.0, index_median_ms=5.49, literal_search_median_ms=16.42, top100_median_ms=3.14
- **workbench, 1200, fresh, baseline** (3 runs): caret_3000_median_ms=10.05, chars=37200.0, heap_max_mib=1024.0, heap_used_mib=25.22, isolated_home_bytes=55803.0, open_ms=112.04, process_cpu_ms=2750.0, project_ready_ms=31.74, startup_ms=651.71, typing_pair_median_ms=0.7, typing_pair_p95_ms=1.22
- **workbench, 1200, fresh, candidate** (3 runs): caret_3000_median_ms=12.06, chars=37200.0, heap_max_mib=1024.0, heap_used_mib=24.66, isolated_home_bytes=55803.0, open_ms=106.25, process_cpu_ms=2770.0, project_ready_ms=30.63, startup_ms=644.27, typing_pair_median_ms=0.75, typing_pair_p95_ms=1.51
- **workbench, 1200, reused, baseline** (3 runs): caret_3000_median_ms=7.1, chars=37200.0, heap_max_mib=1024.0, heap_used_mib=27.03, isolated_home_bytes=56105.0, open_ms=101.31, process_cpu_ms=2740.0, project_ready_ms=27.84, startup_ms=652.55, typing_pair_median_ms=0.77, typing_pair_p95_ms=1.51
- **workbench, 1200, reused, candidate** (3 runs): caret_3000_median_ms=9.97, chars=37200.0, heap_max_mib=1024.0, heap_used_mib=27.82, isolated_home_bytes=56105.0, open_ms=98.11, process_cpu_ms=2710.0, project_ready_ms=27.24, startup_ms=658.59, typing_pair_median_ms=0.73, typing_pair_p95_ms=1.25
- **workbench, 12000, fresh, baseline** (3 runs): caret_3000_median_ms=12.45, chars=372000.0, heap_max_mib=1024.0, heap_used_mib=32.33, isolated_home_bytes=56105.0, open_ms=167.24, process_cpu_ms=3370.0, project_ready_ms=29.89, startup_ms=660.95, typing_pair_median_ms=4.04, typing_pair_p95_ms=6.53
- **workbench, 12000, fresh, candidate** (3 runs): caret_3000_median_ms=10.65, chars=372000.0, heap_max_mib=1024.0, heap_used_mib=22.07, isolated_home_bytes=56105.0, open_ms=162.33, process_cpu_ms=3110.0, project_ready_ms=28.11, startup_ms=652.74, typing_pair_median_ms=3.26, typing_pair_p95_ms=5.84
- **workbench, 12000, reused, baseline** (3 runs): caret_3000_median_ms=8.2, chars=372000.0, heap_max_mib=1024.0, heap_used_mib=30.62, isolated_home_bytes=56105.0, open_ms=163.3, process_cpu_ms=3170.0, project_ready_ms=27.73, startup_ms=653.19, typing_pair_median_ms=3.15, typing_pair_p95_ms=4.82
- **workbench, 12000, reused, candidate** (3 runs): caret_3000_median_ms=11.47, chars=372000.0, heap_max_mib=1024.0, heap_used_mib=29.84, isolated_home_bytes=56105.0, open_ms=170.76, process_cpu_ms=3300.0, project_ready_ms=26.89, startup_ms=690.42, typing_pair_median_ms=4.54, typing_pair_p95_ms=7.18

## Native Mac live first-view and completion, 2027-01-01

Three alternating pairs with the same verified Build31 and byte-identical candidate JAR, bundled JDK25, fresh and reused isolated profiles for first view, fresh extracted verified bundled JDT LS 1.64.0 for completion. 18 JVMs; 72 successful warm completion requests plus six first-use checks. All observed owned child processes exited. 200 ms sampled editor RSS excludes language-server RSS; not a true OS peak. Native Swing paint includes the complete visible document view, not physical display scanout. Timing differences are baseline noise; no source optimization yet. [Raw data](editor-live-performance-1.0.6-macos.json). Hosted native follow-up [53198890484](https://github.com/frame-dev/Frame-Editor/actions/runs/53198890484).

- **completion, fresh, baseline** (3 runs): attempts=1.0, editor_heap_used_mib=45.5, first_completion_ms=2801.13, owned_children=5.0, provision_ms=717.96, remaining=0.0, sampled_editor_peak_rss_mib=178.42, shutdown_ms=1.25, warm_median_ms=13.04, warm_p95_ms=95.12, warm_verified=12.0
- **completion, fresh, candidate** (3 runs): attempts=1.0, editor_heap_used_mib=45.5, first_completion_ms=2771.38, owned_children=5.0, provision_ms=711.37, remaining=0.0, sampled_editor_peak_rss_mib=180.0, shutdown_ms=1.48, warm_median_ms=12.43, warm_p95_ms=110.97, warm_verified=12.0
- **first-view, fresh, baseline** (3 runs): chars=37200.0, first_document_paint_ms=1266.81, sampled_editor_peak_rss_mib=250.11
- **first-view, fresh, candidate** (3 runs): chars=37200.0, first_document_paint_ms=1241.5, sampled_editor_peak_rss_mib=248.05
- **first-view, reused, baseline** (3 runs): chars=37200.0, first_document_paint_ms=1220.67, sampled_editor_peak_rss_mib=259.89
- **first-view, reused, candidate** (3 runs): chars=37200.0, first_document_paint_ms=1215.02, sampled_editor_peak_rss_mib=257.62

Hosted live run 53198890484: first four native paint probes passed on Windows, macOS and Ubuntu; baseline JDT completion failed on all three. The probes were mistakenly generated under the repository checkout. LanguageServers.javaWorkspace walks ancestor directories and selected the checkout's pom.xml instead of the generated unmanaged workspace. Local negative reproduction now rejects that exact nested layout before starting a server; an equivalent isolated external fixture passed with 12 expected warm completions and zero remaining observed child processes. Corrected hosted output to RUNNER_TEMP; added explicit workspace-root guard. No application source or correctness assertion was weakened. Rerun required before closure of 2.1.


## Hosted native live first-view and completion, 2027-01-01

Corrected run [53201912850](https://github.com/frame-dev/Frame-Editor/actions/runs/53201912850) succeeded on Windows, macOS and Ubuntu. 54 JVMs (18 per OS) across three alternating pairs per OS: 216 verified warm JDT completion requests plus 18 verified first-use requests; every observed owned child exited (zero remaining in every completion probe). Each first-view case painted the complete visible document; fresh/reused isolated profiles. The RSS metric is sampled every 200 ms for the editor process, not an OS-reported peak and excludes child/server RSS. Synthetic fixtures, no real profiles or accounts. No physical display scanout claim. Raw observations in [hosted live JSON](editor-live-performance-1.0.6-hosted.json). No application source optimization or release occurred; these are baselines for subsequent work.

### Ubuntu

- **completion, fresh, baseline** (3 runs): attempts=1.0, editor_heap_used_mib=17.96, first_completion_ms=4047.31, owned_children=1.0, provision_ms=733.21, remaining=0.0, sampled_editor_peak_rss_mib=107.19, shutdown_ms=1.65, warm_median_ms=25.62, warm_p95_ms=243.95, warm_verified=12.0
- **completion, fresh, candidate** (3 runs): attempts=1.0, editor_heap_used_mib=18.02, first_completion_ms=3933.12, owned_children=1.0, provision_ms=732.31, remaining=0.0, sampled_editor_peak_rss_mib=107.55, shutdown_ms=2.03, warm_median_ms=31.02, warm_p95_ms=177.37, warm_verified=12.0
- **first-view, fresh, baseline** (3 runs): chars=37200.0, first_document_paint_ms=1208.16, sampled_editor_peak_rss_mib=161.26
- **first-view, fresh, candidate** (3 runs): chars=37200.0, first_document_paint_ms=1251.06, sampled_editor_peak_rss_mib=157.49
- **first-view, reused, baseline** (3 runs): chars=37200.0, first_document_paint_ms=1227.42, sampled_editor_peak_rss_mib=166.87
- **first-view, reused, candidate** (3 runs): chars=37200.0, first_document_paint_ms=1254.32, sampled_editor_peak_rss_mib=165.91

### Windows

- **completion, fresh, baseline** (3 runs): attempts=1.0, editor_heap_used_mib=20.48, first_completion_ms=6974.55, owned_children=37.0, provision_ms=1056.85, remaining=0.0, sampled_editor_peak_rss_mib=95.66, shutdown_ms=2.76, warm_median_ms=21.9, warm_p95_ms=393.52, warm_verified=12.0
- **completion, fresh, candidate** (3 runs): attempts=1.0, editor_heap_used_mib=19.92, first_completion_ms=6978.43, owned_children=39.0, provision_ms=1069.18, remaining=0.0, sampled_editor_peak_rss_mib=95.56, shutdown_ms=2.17, warm_median_ms=20.01, warm_p95_ms=258.97, warm_verified=12.0
- **first-view, fresh, baseline** (3 runs): chars=37200.0, first_document_paint_ms=1802.46, sampled_editor_peak_rss_mib=165.58
- **first-view, fresh, candidate** (3 runs): chars=37200.0, first_document_paint_ms=1811.72, sampled_editor_peak_rss_mib=157.52
- **first-view, reused, baseline** (3 runs): chars=37200.0, first_document_paint_ms=1891.0, sampled_editor_peak_rss_mib=165.03
- **first-view, reused, candidate** (3 runs): chars=37200.0, first_document_paint_ms=1890.67, sampled_editor_peak_rss_mib=162.73

### macOS

- **completion, fresh, baseline** (3 runs): attempts=1.0, editor_heap_used_mib=16.88, first_completion_ms=2736.48, owned_children=1.0, provision_ms=682.45, remaining=0.0, sampled_editor_peak_rss_mib=163.67, shutdown_ms=1.25, warm_median_ms=8.98, warm_p95_ms=100.94, warm_verified=12.0
- **completion, fresh, candidate** (3 runs): attempts=1.0, editor_heap_used_mib=18.06, first_completion_ms=2553.53, owned_children=1.0, provision_ms=628.05, remaining=0.0, sampled_editor_peak_rss_mib=163.58, shutdown_ms=1.26, warm_median_ms=9.07, warm_p95_ms=105.63, warm_verified=12.0
- **first-view, fresh, baseline** (3 runs): chars=37200.0, first_document_paint_ms=1287.94, sampled_editor_peak_rss_mib=261.2
- **first-view, fresh, candidate** (3 runs): chars=37200.0, first_document_paint_ms=1228.1, sampled_editor_peak_rss_mib=260.89
- **first-view, reused, baseline** (3 runs): chars=37200.0, first_document_paint_ms=1201.15, sampled_editor_peak_rss_mib=264.39
- **first-view, reused, candidate** (3 runs): chars=37200.0, first_document_paint_ms=1247.3, sampled_editor_peak_rss_mib=260.11

## 2.2 Startup and large-file profiling (macOS, 2027-01-01)

Two short native Java Flight Recorder passes on the same unchanged candidate JAR using the installed full JDK27 (the packaged JDK25 does not include JFR). Each pass uses three independent synthetic fixtures, no visible foreground window, and verifies buffer and disk contents. Reproduce with `python3 scripts/profile_editor.py --jar /path/to/FrameEditor.jar --java-home /path/to/full-jdk --output /path/outside/checkout`. The script rejects missing EDT samples, stores recordings locally and emits numeric summaries. [Recorded sample summaries and experiment observations](editor-profile-1.0.6-macos.json). Samples are inclusive stacks, not additive percentages or exact CPU durations.

- Startup: native font initialization dominates some EDT samples (first pass: 16/51 in Debugger's initial `BufferedConsole.reset`, many in native font loading). Moving the initial hidden-console hint until panel access was investigated with an external compiled class overlay only. On the bundled JDK25, six fresh alternating pairs (12 JVMs) gave median constructor times of 832.39 ms unchanged and 833.44 ms with deferral. No repeatable startup improvement; discarded the experiment. Actual console readiness, theme, and debugger behavior remain unchanged.
- Large document: 372,000 characters; two JFR probes measured edit-pair medians of 4.85 and 4.84 ms vs 0.78 and 0.75 ms in the 37,200-character workload. First pass: 17/57 EDT samples included RSyntaxTextArea `SyntaxView.calculateLongestLine` (width recalculation, not Frame's own syntax/folding work).
- Dedicated 24,001-line (360,073 characters) longest-line experiment: 4.17/4.18 ms median on the longest line vs 0.20/0.21 ms on a shorter line, both with identical restored content. JFR repeatedly attributes the cost to the dependency's width calculation and tokenization. The dependency's width/cache internals are private; bypassing them by skipping syntax or using stale widths would risk horizontal scrolling, caret mapping, painting and folding. No such modification made. Treat a compatible upstream optimization as a later independently measured option; do not represent this as a speedup.
- Correctness checks passed in all six profile probes and all twelve comparison JVMs; profile summary tests 2/2. No product changes in this checkpoint. Continue measured work on app-owned indexing and cancellation in 2.3; complete release validation stays mandatory.

## 2.3 Bounded lexical outline reuse (macOS, 2027-01-01; platform validation pending)

Switching among unchanged tabs previously re-parsed the same lexical outline every time. The new EDT-owned LRU stores only exact language/text-prefix keys and immutable local symbols: four entries maximum, 512 Ki UTF-16 code units total, and 12,000 symbols total. It does not retain tab objects, server results or persistent source data. Dirty or language-changed text cannot hit stale entries, including edits without a revision increment. Cancellation/generation checks remain active; close/hide, project/profile transitions and disposal discard the cached entries and displayed document. Background edits to another tab no longer trigger a parse of the active tab. LSP symbol queries remain live.

Same Mac bundled JDK25, unchanged baseline JAR plus candidate compiled-class overlay, three alternating independent pairs. `scripts/OutlineReusePerformanceProbe.java` verifies the current symbol and absence of the previous tab's symbol on every switch. Two 4,000-symbol fixtures, 14 switches (12 measured after initial two). Exact parser calls: 14 baseline versus 2 candidate each run; median of per-run ready-time medians 6.61 ms versus 1.80 ms (72.8% reduction for this specific workload). 1 ms polling affects ready-time precision; no universal editor speedup claim. [Raw observations](outline-reuse-1.0.6-macos.json).

Local native focused Maven verification: 26 passed, 0 failed/errors/skipped across OutlinePerformanceTest (6), OutlineCancellationTest (1), WorkspaceNavigationGuiTest (2), ExtensionProfilesTest (10), LanguageServerLifecycleTest (1), WorkspaceWatcherTest (6). Eight real fixture-server starts, zero remaining processes; five repeated monitor leases returned to the original monitor count. Tests exercise exact cache hits, changed content/language, entry and symbol budget eviction, cache clearing, large-document cancellation and actual native watch events. Native full validation still pending; item remains open.

### 2.3 Native validation complete, 2027-01-01

[Validation-only run 53204655126](https://github.com/frame-dev/Frame-Editor/actions/runs/53204655126), source dcdbff0: all three native package jobs succeeded; prepare, publish and failed-release cleanup jobs skipped. Exact class-level comparison with 53179288523:

| Platform | Cases before | Cases after | Passed | Conditional skips | Failures/errors |
|---|---:|---:|---:|---:|---:|
| Windows | 447 | 451 | 440 | 11 | 0 |
| macOS | 447 | 451 | 437 | 14 | 0 |
| Ubuntu | 455 | 459 | 446 | 13 | 0 |
| Total | 1349 | 1361 | 1323 | 38 | 0 |

Only count differences: OutlinePerformanceTest 3→6 and WorkspaceWatcherTest 5→6 on each OS. All other per-class counts, errors and skips unchanged (143 classes on Windows/macOS, 145 on Ubuntu). LanguageServerLifecycleTest reported eight starts and zero remaining live children separately on each OS. Native package and extension checks succeeded. No new release. Item 2.3 complete.

## 2.4 Completion filtering and editor responsiveness (macOS and native matrix, 2027-01-01)

Structured-language completion options can carry explicit LSP ranges spanning e.g. a hyphenated or quoted identifier. For nonmatching generic prefixes, the prior provider rescanned the complete prefix of the document twice per candidate on the EDT. A request-local lazy UTF-16 line index reuses offsets from the exact existing response snapshot, builds only up to requested lines, caches the last newline lookup, and is discarded after filtering. Direct label matches do not allocate an index. Existing item relevance, sorting, result limit, original edit ranges, epoch/caret/text invalidation and cancellation remain intact; malformed position overflow is rejected rather than wrapping. No suggestion, syntax, diagnostic or folding functionality was disabled.

Three alternating same-Mac pairs on bundled JDK25, identical generated fixtures and 1,500 supplied structured completion items (1,200 eligible, 300 unrelated; 300 selected under the existing limit). Every measurement verifies the exact set of 300 selected labels. Baseline JAR vs compiled candidate overlay; no live API or accounts. Medians of per-run medians/P95 (ms):

| Workload | Baseline median / P95 | Candidate median / P95 |
|---|---:|---:|
| 50 lines, 662 characters | 1.90 / 2.24 | 0.86 / 1.08 |
| 10,000 lines, 130,012 characters | 231.23 / 232.19 | 0.96 / 1.19 |
| 50-line completion while indexing 1,501 files | 1.96 / 2.49 | 0.75 / 1.49 |
| 10,000-line completion while indexing 5,001 files | 242.37 / 245.90 | 1.04 / 2.13 |

The index-concurrent measurements are part of a 24-JVM three-pair overlay comparison containing 30 measured edit pairs and 30 scroll events per JVM. All source and disk snapshots were restored exactly, the worker verified complete file inventory, every measured concurrent event overlapped the index worker, and every worker terminated. Event queue to completed Swing viewport image paint, not physical scanout or keyboard/device latency. Ordinary and large projects: medians of run medians/P95 (ms):

| Workload | Baseline edit / P95 | Candidate edit / P95 | Baseline scroll / P95 | Candidate scroll / P95 |
|---|---:|---:|---:|---:|
| 1,200 repetitions, idle | 1.47 / 9.38 | 1.56 / 8.65 | 4.38 / 13.55 | 4.03 / 13.09 |
| 1,200 repetitions, indexing | 1.91 / 8.74 | 1.85 / 10.07 | 10.09 / 14.16 | 7.32 / 14.18 |
| 12,000 repetitions, idle | 1.63 / 9.53 | 1.57 / 8.44 | 3.82 / 12.12 | 4.26 / 12.27 |
| 12,000 repetitions, indexing | 1.71 / 9.37 | 1.75 / 9.46 | 7.80 / 14.02 | 10.13 / 15.53 |

Mixed timing/runner variance; an overlapping native test compile affected early second-pair load. The isolated final packaged comparison (additional eight JVMs, after final last-line-index cache and regression changes) confirmed large concurrent completion 243.27→1.40 ms, P95 248.82→2.42 ms, ordinary concurrent 2.02→0.82 ms. Large concurrent scroll was again slower in that one pair (5.13→10.42 ms); no change to scrolling code and no proven general scroll or typing acceleration. Do not present these as whole-editor speedups. [Raw local observations, including all three experiments and final JAR hashes](editor-responsiveness-1.0.6-macos.json).

Focused native Mac package: 16 tests passed, zero failures/errors/skips (LspEditsTest 4, CompletionPresentationTest 5, WorkspaceNavigationGuiTest 3, LanguageServerRecoveryTest 4). New regression explicitly verifies quoted/hyphenated range selection and malformed positions, server snapshot rejection at unchanged caret, UTF-16 equivalence incl. CRLF/astral characters, and actual wire cancellation of obsolete completion during ongoing real generated-project indexing; fresh result arrives, canceled response stays absent, owned fixture child and index worker stop. New native three-platform focused workflow runs these tests and one paired responsiveness comparison per OS, not a release. Item 2.4 stays open until that matrix passes.

### 2.4 First hosted responsiveness run, 2027-01-01

[53208551085](https://github.com/frame-dev/Frame-Editor/actions/runs/53208551085): Windows and Ubuntu each passed all 16 focused tests and eight probe JVMs; 300 exact completion labels in each of four indexing cases per OS; completed the verified generated index and released workers. Hosted quick check 53208550895 passed all 15 cases. [Raw measurements](editor-responsiveness-1.0.6-hosted-first.json). A single paired observation on each runner, not a universal speedup claim.

#### Ubuntu

- **1200, idle, baseline** (1 runs): edit_paint_median_ms=1.49, edit_paint_p95_ms=2.43, scroll_paint_median_ms=2.58, scroll_paint_p95_ms=5.24
- **1200, idle, candidate** (1 runs): edit_paint_median_ms=1.63, edit_paint_p95_ms=2.73, scroll_paint_median_ms=2.7, scroll_paint_p95_ms=4.97
- **1200, index, baseline** (1 runs): edit_paint_median_ms=1.81, edit_paint_p95_ms=3.54, scroll_paint_median_ms=6.06, scroll_paint_p95_ms=10.02, completion_median_ms=2.41, completion_p95_ms=2.79
- **1200, index, candidate** (1 runs): edit_paint_median_ms=2.77, edit_paint_p95_ms=3.32, scroll_paint_median_ms=5.88, scroll_paint_p95_ms=12.56, completion_median_ms=1.93, completion_p95_ms=2.21
- **12000, idle, baseline** (1 runs): edit_paint_median_ms=1.64, edit_paint_p95_ms=2.07, scroll_paint_median_ms=2.62, scroll_paint_p95_ms=5.03
- **12000, idle, candidate** (1 runs): edit_paint_median_ms=1.7, edit_paint_p95_ms=3.3, scroll_paint_median_ms=2.97, scroll_paint_p95_ms=4.86
- **12000, index, baseline** (1 runs): edit_paint_median_ms=2.43, edit_paint_p95_ms=5.32, scroll_paint_median_ms=4.7, scroll_paint_p95_ms=11.84, completion_median_ms=201.05, completion_p95_ms=204.6
- **12000, index, candidate** (1 runs): edit_paint_median_ms=2.42, edit_paint_p95_ms=4.05, scroll_paint_median_ms=3.26, scroll_paint_p95_ms=7.62, completion_median_ms=2.45, completion_p95_ms=3.21

#### Windows

- **1200, idle, baseline** (1 runs): edit_paint_median_ms=2.57, edit_paint_p95_ms=4.25, scroll_paint_median_ms=6.51, scroll_paint_p95_ms=9.08
- **1200, idle, candidate** (1 runs): edit_paint_median_ms=2.73, edit_paint_p95_ms=4.93, scroll_paint_median_ms=6.97, scroll_paint_p95_ms=8.96
- **1200, index, baseline** (1 runs): edit_paint_median_ms=3.89, edit_paint_p95_ms=11.81, scroll_paint_median_ms=7.77, scroll_paint_p95_ms=11.8, completion_median_ms=3.77, completion_p95_ms=5.99
- **1200, index, candidate** (1 runs): edit_paint_median_ms=3.59, edit_paint_p95_ms=17.12, scroll_paint_median_ms=7.52, scroll_paint_p95_ms=13.06, completion_median_ms=2.52, completion_p95_ms=2.71
- **12000, idle, baseline** (1 runs): edit_paint_median_ms=2.83, edit_paint_p95_ms=5.08, scroll_paint_median_ms=6.68, scroll_paint_p95_ms=8.15
- **12000, idle, candidate** (1 runs): edit_paint_median_ms=2.7, edit_paint_p95_ms=5.04, scroll_paint_median_ms=6.32, scroll_paint_p95_ms=8.49
- **12000, index, baseline** (1 runs): edit_paint_median_ms=3.8, edit_paint_p95_ms=16.51, scroll_paint_median_ms=7.73, scroll_paint_p95_ms=22.83, completion_median_ms=251.88, completion_p95_ms=259.2
- **12000, index, candidate** (1 runs): edit_paint_median_ms=4.48, edit_paint_p95_ms=11.95, scroll_paint_median_ms=7.41, scroll_paint_p95_ms=13.35, completion_median_ms=3.54, completion_p95_ms=3.98

Hosted macOS passed 15/16 tests; WorkspaceNavigationGuiTest timed out before observing the slow request start (line 115), so cancellation and benchmark results for that runner are not established. The test originally launched a server while the tight index loop was running, without first proving the connection was ready. Isolate the actual cancellation scenario by requiring a successful initial real completion before starting the index worker; the subsequent slow wire request, actual cancellation event, fresh callback, concurrent index count and child/worker cleanup assertions remain. Fail promptly if the slow request reports a failure instead of waiting for its marker. No timeout was increased and no production assertion or functionality changed. Native Mac focused retest 16/16 passed with this readiness barrier. Re-run the native matrix before marking 2.4.

### 2.4 Corrected native matrix, 2027-01-01

[53210255522](https://github.com/frame-dev/Frame-Editor/actions/runs/53210255522): all three native platforms passed all 16 focused tests (48 total; no failures, errors or skips). Eight separate probe JVMs per platform, 24 total; all four indexing cases per platform returned exactly 300 expected labels, with 60 overlapping paint samples and completed index passes. [Raw observations](editor-responsiveness-1.0.6-hosted.json).

| Platform | 50-line concurrent completion median (ms) | 10,000-line concurrent completion median (ms) | Large completion P95 (ms) | Large edit-to-paint median (ms) | Large scroll-to-paint median (ms) |
|---|---:|---:|---:|---:|---:|
| Windows | 3.21 → 2.67 | 246.94 → 2.52 | 256.56 → 3.10 | 3.39 → 3.94 | 7.79 → 7.10 |
| macOS | 3.91 → 1.13 | 373.39 → 2.04 | 440.55 → 10.62 | 3.95 → 3.10 | 9.80 → 6.29 |
| Ubuntu | 2.88 → 2.06 | 200.67 → 2.71 | 202.95 → 2.87 | 2.31 → 3.03 | 4.58 → 4.79 |

One pair per hosted OS, compared with the verified published baseline, corroborates the repeated local structured-completion improvement. Edit and scroll timings vary, including slower results; software painting is not physical display scanout. No claim of universal editor acceleration. Focused test and benchmark results confirm 2.4; full release validation remains mandatory before publication.

## 2.5 Idle resource lifecycle (verified)

The heap indicator previously refreshed even while a displayable window was hidden. Stop its timer when the component/ancestor is hidden or its frame iconified, refresh immediately when visible again, and detach window listeners on removal/disposal. Keep the session recovery timers: the periodic snapshot is necessary during continuous editing and captures caret, selections and split layout; unchanged states are already deduplicated before writing. Release the closed session's last snapshot after queuing final recovery; the independent coalesced writer retains ownership of pending recovery until persisted. The recursive watcher already blocks awaiting events when idle and is shared by canonical project root; preserve that behavior.

Initial same-Mac 24-tab, three project switches, fixed 256 MiB heap, overlay experiment (one pair): 4.7 s visible / hidden / restored phases produced 3 / 3 / 3 periodic samples before and 3 / 0 / 3 after. Hidden total process CPU was 16.50 vs 16.41 ms; this single pair does not show a material CPU or heap saving. Sampled heap is GC-dependent. All documents/session paths retained and zero child processes or active meter timer after disposal. Final package comparisons in alternating order and the native matrix are pending. Local focused tests: 23 cases, 21 passed, two pre-existing Windows-specific skips, zero failures or errors. An initial new recovery test shared its draft with an existing recovery test; give the new test its own isolated JUnit class/profile rather than weakening the existing assertion. Retest passed all prior active tests. Eight actual language-server starts with zero still live, six watcher tests including repeated monitor transitions; 240/240 unchanged draft strings shared. Full validation remains required before release.

### Final packaged idle comparison and native matrix, 2027-01-02

Two alternating Mac pairs vs the immediately preceding 1.0.6 package: all four real 24-tab fixtures, three project changes, exact file contents and session state, successful termination with no retained children. Hidden indicator samples were exactly 3→0 in each 4.7-second phase; visible and restored sampling remained 3 each. Hidden process CPU median 17.73→14.66 ms, sampled parent peak RSS 282.18→281.42 MiB. Restored CPU 19.91→33.69 ms; heap measurements vary with GC. Elimination of unnecessary UI timer work and retained final snapshot is demonstrated, not a general CPU/RAM reduction. [Raw local package comparison](editor-idle-1.0.6-macos.json).

[Native matrix 53212344204](https://github.com/frame-dev/Frame-Editor/actions/runs/53212344204): Windows 23/23, macOS and Ubuntu each 21/23 with two pre-existing Windows-only skips; total 65 passes, four skips, no failures/errors. Eight language-server child starts/zero retained on each OS, six watcher tests, 240/240 shared draft strings in each run. All six published-baseline/candidate fixture JVMs validated real 24 tabs at Xmx256m, three rapid project switches, exact buffers and session paths, timer stopped and no owned children remaining.

| Platform | Hidden samples (4.7 s) | Hidden process CPU ms | Sampled parent peak RSS MiB |
|---|---:|---:|---:|
| Windows | 3 → 0 | 0 → 0 | 185.06 → 173.52 |
| macOS | 3 → 0 | 13.62 → 10.48 | 261.42 → 266.95 |
| Ubuntu | 3 → 0 | 0 → 0 | 184.88 → 187.65 |

One hosted pair per OS, CPU clock granularity limits the zero measurements; RSS is sampled across the parent JVM lifetime (working set on Windows), not exact peak or child RSS. No broad memory/CPU speedup claim. [Raw hosted observations](editor-idle-1.0.6-hosted.json). Item 2.5 complete; full final release validation remains mandatory.

## 2.6 Generated directory exclusions and incremental lexical index (verified)

Audit: source walks used a narrower exclusion list than the shared workspace watcher. Keep Maven target, Gradle build/.gradle and Node node_modules, and share conservative generated metadata/cache defaults for Next/Nuxt/SvelteKit/Parcel/Turbo, Python, Kotlin and Dart. Preserve ambiguous names such as dist, out, vendor and src/main/generated in file search/navigation unless explicitly excluded; the watcher retains its pre-existing additional exclusions and test discovery already prunes dot directories. A directly opened otherwise excluded root is still searched. Explicit search exclusion globs are evaluated before descending into matching directories; include globs still filter files and do not prune potential matches. The visited budget now counts actual visited files rather than descendants of intentionally pruned directories. Keep byte/regex/match limits, exact review fingerprint checks and fresh source reads; never reuse a stale inventory across query or project changes.

Workspace symbols previously reparsed every eligible source each query. Reuse immutable lexical symbol lists only for the exact same path/language/source, with access-ordered limits (256 entries, 2 Mi UTF-16 units, 12,000 symbols), cancellation and close clearing; no document tab or LSP response kept. Every query still enumerates the project and reads fresh eligible files, so same-timestamp source edits, new/deleted/renamed files and unsaved snapshots remain correct. Navigation revalidates a closed file's exact text/path and refreshes on disappearance instead of opening an obsolete row. Neither change makes claims about semantic LSP speed or all possible project layouts.

Three alternating native Mac package pairs, five repetitions per JVM, 100 source Java files, 1,500 files per archive/.next/target/node_modules folder. Exact 100 source matches each repeat, exact 7,500 lexical symbols each pass. Pruned file visits 3,100 → 100; median search 33.16 → 15.15 ms. Median repeated fresh-read+lexical parse/filter 10.13 → 3.61 ms; 400 of 500 symbol lists reused per candidate JVM vs zero baseline; not a whole-editor or arbitrary-project benchmark. [Raw observations](project-index-1.0.6-macos.json). Local focused Mac 24/24, zero errors, failures or skips (including real workspace symbol refresh/rename/create, quick open, search and replace, cache bounds/equality, watcher); native three-platform validation pending.

### Native matrix, 2027-01-02

[53214752015](https://github.com/frame-dev/Frame-Editor/actions/runs/53214752015): each of Windows, macOS and Ubuntu passed all 24 focused tests, 72 cases total, no failures, errors or skips. One published-baseline/candidate pair per hosted platform, 5 iterations per JVM, all six probes returned 100 exact source matches and 7,500 symbols per pass; visited 3,100→100 and reused 0→400 of 500 lexical results. [Raw hosted results](project-index-1.0.6-hosted.json).

| Platform | Median search ms | Median repeated lexical fresh-read/filter ms |
|---|---:|---:|
| Windows | 95.56 → 71.00 | 19.69 → 5.84 |
| macOS | 57.08 → 21.65 | 16.60 → 3.64 |
| Ubuntu | 47.83 → 30.28 | 20.71 → 3.75 |

These are generated-fixture measurements, not universal project timings. Additional [responsiveness matrix 53214751881](https://github.com/frame-dev/Frame-Editor/actions/runs/53214751881) succeeded, 48/48 focused tests and 24 probe JVMs, and [quick-check 53214751798](https://github.com/frame-dev/Frame-Editor/actions/runs/53214751798) passed 15/15 Java tests. No release. Item 2.6 is complete; full native validation remains mandatory.

## 2.7 Source cleanup and warnings (verified)

Read-only inventory of 345 tracked Java sources (editor, tests, extensions, examples, scripts); explicit import names occurring only in their own import statement, retaining comments/Javadocs/strings conservatively. Removed 16 imports, including two in the Codex module, and one private obsolete TestExplorer section-layout helper with no calls or reflective references in the repository. JDK compiler parse-only audit of 1,360 private unannotated methods before changes identified that one single-file candidate; 1,358 methods considered after changes (the private installation lock method is now annotated and not in the unannotated candidate set), zero remaining single-file candidates. Reproducible read-only audit: `python -B scripts/audit_source_cleanup.py --check-imports`. Never treats public/protected methods, ServiceLoader, reflection, wildcard imports, dynamic resources or dependency bytecode omissions as proof of dead code.

JDK25 direct `javac -Xlint:all -Xmaxwarns 1000 --release 25` with the Maven dependency classpath, separate production/test output directories, same source inventory before/after. Maven 3.8.1 dependency:analyze-only failed because its analyzer cannot parse Java 25 class version 69; used JDK25 jdeps summary plus source/API inspection instead. No libraries removed: JavaFX/native libraries, logging runtime provider and dynamic extension support are required; FrameDev utility JARs have no direct host bytecode references but the existing shaded host and parent-first extension class loader expose them to external extensions. Cannot prove those consumers do not exist, so preserve binary compatibility. No SDK or build-tool dependency removed.

| Category | Main before → after | Tests before → after |
|---|---:|---:|
| serial | 129 → 0 | 1 → 0 |
| this-escape | 14 → 14 | 0 → 0 |
| deprecation | 10 → 0 | 1 → 0 |
| unchecked | 2 → 0 | 12 → 0 |
| try | 5 → 1 | 18 → 15 |
| cast | 0 → 0 | 1 → 0 |
| path | 1 → 1 | 1 → 1 |
| internal API (uncategorized) | 0 → 0 | 2 → 2 |
| Total | 161 → 16 | 36 → 18 |

[Machine-readable summary](source-cleanup-1.0.6.json). Serial warnings are specifically suppressed on runtime-only Swing widgets/action registry, not claimed as serialization defects fixed; private exception serial UIDs added. Legacy LSP rootUri/flat symbol responses and JediTerm style compatibility are retained with narrow deprecation annotations; WorkspaceEditCapabilities uses its supported setter. Checked actual reflection fixture model contents before generic casts, preserve inherited completion-renderer contract through one documented raw-API boundary; no unchecked compiler diagnostics remain. Lock lifetime suppressions are precise, and intentional Windows sharing-lock tests retain their internal API diagnostics (the actual Windows regression requires the deny-delete option). Remaining this-escape warnings are not hidden: constructor/lifecycle changes need a dedicated compatibility review rather than blanket suppression. Remaining try and upstream manifest-path warnings are visible, not global-disabled. Existing packaging/shading/native access notices remain distinct from javac lint.

Clean compile and test-compile succeeded before; direct production and test compilations passed afterward. Local targeted Mac 33 cases, 31 passed, two pre-existing Windows-only sharing-lock skips, no failures/errors, including real completion, workspace navigation, LSP recovery, search, session recovery, workbench and settings. Full validation-only native workflow still required, including official extensions and examples, before marking 2.7.

### Full native validation, 2027-01-02

[Validation-only run 53217784284](https://github.com/frame-dev/Frame-Editor/actions/runs/53217784284), source `b6c671d73d3e493aed653be00a94057ddb2c5443`, passed all three native package jobs. Compared the Maven per-class execution counts, errors, failures and skips with run 53204655126: nine additional cases per OS (27 passing cases), with no missing classes, reduced counts or changed skip totals.

| Platform | Cases | Passed | Conditional skips | Failures/errors |
|---|---:|---:|---:|---:|
| Windows | 460 | 449 | 11 | 0 |
| macOS | 460 | 446 | 14 | 0 |
| Ubuntu | 468 | 455 | 13 | 0 |
| Total | 1,388 | 1,350 | 38 | 0 |

New coverage: CompletionPresentationTest (+1), LspEditsTest (+1), MemoryIndicatorLifecycleTest (+2), SessionResourceLifecycleTest (+1), WorkspaceLexicalCacheTest (+2), WorkspaceNavigationGuiTest (+1), WorkspaceSearchTest (+1) on each OS. Official extensions, managed server installation/completion/version-switch, native archives, assistant panels, Windows lock regression, and Ubuntu standalone examples and packaged project runners passed. [Smoke](https://github.com/frame-dev/Frame-Editor/actions/runs/53217773354), [idle](https://github.com/frame-dev/Frame-Editor/actions/runs/53217773318), [index](https://github.com/frame-dev/Frame-Editor/actions/runs/53217773490) and [responsiveness](https://github.com/frame-dev/Frame-Editor/actions/runs/53217773353) workflows all succeeded. Release preparation, uploads and publication skipped. Item 2.7 and section 2 complete; final release acceptance remains separate.
