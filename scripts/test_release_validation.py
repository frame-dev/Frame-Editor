"""Test receipt completeness, privacy and run binding without publishing anything."""
import json
import tempfile
import unittest
from pathlib import Path
import release_validation as validation


def report(root, relative, failures=0, skipped=0):
    path = root / relative / "TEST-example.xml"
    path.parent.mkdir(parents=True, exist_ok=True)
    result = "<failure>PRIVATE</failure>" if failures else "<skipped/>" if skipped else ""
    path.write_text(
        f'<testsuite tests="2" failures="{failures}" errors="0" skipped="{skipped}">'
        f'<testcase name="PRIVATE"/><testcase name="other">{result}</testcase>'
        '<system-out>PRIVATE</system-out></testsuite>', encoding="utf-8")


class ReleaseValidationTest(unittest.TestCase):
    def fixture(self, root, platform):
        report(root, "target/surefire-reports", skipped=1)
        report(root, "extensions/sample/target/surefire-reports")
        if platform == "Linux":
            report(root, "examples/sample/target/surefire-reports")
        return validation.collect(root, platform, "a"*40, "31", "15")

    def test_counts_and_no_sensitive_content(self):
        with tempfile.TemporaryDirectory() as temp:
            receipt = self.fixture(Path(temp), "Linux")
            self.assertEqual({"tests": 2, "passed": 1, "failures": 0, "errors": 0, "skipped": 1}, receipt["groups"]["core"])
            self.assertNotIn("PRIVATE", json.dumps(receipt))
            self.assertEqual(2, receipt["groups"]["examples"]["passed"])

    def test_missing_and_failed_reports_fail_closed(self):
        with tempfile.TemporaryDirectory() as temp:
            root = Path(temp)
            report(root, "target/surefire-reports")
            with self.assertRaisesRegex(ValueError, "Missing passing"):
                validation.collect(root, "Windows", "a"*40, "31", "15")
            report(root, "extensions/sample/target/surefire-reports", failures=1)
            with self.assertRaisesRegex(ValueError, "Failed tests"):
                validation.collect(root, "Windows", "a"*40, "31", "15")

    def test_three_receipts_bound_to_run_commit_and_build(self):
        with tempfile.TemporaryDirectory() as temp:
            root = Path(temp)
            for platform in validation.PLATFORMS:
                fixture = root / platform
                receipt = self.fixture(fixture, platform)
                (root / f"validation-{platform}.json").write_text(json.dumps(receipt), encoding="utf-8")
            self.assertEqual(3, len(validation.load_receipts(root, "a"*40, "31", "15")))
            for sha, run, build in [("b"*40,"31","15"),("a"*40,"32","15"),("a"*40,"31","16")]:
                with self.assertRaisesRegex(ValueError, "Stale"):
                    validation.load_receipts(root, sha, run, build)
            (root / "validation-Linux.json").unlink()
            with self.assertRaisesRegex(ValueError, "All three"):
                validation.load_receipts(root, "a"*40, "31", "15")


if __name__ == "__main__":
    unittest.main()
