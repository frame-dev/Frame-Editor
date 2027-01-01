"""Compare the same reviewed integration tests in serial and isolated parallel forks."""
from __future__ import annotations

import argparse
import os
from pathlib import Path
import subprocess
import time
import uuid
import xml.etree.ElementTree as ET

ROOT = Path(__file__).resolve().parents[1]
TEST_LIST = ROOT / "scripts/parallel-integration-tests.txt"


def reviewed_classes():
    return [line.strip().removesuffix(".java").replace("/", ".")
            for line in TEST_LIST.read_text(encoding="utf-8").splitlines()
            if line.strip() and not line.startswith("#")]


def report_snapshot(artifact, mode, classes):
    reports = list((artifact / "surefire-reports").glob("TEST-*.xml"))
    if {p.name for p in reports} != {"TEST-" + c + ".xml" for c in classes}:
        raise ValueError("Missing or unexpected selected classes")
    cases, homes, launches = set(), set(), set()
    count = 0
    for path in reports:
        suite = ET.parse(path).getroot()
        if any(int(suite.attrib[k]) != 0 for k in ("failures", "errors", "skipped")):
            raise ValueError("Incomplete integration probe")
        props = {p.get("name"): p.get("value") for p in suite.findall("properties/property")}
        home = Path(props["user.home"]).resolve()
        expected = artifact / ("parallel-test-homes" if mode == "parallel" else "test-homes")
        if not home.is_relative_to(expected.resolve()):
            raise ValueError("Probe home is not isolated")
        homes.add(home)
        launches.add(props["sun.java.command"])
        for case in suite.findall("testcase"):
            key = (case.get("classname"), case.get("name"))
            if key in cases:
                raise ValueError("Duplicate recorded test identifier")
            cases.add(key)
            count += 1
    if count != 26 or len(launches) != len(classes) or len(homes) != (2 if mode == "parallel" else 1):
        raise ValueError(f"Unexpected integration coverage or fork isolation in {mode}")
    return cases, count, homes, launches


def run(mode, classes):
    artifact = ROOT / "target" / f"fork-probe-{mode}-{uuid.uuid4().hex}"
    maven = "mvn.cmd" if os.name == "nt" else "mvn"
    common = [maven, "-B", "-Dframe.build.directory=" + str(artifact), "-Dtest=" + ",".join(classes)]
    if mode == "parallel":
        common += ["-P", "parallel-integration-experiment"]
    subprocess.run(common + ["test-compile"], cwd=ROOT, check=True)
    start = time.monotonic()
    goal = "surefire:test@parallel-integration" if mode == "parallel" else "surefire:test@default-test"
    subprocess.run(common + [goal], cwd=ROOT, check=True)
    seconds = time.monotonic() - start
    cases, count, homes, launches = report_snapshot(artifact, mode, classes)
    print(f"FORK_PROBE {mode} {count} tests {len(launches)} JVMs {len(homes)} homes {seconds:.2f}s", flush=True)
    return cases, seconds


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--order", choices=("serial-first", "parallel-first"), default="serial-first")
    args = parser.parse_args()
    classes = reviewed_classes()
    if len(classes) != 6 or len(set(classes)) != 6:
        raise ValueError("Reviewed test list changed; update coverage contract")
    modes = ("serial", "parallel") if args.order == "serial-first" else ("parallel", "serial")
    results = {mode: run(mode, classes) for mode in modes}
    if results["serial"][0] != results["parallel"][0]:
        raise ValueError("Serial and parallel testcase identities differ")
    print("FORK_COMPARE_IDENTICAL " + str(len(results["serial"][0])) + " tests; "
          f"serial {results['serial'][1]:.2f}s; parallel {results['parallel'][1]:.2f}s", flush=True)


if __name__ == "__main__":
    main()
