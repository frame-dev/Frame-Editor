"""Repeatable native paint and real JDT completion probes; short generated fixtures only."""
import argparse
import ctypes
import json
import os
import signal
import subprocess
import tempfile
import time
from pathlib import Path
from compare_workbench import metrics, summarize, sha256

PROBES = {"first-view": ("ch.framedev.ui.FirstViewPerformanceProbe", "FIRST_VIEW_PERF"),
          "completion": ("ch.framedev.editor.RealCompletionPerformanceProbe", "REAL_COMPLETION_PERF")}


def rss_bytes(process):
    """Current editor JVM RSS (working set on Windows), sampled at 200 ms, excludes children."""
    if os.name == "nt":
        from ctypes import wintypes
        class Counters(ctypes.Structure):
            _fields_ = [("cb", wintypes.DWORD), ("faults", wintypes.DWORD)] + [
                (name, ctypes.c_size_t) for name in ("peak", "working", "peak_paged", "paged",
                    "peak_nonpaged", "nonpaged", "pagefile", "peak_pagefile")]
        counts = Counters()
        counts.cb = ctypes.sizeof(counts)
        api = ctypes.windll.psapi.GetProcessMemoryInfo
        api.argtypes = [wintypes.HANDLE, ctypes.POINTER(Counters), wintypes.DWORD]
        api.restype = wintypes.BOOL
        return counts.working if api(process._handle, ctypes.byref(counts), counts.cb) else 0
    result = subprocess.run(["ps", "-o", "rss=", "-p", str(process.pid)],
                            capture_output=True, text=True, check=False)
    value = result.stdout.strip()
    return int(value) * 1024 if value.isdigit() else 0


def measure(cmd, label, directory, env):
    peak = 0
    log = directory / (label + ".log")
    with log.open("w", encoding="utf-8") as out:
        p = subprocess.Popen(cmd, cwd=directory, env=env, stdout=out,
                             stderr=subprocess.STDOUT, start_new_session=os.name != "nt")
        deadline = time.monotonic() + 180
        try:
            while p.poll() is None:
                peak = max(peak, rss_bytes(p))
                if time.monotonic() > deadline:
                    raise TimeoutError(label)
                time.sleep(.2)
        finally:
            if p.poll() is None:
                if os.name == "nt":
                    subprocess.run(["taskkill", "/PID", str(p.pid), "/T", "/F"], check=False,
                                   stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
                else:
                    os.killpg(p.pid, signal.SIGKILL)
                p.wait(timeout=10)
    if p.returncode != 0:
        raise RuntimeError(f"{label} failed: {log.read_text(encoding='utf-8', errors='replace')[-2500:]}")
    if peak <= 0:
        raise RuntimeError(f"No RSS samples for {label}")
    return log.read_text(encoding="utf-8", errors="replace"), peak / 1048576


def run(args):
    jars = {key: value.resolve(strict=True) for key, value in
            {"baseline": args.baseline, "candidate": args.candidate}.items()}
    if jars["baseline"] == jars["candidate"]:
        raise ValueError("Distinct JARs required")
    args.output.mkdir(parents=True, exist_ok=True)
    work = Path(tempfile.mkdtemp(prefix="frame-live-", dir=args.output)).resolve()
    classes = work / "classes"
    classes.mkdir()
    jdk = args.java_home.resolve(strict=True)
    java = jdk / "bin" / ("java.exe" if os.name == "nt" else "java")
    javac = jdk / "bin" / ("javac.exe" if os.name == "nt" else "javac")
    env = os.environ.copy()
    env.update(JAVA_HOME=str(jdk), FRAME_LSP_JAVA_HOME=str(jdk))
    env.pop("FRAME_JDTLS_HOME", None)
    env.pop("CLIENT_PORT", None)
    env.pop("CLIENT_HOST", None)
    sources = Path(__file__).resolve().parent
    subprocess.run([str(javac), "--release", "25", "-cp", str(jars["baseline"]), "-d", str(classes),
                    str(sources / "FirstViewPerformanceProbe.java"),
                    str(sources / "RealCompletionPerformanceProbe.java")], check=True, timeout=90)
    rows = []
    for pair in range(1, args.pairs + 1):
        variants = ("baseline", "candidate") if pair % 2 else ("candidate", "baseline")
        for probe, (classname, prefix) in PROBES.items():
            for variant in variants:
                cp = os.pathsep.join((str(classes), str(jars[variant])))
                for profile in (("fresh", "reused") if probe == "first-view" else ("fresh",)):
                    fixture = work / f"{probe}-{pair}-{variant}"
                    label = f"{probe}-{pair}-{variant}-{profile}"
                    output, peak = measure([str(java), "--enable-native-access=ALL-UNNAMED", "-Xmx1024m",
                                            "-cp", cp, classname, str(fixture)], label, work, env)
                    values = metrics(output, prefix)
                    values["sampled_editor_peak_rss_mib"] = round(peak, 2)
                    rows.append(dict(probe=probe, fixture="synthetic", profile=profile,
                                     variant=variant, pair=pair, metrics=values))
                    print(label, json.dumps(values, sort_keys=True), flush=True)
    report = {"jar_sha256": {key: sha256(jar) for key, jar in jars.items()},
              "samples": rows, "summary": summarize(rows)}
    (work / "comparison.json").write_text(json.dumps(report, indent=2), encoding="utf-8")
    lines = ["## Native first-view and real JDT completion", "",
             "Alternating pairs; 200 ms sampled editor RSS (not server RSS or exact OS peak).",
             "Native Swing paint, not physical display scanout. All expected completion labels asserted.", ""]
    for entry in report["summary"]:
        label = ", ".join(str(entry[key]) for key in ("probe", "profile", "variant"))
        lines.append(f"- **{label}** ({entry['runs']} runs): " +
                     ", ".join(f"{key}={value}" for key, value in entry["medians"].items()))
    summary = "\n".join(lines) + "\n"
    print(summary, flush=True)
    if args.summary:
        with args.summary.open("a", encoding="utf-8") as out:
            out.write(summary)
    return work


if __name__ == "__main__":
    p = argparse.ArgumentParser()
    p.add_argument("--baseline", required=True, type=Path)
    p.add_argument("--candidate", required=True, type=Path)
    p.add_argument("--java-home", required=True, type=Path)
    p.add_argument("--output", required=True, type=Path)
    p.add_argument("--summary", type=Path)
    p.add_argument("--pairs", type=int, choices=(1,2,3), default=3)
    run(p.parse_args())
