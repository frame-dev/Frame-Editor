"""Opt-in local feedback, never a replacement for the native release matrix."""
from __future__ import annotations

import argparse
import os
from pathlib import Path
import subprocess
import sys
import time
import uuid
import xml.etree.ElementTree as ET

ROOT = Path(__file__).resolve().parents[1]
PACKAGE = "ch.framedev."
BASE = (
    PACKAGE + "editor.LspEditsTest",
    PACKAGE + "editor.SourceFormatterTest",
    PACKAGE + "syntax.CustomLanguageTokenTest",
    PACKAGE + "ui.DoubleShiftGestureTest",
)
# Explicit coverage only. Expand after reviewing the affected behavior and
# reproducing the tests on the native matrix. Mixed suites retain isolated forks.
AREAS = {
    "editor/LspEdits.java": ("editor.LspEditsTest", "editor.CompletionPresentationTest"),
    "editor/SourceFormatter.java": ("editor.SourceFormatterTest", "ui.CoreFormatterEditorTest"),
    "syntax/Language.java": ("syntax.CustomLanguageTokenTest", "editor.SyntaxFormatsTest", "ui.ExtensionSyntaxTest"),
    "ui/DoubleShiftGesture.java": ("ui.DoubleShiftGestureTest", "ui.CommandPaletteTest"),
    "ui/ExtensionMetadata.java": ("ui.ExtensionMetadataTest", "ui.OfficialExtensionUpdatesTest"),
    "config/NativeServerCatalog.java": ("config.NativeServerCatalogTest", "config.ManagedLanguageServersTest"),
}
PREFIX = "src/main/java/ch/framedev/"
TEST_PREFIX = "src/test/java/"
POLICY = {"scripts/fast_validate.py", "scripts/test_fast_validate.py", "scripts/test_test_scheduling.py"}


def git(*args: str, root: Path = ROOT) -> bytes:
    return subprocess.check_output(["git", *args], cwd=root)


def changed_paths(base: str, root: Path = ROOT) -> set[str]:
    commit = git("rev-parse", "--verify", "--end-of-options", base + "^{commit}", root=root).decode().strip()
    # --no-renames reports both sides of renames; a deleted source cannot silently
    # vanish from the selection. Include staged, working-tree and untracked files.
    tracked = git("diff", "--no-renames", "--name-only", "-z", commit, "--", root=root)
    untracked = git("ls-files", "--others", "--exclude-standard", "-z", root=root)
    return {part.decode("utf-8") for part in (tracked + untracked).split(b"\0") if part}


def selection(paths: set[str]) -> tuple[set[str], set[str]]:
    tests = set(BASE)
    unknown = set()
    test_sources = {TEST_PREFIX + n.replace(".", "/") + ".java": n for n in
                    set(BASE) | {PACKAGE + t for v in AREAS.values() for t in v}}
    for path in paths:
        if path in POLICY or (path.startswith(("docs/", "roadmaps/")) and path.endswith((".md", ".csv"))) or path == "README.md":
            continue
        if path.startswith(PREFIX) and path[len(PREFIX):] in AREAS:
            tests.update(PACKAGE + t for t in AREAS[path[len(PREFIX):]])
        elif path in test_sources:
            tests.add(test_sources[path])
        else:
            unknown.add(path)
    return tests, unknown


def verify_reports(directory: Path, tests: set[str]) -> int:
    count = 0
    for name in sorted(tests):
        report = directory / ("TEST-" + name + ".xml")
        suite = ET.parse(report).getroot()
        if suite.tag != "testsuite" or suite.get("name") != name:
            raise ValueError(f"Unexpected report for {name}")
        total = int(suite.attrib["tests"])
        if total < 1 or any(int(suite.attrib[k]) != 0 for k in ("failures", "errors", "skipped")):
            raise ValueError(f"Required test suite incomplete or failed: {name}")
        count += total
    return count


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--base", default="HEAD", help="Commit to compare staged/unstaged/untracked changes against")
    parser.add_argument("--plan", action="store_true", help="Print selected classes without running tests")
    parser.add_argument("--smoke", action="store_true", help="Run only baseline feedback; does not establish coverage for changes")
    args = parser.parse_args()
    try:
        if args.smoke:
            tests, unknown = set(BASE), set()
            print("SMOKE ONLY: changed-area coverage is not checked.", flush=True)
        else:
            paths = changed_paths(args.base)
            tests, unknown = selection(paths)
        if unknown:
            print("Full native validation required; no reviewed fast coverage for:", file=sys.stderr)
            for path in sorted(unknown):
                print("  " + path, file=sys.stderr)
            return 2
        for name in tests:
            if not (ROOT / (TEST_PREFIX + name.replace(".", "/") + ".java")).is_file():
                raise ValueError(f"Missing selected test source: {name}")
        print("Fast feedback only; full native release validation is still required.", flush=True)
        print("Selected classes: " + ", ".join(sorted(tests)), flush=True)
        if args.plan:
            return 0
        start = time.monotonic()
        subprocess.run([sys.executable, "-B", str(ROOT / "scripts/test_fast_validate.py")], cwd=ROOT, check=True)
        subprocess.run([sys.executable, "-B", str(ROOT / "scripts/test_test_scheduling.py")], cwd=ROOT, check=True)
        # Unique build directory means old reports or the user's real profile
        # can never make this run pass. Maven's default per-class fork stays intact.
        build = ROOT / "target" / ("fast-validation-" + uuid.uuid4().hex)
        maven = "mvn.cmd" if os.name == "nt" else "mvn"
        subprocess.run([maven, "-B", "-Dframe.build.directory=" + str(build),
                        "-Dtest=" + ",".join(sorted(tests)), "test"],
                       cwd=ROOT, check=True)
        count = verify_reports(build / "surefire-reports", tests)
        label = "SMOKE PASSED (not full coverage)" if args.smoke else "FAST VALIDATION PASSED"
        print(f"{label}: {count} tests, {time.monotonic()-start:.2f}s; no release performed.")
        return 0
    except (OSError, subprocess.CalledProcessError, ValueError, KeyError, ET.ParseError) as exc:
        print(f"Fast validation failed: {exc}", file=sys.stderr)
        return 1


if __name__ == "__main__":
    raise SystemExit(main())
