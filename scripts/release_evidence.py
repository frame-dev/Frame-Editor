"""Collect only machine-readable native test counts for the exact release run."""
import argparse
import json
import re
import subprocess
from pathlib import Path
from xml.etree import ElementTree as ET
import release_validation

PLATFORMS = ("Windows", "macOS", "Linux")
COUNTS = ("cases", "passed", "failures", "errors", "skipped")


def collect(root, platform, sha, build, run_id):
    if platform not in PLATFORMS or not re.fullmatch(r"[0-9a-f]{40}", sha):
        raise ValueError("Invalid release evidence identity")
    if not re.fullmatch(r"[1-9]\d*", build) or not re.fullmatch(r"[1-9]\d*", run_id):
        raise ValueError("Invalid numeric release run identity")
    root = root.resolve()
    head = subprocess.run(["git", "rev-parse", "HEAD"], cwd=root, check=True,
                          capture_output=True, text=True).stdout.strip()
    if head != sha:
        raise ValueError("Release evidence checkout does not match source commit")
    # Reuse the existing release receipt gate: core and extension groups pass on every platform, examples on Linux.
    receipt = release_validation.collect(root, platform, sha, run_id, build)
    counts = dict.fromkeys(COUNTS, 0)
    reports = sorted([*root.glob("target/surefire-reports/TEST-*.xml"),
                      *root.glob("extensions/*/target/surefire-reports/TEST-*.xml"),
                      *root.glob("examples/*/target/surefire-reports/TEST-*.xml")])
    for report in reports:
        if report.is_symlink() or not report.resolve().is_relative_to(root):
            raise ValueError("Unexpected report outside checkout")
        if report.stat().st_size > 16 * 1024 * 1024:
            raise ValueError("Oversized test report")
        document = ET.parse(report)
        for case in document.iter("testcase"):
            counts["cases"] += 1
            if case.find("failure") is not None:
                counts["failures"] += 1
            elif case.find("error") is not None:
                counts["errors"] += 1
            elif case.find("skipped") is not None:
                counts["skipped"] += 1
            else:
                counts["passed"] += 1
    expected = {key: sum(group["tests" if key == "cases" else key] for group in receipt["groups"].values()) for key in COUNTS}
    if any(counts[key] != expected[key] for key in COUNTS):
        raise ValueError("Native reporter counts do not match completed validation groups")
    if counts["passed"] <= 0 or counts["failures"] or counts["errors"]:
        raise ValueError("Missing or failed native Maven validation")
    return {"platform": platform, "sha": sha, "build": build, "run_id": run_id, **counts}


def verify(evidence, sha, build, run_id):
    by_platform = {}
    fields = {"platform", "sha", "build", "run_id", *COUNTS}
    for row in evidence:
        if not isinstance(row, dict) or set(row) != fields:
            raise ValueError("Invalid native release evidence fields")
        platform = row["platform"]
        if platform not in PLATFORMS or platform in by_platform:
            raise ValueError("Duplicate or invalid native platform")
        if (row["sha"], row["build"], row["run_id"]) != (sha, build, run_id):
            raise ValueError("Native release evidence does not match exact release run")
        if any(type(row[name]) is not int or row[name] < 0 for name in COUNTS):
            raise ValueError("Invalid native test counts")
        if (row["cases"] != sum(row[n] for n in COUNTS[1:]) or not row["passed"]
                or row["failures"] or row["errors"]):
            raise ValueError("Native release tests missing or failed")
        by_platform[platform] = row
    if set(by_platform) != set(PLATFORMS):
        raise ValueError("Complete Windows, macOS and Linux evidence required")
    return [by_platform[name] for name in PLATFORMS]


def read_directory(directory):
    files = sorted(directory.glob("*.json"))
    if len(files) != len(PLATFORMS):
        raise ValueError("Expected exactly three release evidence files")
    rows = []
    for file in files:
        if file.is_symlink() or file.stat().st_size > 4096:
            raise ValueError("Invalid release evidence file")
        rows.append(json.loads(file.read_text(encoding="utf-8")))
    return rows


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("--root", type=Path, default=Path("."))
    parser.add_argument("--platform", required=True, choices=PLATFORMS)
    parser.add_argument("--sha", required=True)
    parser.add_argument("--build", required=True)
    parser.add_argument("--run-id", required=True)
    parser.add_argument("--output", type=Path, required=True)
    args = parser.parse_args()
    row = collect(args.root, args.platform, args.sha, args.build, args.run_id)
    args.output.parent.mkdir(parents=True, exist_ok=True)
    args.output.write_text(json.dumps(row, sort_keys=True) + "\n", encoding="utf-8")