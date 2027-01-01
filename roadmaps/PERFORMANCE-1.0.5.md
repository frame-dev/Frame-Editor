# Frame Editor 1.0.5 performance checkpoint

Measured 2027-01-01 on the same Windows x64 machine (20 logical processors, Intel64 Family 6 Model 198, Windows NT 10.0.26300.0), using Zulu JDK 25.0.5.1+2-LTS, 1 GiB maximum Java heap. This is a short synthetic development checkpoint, **not** a release claim or a multi-hour soak test.

## Verified comparison inputs

- Published baseline: [1.0.4 Build 27 Windows x64 package](https://github.com/frame-dev/Frame-Editor/releases/tag/v1.0.4-build.27). Downloaded the public Windows ZIP and verified GitHub release-asset SHA-256 `ed8c6ddf28f71ee8801fff265a70e0cca9e2f6b332902861306a86a7d74eada2`; extracted the single bundled `FrameEditor.jar` (SHA-256 `ecce8467a0b273def09539c299a558d8eb7720bb2a3fc0e49bb449bc2737db15`). This is the actual published binary, not a locally rebuilt tag.
- Local authenticated-preview checkpoint approved after the complete multiline suggestion fix: core JAR SHA-256 `1f8f7d3ca0e99071bf9034440fe84256bc4af433eb2cb8be85d96ef6e299a2a5`. No authenticated requests were made during measurement. This artifact predates the remaining workspace-search, Git, Test Explorer and extension-browser roadmap changes; it must not be represented as the final integrated 1.0.5 package.

The two JARs ran three alternating-order pairs. Each pair used fresh synthetic projects and a fresh/reused **profile** (new JVM both times), with no OS cache purge. Language servers, session restoration, and managed auto-updates were not part of the workload; there were no installed account extensions. No user projects, live profiles, or credentials were used. Other host activity was not fully controlled; small differences should not be treated as regressions or improvements.

## Median paired results (milliseconds; published to approved preview)

| Workload | Fresh profile, published | Fresh profile, preview | Reused profile, published | Reused profile, preview |
| --- | ---: | ---: | ---: | ---: |
| Editor construction, 37,200 chars | 1322.78 | 1324.13 | 1390.75 | 1332.34 |
| Project tree ready, 37,200 chars | 68.68 | 66.91 | 75.05 | 68.90 |
| File open, 37,200 chars | 412.29 | 419.32 | 421.81 | 419.66 |
| 3,000 caret moves, 37,200 chars | 11.62 | 11.50 | 12.22 | 12.08 |
| Typing pair median, 37,200 chars | 1.27 | 1.08 | 1.11 | 1.18 |
| Typing pair P95, 37,200 chars | 2.78 | 2.61 | 2.62 | 3.58 |
| Editor construction, 372,000 chars | 1240.54 | 1111.75 | 1146.10 | 1257.35 |
| Project tree ready, 372,000 chars | 62.40 | 54.51 | 56.49 | 59.92 |
| File open, 372,000 chars | 451.12 | 415.08 | 416.82 | 453.49 |
| 3,000 caret moves, 372,000 chars | 11.11 | 9.87 | 10.11 | 11.65 |
| Typing pair median, 372,000 chars | 6.19 | 4.65 | 4.56 | 4.83 |
| Typing pair P95, 372,000 chars | 7.69 | 5.93 | 5.78 | 6.69 |

Editor construction measures `new Editor(...)` through the EDT, not the executable/JVM launch, native splash, or first rendered frame. File open measures the existing synchronous `Editor.open` entry point with generated Python text. Each typing pair includes one insertion and deletion, verifies identical final buffer/disk content, and uses separate EDT turns.

| Shared baseline/preview operation | Published | Preview |
| --- | ---: | ---: |
| Index 1,500 files | 15.39 | 16.96 |
| 100 bounded file ranking calls | 2.67 | 2.51 |
| Literal search, 1,500 files/300 hits | 152.85 | 189.79 |
| Outline 8,000 symbols, EDT return | 0.47 | 0.41 |
| Outline 8,000 symbols, ready | 14.58 | 15.17 |
| Outline filter EDT return | 0.39 | 0.46 |
| Outline filter ready | 7.29 | 7.60 |

All 36 probe JVM executions finished. Search/index and outline correctness assertions passed (including excluded directory handling and exact hit counts). `ProjectFiles.class`, its file visitor class, `OutlineView.class`, and `DocumentTab.class` were byte-identical between these artifacts. The observed search timing increase cannot therefore be attributed to a changed implementation of that operation; differences reflect uncontrolled runtime/host/cache effects. The newly implemented project search needs a separate equivalent-workload comparison, not a claim inferred from these numbers.

Startup and open metrics vary in both directions. The mixed results do not demonstrate a broad performance improvement or regression. In these tests the larger file's typing pair cost was substantially higher than the smaller file's, even with language servers and model requests absent. The heap values sampled without forced GC are not a retained-heap or leak measurement.

## Short profiler follow-up

Ran one additional synthetic 372,000-character preview workload with JDK Flight Recorder profile settings; profiling timings are excluded from the paired statistics. Of 51 execution samples, 45 were on the Swing EDT. Sixteen EDT samples were in `RTextArea.replaceRange` during typing; **15 of those 16** included `SyntaxView.calculateLongestLine` and `getLineWidth`, with Python tokenization in the stack. This identifies the shared RSyntaxTextArea longest-line width-rescan path as a concrete hotspot for the specific deletion/edit sequence, not a generic claim that all typing is slow. Fourteen EDT samples included `Editor.<init>` (Swing construction, classes/JIT/theme and one YAML backup path); a short sample is insufficient to rank those individual startup components reliably.

The focused control probe alternated edits on one unique longest line versus a much shorter line in the same 360,073-character editor buffer (five warm-up pairs followed by 50 samples per position). Both variants ran twice, in baseline/preview/preview/baseline order, and all four runs verified unchanged source and buffer:

| Artifact / run | Longest-line pair median | Shorter-line pair median | Longest-line pair P95 | Shorter-line pair P95 |
| --- | ---: | ---: | ---: | ---: |
| Published 1 | 3.55 | 0.57 | 4.23 | 1.76 |
| Preview 1 | 3.26 | 0.45 | 4.34 | 1.04 |
| Preview 2 | 3.10 | 0.43 | 3.70 | 1.22 |
| Published 2 | 3.07 | 0.41 | 3.48 | 0.89 |

In each run the longest-line edit pair was about 6.2-7.5 times the shorter-line pair, consistent with the profiler's width-rescan stack. It is a shared targeted bottleneck, not a new preview regression. See `scripts/LongestLineEditProbe.java`. Avoid changing syntax calculation or line geometry solely to improve this microbenchmark; confirm correctness for actual code, wrapping, folding, horizontal scrollbar width, and large-file typing first.

## Reproduce

1. Download and verify the published Windows ZIP SHA-256, then extract its single app JAR without installing or executing its launcher.
2. Supply the exact approved preview (or clearly identify a different candidate core JAR by checksum).
3. On a suitable graphical desktop, run:

```powershell
python -B scripts/compare_workbench.py --baseline <published-jar> --candidate <preview-jar> --java-home <same-jdk25> --output <dedicated-temp-directory> --pairs 3 --sizes 1200 12000
```

The harness writes raw stdout/stderr and `comparison.json` containing per-run samples, medians and both JAR hashes to a uniquely created directory. Probe source is compiled against the published JAR and reused unchanged against both versions. Each child has a 90-second timeout. The additional project-file probe uses only generated paths, text and a fixed 1,500-file workload. `scripts/test_compare_workbench.py` verifies metric parsing and aggregation.

Remaining: paired integrated-final source build with the new search implementation, startup/native splash and warm macOS (including actual first window), real LSP latency, Linux desktop/physical keyboard, repeated short lifecycle heap/process and cache measurements, and platform packaging verification. No release has been authorized by these benchmarks.
