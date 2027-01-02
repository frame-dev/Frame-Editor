"""Short alternating native comparisons of visible/hidden idle resource use."""
import argparse
import json
import os
import re
import statistics
import subprocess
import tempfile
from pathlib import Path

from compare_editor_live import measure
from compare_workbench import KEY_VALUE, sha256


def run(args):
    jars = {name: path.resolve(strict=True) for name, path in
            {"baseline": args.baseline, "candidate": args.candidate}.items()}
    if jars["baseline"] == jars["candidate"]:
        raise ValueError("Distinct JARs required")
    output = args.output.resolve()
    repo = Path(__file__).resolve().parent.parent
    if output == repo or repo in output.parents:
        raise ValueError("Use isolated output outside the repository")
    output.mkdir(parents=True, exist_ok=True)
    work = Path(tempfile.mkdtemp(prefix="frame-idle-", dir=output))
    classes = work / "classes"
    classes.mkdir()
    suffix = ".exe" if os.name == "nt" else ""
    java, javac = (str(args.java_home.resolve() / "bin" / (name + suffix)) for name in ("java", "javac"))
    subprocess.run([javac, "--release", "25", "-cp", str(jars["baseline"]), "-d",
                    str(classes), str(repo / "scripts/IdleResourceProbe.java")], check=True, timeout=90)
    rows = []
    for pair in range(1, args.pairs + 1):
        order = ("baseline", "candidate") if pair % 2 else ("candidate", "baseline")
        for name in order:
            label = f"{pair}-{name}"
            fixture = work / label
            log, peak = measure([java, "--enable-native-access=ALL-UNNAMED", "-Xmx256m",
                                 "-Dapple.awt.UIElement=true", "-Duser.home=" + str(fixture / "home"),
                                 "-cp", os.pathsep.join((str(classes), str(jars[name]))),
                                 "ch.framedev.ui.IdleResourceProbe", str(fixture)], label, work, os.environ.copy())
            phases = {}
            for line in log.splitlines():
                if line.startswith("IDLE_PERF "):
                    phase = re.search(r"phase=(\w+)", line).group(1)
                    phases[phase] = {k: float(v) for k, v in KEY_VALUE.findall(line)}
            if set(phases) != {"visible", "hidden", "restored"}:
                raise RuntimeError("Missing native idle measurements")
            if min(phases[p]["samples"] for p in ("visible", "restored")) < 2:
                raise RuntimeError("Visible sampling did not resume")
            if name == "candidate" and phases["hidden"]["samples"] != 0:
                raise RuntimeError("Hidden indicator still sampled")
            if "IDLE_CLEANUP tabs=24 switches=3 owned_children_remaining=0 timer_running=0" not in log:
                raise RuntimeError("Missing lifecycle/cleanup verification")
            row = dict(pair=pair, variant=name, sampled_editor_peak_rss_mib=round(peak, 2), phases=phases)
            rows.append(row)
            print(label, json.dumps(row, sort_keys=True), flush=True)
    summary = {}
    for variant in jars:
        group = [r for r in rows if r["variant"] == variant]
        summary[variant] = {
            "sampled_editor_peak_rss_mib": round(statistics.median(r["sampled_editor_peak_rss_mib"] for r in group), 2),
            "phases": {phase: {k: round(statistics.median(r["phases"][phase][k] for r in group), 2)
                              for k in group[0]["phases"][phase]} for phase in ("visible", "hidden", "restored")}
        }
    report = dict(jar_sha256={n: sha256(p) for n,p in jars.items()}, samples=rows, summary=summary)
    (work / "comparison.json").write_text(json.dumps(report, indent=2)+"\n", encoding="utf-8")
    lines = ["## Native idle resources", "", "24 real tabs, 3 project switches, Xmx256m; sampled parent JVM RSS, not exact OS peak.", ""]
    for name, info in summary.items():
        lines.append(f"- {name}: {json.dumps(info, sort_keys=True)}")
    result = "\n".join(lines)+"\n"
    print(result)
    if args.summary:
        with args.summary.open("a", encoding="utf-8") as stream:
            stream.write(result)


if __name__ == "__main__":
    p = argparse.ArgumentParser(description=__doc__)
    for name in ("baseline", "candidate", "java-home", "output"):
        p.add_argument("--"+name, required=True, type=Path)
    p.add_argument("--summary", type=Path)
    p.add_argument("--pairs", type=int, choices=(1,2,3), default=1)
    run(p.parse_args())
