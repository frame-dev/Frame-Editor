"""Short paired Frame Editor performance probes; no live accounts or real project data."""
import argparse
import hashlib
import json
import os
import re
import statistics
import subprocess
import tempfile
from pathlib import Path

PROBES = ("WorkbenchPerformanceProbe", "OutlinePerformanceProbe", "ProjectFilesPerformanceProbe")
KEY_VALUE = re.compile(r"([a-zA-Z0-9_]+)=(-?\d+(?:\.\d+)?)")


def metrics(output, prefix):
    rows = [line for line in output.splitlines() if line.startswith(prefix + " ")]
    if len(rows) != 1:
        raise ValueError(f"Expected exactly one {prefix} metric row, found {len(rows)}")
    result = {key: float(value) for key, value in KEY_VALUE.findall(rows[0])}
    if not result:
        raise ValueError("No numeric probe metrics")
    return result


def summarize(rows):
    result = {}
    for row in rows:
        group = (row["probe"], row["fixture"], row["profile"], row["variant"])
        result.setdefault(group, []).append(row["metrics"])
    summary = []
    for group, samples in sorted(result.items()):
        keys = set(samples[0])
        if any(set(sample) != keys for sample in samples):
            raise ValueError("Probe metric sets changed during comparison")
        values = {key: round(statistics.median(sample[key] for sample in samples), 3)
                  for key in sorted(keys)}
        summary.append(dict(zip(("probe", "fixture", "profile", "variant"), group),
                            runs=len(samples), medians=values))
    return summary


def invoke(command, label, directory, timeout):
    # The inputs are generated fixtures and known JARs, not real user project/account material.
    result = subprocess.run(command, cwd=directory, capture_output=True, text=True,
                            encoding="utf-8", errors="replace", timeout=timeout, check=False)
    (directory / (label + ".stdout.txt")).write_text(result.stdout, encoding="utf-8")
    (directory / (label + ".stderr.txt")).write_text(result.stderr, encoding="utf-8")
    if result.returncode:
        raise RuntimeError(f"{label} exited {result.returncode}; see isolated probe logs")
    return result.stdout


def sha256(path):
    digest = hashlib.sha256()
    with path.open("rb") as stream:
        for block in iter(lambda: stream.read(1024 * 1024), b""):
            digest.update(block)
    return digest.hexdigest()

def run(args):
    jars = {"baseline": args.baseline.resolve(strict=True),
            "candidate": args.candidate.resolve(strict=True)}
    if jars["baseline"] == jars["candidate"]:
        raise ValueError("Baseline and candidate must be distinct JARs")
    args.output.mkdir(parents=True, exist_ok=True)
    workdir = Path(tempfile.mkdtemp(prefix="frame-perf-", dir=args.output)).resolve()
    classes = workdir / "classes"
    classes.mkdir()
    source_dir = Path(__file__).resolve().parent
    java = str(Path(args.java_home) / "bin" / ("java.exe" if os.name == "nt" else "java"))
    javac = str(Path(args.java_home) / "bin" / ("javac.exe" if os.name == "nt" else "javac"))
    invoke([javac, "--release", "25", "-cp", str(jars["baseline"]), "-d", str(classes),
            *[str(source_dir / (probe + ".java")) for probe in PROBES]], "compile", workdir, 120)
    rows = []
    for pair in range(1, args.pairs + 1):
        variants = ("baseline", "candidate") if pair % 2 else ("candidate", "baseline")
        for size in args.sizes:
            for variant in variants:
                cp = os.pathsep.join((str(classes), str(jars[variant])))
                fixture = workdir / f"workbench-{size}-{pair}-{variant}"
                for profile in ("fresh", "reused"):
                    label = f"workbench-{size}-{pair}-{variant}-{profile}"
                    out = invoke([java, "--enable-native-access=ALL-UNNAMED", "-Xmx1024m", "-cp", cp,
                                  "ch.framedev.ui.WorkbenchPerformanceProbe", str(fixture), str(size)],
                                 label, workdir, 90)
                    rows.append(dict(probe="workbench", fixture=size, profile=profile, variant=variant,
                                     pair=pair, metrics=metrics(out, "PERF")))
        for variant in variants:
            cp = os.pathsep.join((str(classes), str(jars[variant])))
            label = f"outline-{pair}-{variant}"
            home = workdir / (label + "-home")
            home.mkdir()
            out = invoke([java, "--enable-native-access=ALL-UNNAMED", "-Xmx1024m",
                          f"-Duser.home={home}", "-cp", cp, "ch.framedev.ui.OutlinePerformanceProbe", "8000"],
                         label, workdir, 90)
            rows.append(dict(probe="outline", fixture=8000, profile="fresh", variant=variant,
                             pair=pair, metrics=metrics(out, "OUTLINE_PERF")))
        for variant in variants:
            cp = os.pathsep.join((str(classes), str(jars[variant])))
            label = f"project-files-{pair}-{variant}"
            fixture = workdir / (label + "-fixture")
            out = invoke([java, "--enable-native-access=ALL-UNNAMED", "-Xmx1024m", "-cp", cp,
                          "ch.framedev.ui.ProjectFilesPerformanceProbe", str(fixture)],
                         label, workdir, 90)
            rows.append(dict(probe="project-files", fixture=1500, profile="same-process-median",
                             variant=variant, pair=pair, metrics=metrics(out, "PROJECT_FILES_PERF")))
    report = {"jvm_max_heap_mib": 1024, "synthetic_fixtures": True,
              "jar_sha256": {variant: sha256(jar)
                             for variant, jar in jars.items()},
              "samples": rows, "summary": summarize(rows)}
    (workdir / "comparison.json").write_text(json.dumps(report, indent=2), encoding="utf-8")
    lines = ["## Paired Frame Editor synthetic performance", "",
             "Identical JDK and workload; alternating variants; no OS cache purge. Medians, not universal speed claims.", ""]
    for entry in report["summary"]:
        label = ", ".join(str(entry[key]) for key in ("probe", "fixture", "profile", "variant"))
        data = ", ".join(f"{key}={value}" for key, value in entry["medians"].items())
        lines.append(f"- **{label}** ({entry['runs']} runs): {data}")
    summary = "\n".join(lines) + "\n"
    print(summary)
    if args.summary:
        with args.summary.open("a", encoding="utf-8") as out:
            out.write(summary)
    return workdir


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("--baseline", type=Path, required=True)
    parser.add_argument("--candidate", type=Path, required=True)
    parser.add_argument("--java-home", type=Path, required=True)
    parser.add_argument("--output", type=Path, required=True)
    parser.add_argument("--summary", type=Path)
    parser.add_argument("--pairs", type=int, default=3, choices=(1, 2, 3))
    parser.add_argument("--sizes", type=int, nargs="+", default=[1200, 12000], choices=(1200, 12000))
    run(parser.parse_args())
