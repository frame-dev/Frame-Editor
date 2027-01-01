"""Measure the same four slow serial classes on two revisions of one runner."""
from __future__ import annotations

import argparse
import os
from pathlib import Path
import subprocess
import time
import uuid
import xml.etree.ElementTree as ET

CLASSES = (
    "ch.framedev.ui.StructuredLanguageServerTest",
    "ch.framedev.ui.ProjectReloadTest",
    "ch.framedev.ui.EditorTest",
    "ch.framedev.ui.DebuggerTest",
)


def read_cases(build: Path):
    reports = list((build / "surefire-reports").glob("TEST-*.xml"))
    if {p.name for p in reports} != {f"TEST-{c}.xml" for c in CLASSES}:
        raise ValueError("Missing or unexpected test classes")
    cases = {}
    for report in reports:
        suite = ET.parse(report).getroot()
        if int(suite.get("failures", "0")) or int(suite.get("errors", "0")):
            raise ValueError("Failed test in timing probe")
        print(f"SERIAL_CLASS {suite.get('name')} {suite.get('tests')} cases {suite.get('time')}s", flush=True)
        for case in suite.findall("testcase"):
            identity = (case.get("classname"), case.get("name"))
            if identity in cases:
                raise ValueError("Duplicate testcase")
            cases[identity] = case.find("skipped") is not None
    if len(cases) != 36 or sum(cases.values()) != 4:
        raise ValueError("Unexpected Windows baseline test count or skip count")
    return cases


def prepare(root: Path):
    build = root / "target" / ("serial-probe-" + uuid.uuid4().hex)
    cmd = ["mvn.cmd" if os.name == "nt" else "mvn", "-B", "-Pdesktop", "-Dframe.build.number=31",
           "-Dframe.build.directory=" + str(build), "-Dtest=" + ",".join(CLASSES),
           "-Dframe.live.extension.activation=true", "-Dframe.live.managed.tools=true", "-Dframe.live.xml=true"]
    subprocess.run(cmd + ["test-compile"], cwd=root, check=True, timeout=300)
    return cmd, build


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--baseline", type=Path, required=True)
    parser.add_argument("--candidate", type=Path, required=True)
    parser.add_argument("--order", choices=("baseline-first", "candidate-first"), required=True)
    args = parser.parse_args()
    if os.name != "nt":
        raise ValueError("This regression comparison requires Windows")
    roots = {"baseline": args.baseline.resolve(), "candidate": args.candidate.resolve()}
    order = ("baseline", "candidate") if args.order == "baseline-first" else ("candidate", "baseline")
    prepared = {label: prepare(roots[label]) for label in order}
    results = {}
    for label in order:
        cmd, build = prepared[label]
        start = time.monotonic()
        subprocess.run(cmd + ["surefire:test@default-test"], cwd=roots[label], check=True, timeout=420)
        seconds = time.monotonic() - start
        cases = read_cases(build)
        results[label] = cases, seconds
        print(f"SERIAL_PROBE {label} {len(cases)} tests {sum(cases.values())} skipped {seconds:.2f}s", flush=True)
    if results["baseline"][0] != results["candidate"][0]:
        raise ValueError("Different testcase identities or conditional skips")
    print(f"SERIAL_COMPARE_IDENTICAL baseline {results['baseline'][1]:.2f}s candidate {results['candidate'][1]:.2f}s", flush=True)


if __name__ == "__main__":
    main()
