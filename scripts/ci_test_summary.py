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


def timing_summary(root):
    """Aggregate the fresh CI reports; never include inputs, output or paths."""
    classes = {}
    methods = []
    passed = failed = errors = skipped = malformed = 0
    for report in sorted(root.glob("**/target/surefire-reports/TEST-*.xml")):
        if not report.resolve().is_relative_to(root.resolve()) or report.is_symlink():
            continue
        try:
            if report.stat().st_size > 16 * 1024 * 1024:
                malformed += 1
                continue
            document = ET.parse(report)
        except (ET.ParseError, OSError):
            malformed += 1
            continue
        for case in document.iter("testcase"):
            if case.find("skipped") is not None:
                skipped += 1
                continue
            if case.find("failure") is not None:
                failed += 1
            elif case.find("error") is not None:
                errors += 1
            else:
                passed += 1
            name = safe_qualified(case.get("classname"))
            method = re.match(r"^[A-Za-z_$][A-Za-z0-9_$]*", case.get("name", ""))
            method = method.group(0) if method and len(method.group(0)) <= 100 else "unknown"
            duration = case.get("time", "")
            if not re.fullmatch(r"\d{1,7}(?:\.\d{1,6})?", duration):
                continue
            seconds = float(duration)
            count, elapsed = classes.get(name, (0, 0.0))
            classes[name] = (count + 1, elapsed + seconds)
            methods.append((seconds, name, method))
    total = passed + failed + errors + skipped
    lines = ["## Maven test timings (sanitized)", "",
             f"Reported cases: {total}; passed {passed}; failed {failed}; errors {errors}; skipped {skipped}.",
             "", "Summed testcase durations, not CI wall-clock time. Parameterized inputs and raw output omitted.", "",
             "| Slowest classes | Timed cases | Seconds |", "| --- | ---: | ---: |"]
    for name, (count, seconds) in sorted(classes.items(), key=lambda item: (-item[1][1], item[0]))[:15]:
        lines.append(f"| `{name}` | {count} | {seconds:.3f} |")
    lines.extend(["", "| Slowest test methods | Seconds |", "| --- | ---: |"])
    for seconds, name, method in sorted(methods, key=lambda row: (-row[0], row[1], row[2]))[:15]:
        lines.append(f"| `{name}.{method}` | {seconds:.3f} |")
    if malformed:
        lines.append(f"\n{malformed} unreadable or oversized test reports omitted.")
    if not total:
        lines.append("\nNo completed testcase reports found.")
    lines.append("")
    return "\n".join(lines)



if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("--root", type=Path, default=Path("."))
    parser.add_argument("--output", type=Path, required=True)
    parser.add_argument("--timings", action="store_true")
    args = parser.parse_args()
    with args.output.open("a", encoding="utf-8") as output:
        output.write(timing_summary(args.root) if args.timings else fail_summary(args.root))
