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

Heap samples are live allocation snapshots, not retained-heap measurements; RSS is peak per process, not a leak claim. This establishes reproducibility/noise and the higher cost of large-file typing. It does not establish a performance improvement. Actual first-visible paint, real completion/owned-process measurements and native Windows/Linux comparisons remain outstanding. The checksum-verified read-only native benchmark matrix [53189351681](https://github.com/frame-dev/Frame-Editor/actions/runs/53189351681) has been launched; no release or artifacts are published.
