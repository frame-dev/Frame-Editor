"""Small, sanitized release receipts from completed Maven test reports."""
import argparse
import json
import re
from pathlib import Path
from xml.etree import ElementTree as ET

PLATFORMS = ("Windows", "macOS", "Linux")
GROUPS = ("core", "extensions", "examples")
FIELDS = ("tests", "passed", "failures", "errors", "skipped")


def summarize(reports, root):
    totals = dict.fromkeys(FIELDS, 0)
    for report in reports:
        if report.is_symlink() or not report.resolve().is_relative_to(root.resolve()):
            raise ValueError("Test report outside checkout")
        if report.stat().st_size > 16 * 1024 * 1024:
            raise ValueError("Oversized test report")
        suite = ET.parse(report).getroot()
        if suite.tag != "testsuite":
            raise ValueError("Invalid Surefire report")
        values = {k: int(suite.attrib[k]) for k in ("tests", "failures", "errors", "skipped")}
        values["passed"] = values["tests"] - values["failures"] - values["errors"] - values["skipped"]
        if min(values.values()) < 0 or values["tests"] != len(suite.findall("testcase")):
            raise ValueError("Inconsistent Surefire test counts")
        for key in FIELDS:
            totals[key] += values[key]
    return totals


def collect(root, platform, sha, run_id, build):
    if platform not in PLATFORMS:
        raise ValueError("Unexpected platform")
    receipt = {"schema": 1, "platform": platform, "sha": sha, "run_id": str(run_id), "build": str(build),
               "groups": {
                   "core": summarize(sorted(root.glob("target/surefire-reports/TEST-*.xml")), root),
                   "extensions": summarize(sorted(root.glob("extensions/*/target/surefire-reports/TEST-*.xml")), root),
                   "examples": summarize(sorted(root.glob("examples/*/target/surefire-reports/TEST-*.xml")), root),
               }}
    validate_receipt(receipt, platform, sha, run_id, build)
    return receipt


def validate_receipt(receipt, platform, sha, run_id, build):
    if (receipt.get("schema") != 1 or receipt.get("platform") != platform
            or receipt.get("sha") != sha or receipt.get("run_id") != str(run_id)
            or receipt.get("build") != str(build)):
        raise ValueError(f"Stale or mismatched validation receipt: {platform}")
    groups = receipt.get("groups", {})
    if set(groups) != set(GROUPS):
        raise ValueError(f"Incomplete validation receipt: {platform}")
    for group, values in groups.items():
        if set(values) != set(FIELDS) or any(type(v) is not int or v < 0 for v in values.values()):
            raise ValueError(f"Invalid test counts: {platform}/{group}")
        if values["tests"] != sum(values[k] for k in FIELDS if k != "tests"):
            raise ValueError(f"Inconsistent test counts: {platform}/{group}")
        if values["failures"] or values["errors"]:
            raise ValueError(f"Failed tests in validation receipt: {platform}/{group}")
        if (group != "examples" or platform == "Linux") and values["passed"] < 1:
            raise ValueError(f"Missing passing tests: {platform}/{group}")
    return receipt


def load_receipts(directory, sha, run_id, build):
    expected = {f"validation-{platform}.json" for platform in PLATFORMS}
    actual = {p.name for p in directory.glob("validation-*.json")}
    if actual != expected:
        raise ValueError("All three platform validation receipts are required")
    result = []
    for platform in PLATFORMS:
        path = directory / f"validation-{platform}.json"
        if path.is_symlink() or path.stat().st_size > 65536:
            raise ValueError("Unsafe validation receipt")
        result.append(validate_receipt(json.loads(path.read_text(encoding="utf-8")), platform, sha, run_id, build))
    return result


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--root", type=Path, default=Path("."))
    parser.add_argument("--platform", choices=PLATFORMS, required=True)
    parser.add_argument("--sha", required=True)
    parser.add_argument("--run-id", required=True)
    parser.add_argument("--build", required=True)
    parser.add_argument("--output", type=Path, required=True)
    args = parser.parse_args()
    receipt = collect(args.root, args.platform, args.sha, args.run_id, args.build)
    args.output.parent.mkdir(parents=True, exist_ok=True)
    args.output.write_text(json.dumps(receipt, sort_keys=True) + "\n", encoding="utf-8")


if __name__ == "__main__":
    main()
