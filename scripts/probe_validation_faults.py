"""Verify actual quick-check failure paths in a disposable Git worktree only."""
from __future__ import annotations
import os
from pathlib import Path
import subprocess
import sys
import tempfile
import xml.etree.ElementTree as ET

ROOT = Path(__file__).resolve().parents[1]
MARKER = "FRAME_EXPECTED_TEST_FAILURE"


def run(root, *args):
    return subprocess.run([sys.executable, "-B", str(root / "scripts/fast_validate.py"), *args],
                          cwd=root, capture_output=True, text=True, timeout=300)


def main():
    with tempfile.TemporaryDirectory(prefix="frame-fault-probe-") as directory:
        scratch = Path(directory) / "checkout"
        subprocess.run(["git", "worktree", "add", "--detach", str(scratch), "HEAD"], cwd=ROOT, check=True)
        try:
            unknown = scratch / "src/main/resources/frame-fault-probe.txt"
            unknown.write_text("unreviewed fixture", encoding="utf-8")
            result = run(scratch, "--base", "HEAD", "--plan")
            if result.returncode != 2 or "frame-fault-probe.txt" not in result.stderr:
                raise RuntimeError("Unknown-change gate did not fail closed: " + result.stderr)
            unknown.unlink()
            print("FAULT_PROBE unknown changed-area refused (exit 2)", flush=True)
            test = scratch / "src/test/java/ch/framedev/ui/DoubleShiftGestureTest.java"
            original = test.read_text(encoding="utf-8")
            end = original.rfind("}")
            if end < 0: raise ValueError("Unexpected selected test source")
            test.write_text(original[:end] + '\n    @org.junit.jupiter.api.Test void injectedExpectedFailure() { org.junit.jupiter.api.Assertions.fail("' + MARKER + '"); }\n' + original[end:], encoding="utf-8")
            failed = run(scratch, "--smoke")
            reports = list((scratch / "target").glob("fast-validation-*/surefire-reports/TEST-ch.framedev.ui.DoubleShiftGestureTest.xml"))
            if failed.returncode != 1 or len(reports) != 1 or "SMOKE PASSED" in failed.stdout:
                raise RuntimeError("Injected assertion did not block smoke: " + failed.stdout[-2500:] + failed.stderr[-1500:])
            suite = ET.parse(reports[0]).getroot()
            injected = [case.find("failure") for case in suite.findall("testcase") if case.get("name") == "injectedExpectedFailure"]
            if len(injected) != 1 or injected[0] is None or MARKER not in injected[0].get("message", ""):
                raise ValueError("Smoke may have failed for an unrelated reason")
            print("FAULT_PROBE real injected Java assertion rejected (exit 1)", flush=True)
            test.write_text(original, encoding="utf-8")
            valid = run(scratch, "--smoke")
            if valid.returncode or "SMOKE PASSED (not full coverage): 14 tests" not in valid.stdout:
                raise RuntimeError("Restored baseline failed: " + valid.stdout[-2500:] + valid.stderr[-1500:])
            print("FAULT_PROBE restored baseline passed 14 cases", flush=True)
            for script in ("test_release_metadata.py", "test_cleanup_release_drafts.py", "test_ci_test_summary.py", "test_test_scheduling.py"):
                subprocess.run([sys.executable, "-B", str(scratch / "scripts" / script)], cwd=scratch, check=True, timeout=30)
            if subprocess.check_output(["git", "status", "--porcelain"], cwd=scratch).strip():
                raise ValueError("Disposable source not restored")
        finally:
            subprocess.run(["git", "worktree", "remove", "--force", str(scratch)], cwd=ROOT, check=True)
    print("FAULT_PROBE all expected outcomes verified; no release attempted", flush=True)


if __name__ == "__main__":
    main()
