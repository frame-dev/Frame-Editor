"""Summarize failed Surefire tests without copying private logs or environment data."""
import argparse
import re
from pathlib import Path
from xml.etree import ElementTree as ET

QUALIFIED = re.compile(r"^[A-Za-z_$][A-Za-z0-9_$]*(?:\.[A-Za-z_$][A-Za-z0-9_$]*)+$")
FRAME = re.compile(r"^\s*at (ch\.framedev\.[A-Za-z0-9_.$]+)\(([A-Za-z0-9_$]+\.java):(\d{1,7})\)", re.M)


def safe_qualified(value):
    return value if value and QUALIFIED.fullmatch(value) and len(value) <= 200 else "unknown"


def fail_summary(root):
    lines = ["## Maven test failures (sanitized)", "",
             "Only test identifiers, exception types, durations and a project stack frame are included.", ""]
    count = 0
    malformed = 0
    for report in sorted(root.glob("**/target/surefire-reports/TEST-*.xml")):
        # Never follow report files or directories outside the checked-out repository.
        if not report.resolve().is_relative_to(root.resolve()) or report.is_symlink():
            continue
        if report.stat().st_size > 16 * 1024 * 1024:
            malformed += 1
            continue
        try:
            document = ET.parse(report)
        except (ET.ParseError, OSError):
            malformed += 1
            continue
        for case in document.iter("testcase"):
            failure = case.find("failure")
            if failure is None:
                failure = case.find("error")
            if failure is None:
                continue
            count += 1
            if count > 100:
                continue
            cls = safe_qualified(case.get("classname"))
            # Parameterized display names may include input data: only show Java method identifier.
            method = re.match(r"^[A-Za-z_$][A-Za-z0-9_$]*", case.get("name", ""))
            method = method.group(0) if method and len(method.group(0)) <= 100 else "unknown"
            kind = safe_qualified(failure.get("type"))
            duration = case.get("time", "")
            duration = duration if re.fullmatch(r"\d{1,7}(?:\.\d{1,6})?", duration) else "?"
            frame = FRAME.search(failure.text or "")
            location = f" — {frame.group(1)} ({frame.group(2)}:{frame.group(3)})" if frame else ""
            lines.append(f"- `{cls}.{method}` — `{kind}` ({duration}s){location}")
    if not count:
        lines.append("No completed failed Surefire testcase reports found; inspect the failing workflow step.")
    if count > 100:
        lines.append(f"- {count - 100} additional failures omitted.")
    if malformed:
        lines.append(f"- {malformed} unreadable or oversized test reports omitted.")
    lines.append("")
    return "\n".join(lines)


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("--root", type=Path, default=Path("."))
    parser.add_argument("--output", type=Path, required=True)
    args = parser.parse_args()
    with args.output.open("a", encoding="utf-8") as output:
        output.write(fail_summary(args.root))
