"""Check that CI failure summaries omit arbitrary test output and secrets."""
import tempfile
import unittest
from pathlib import Path
from ci_test_summary import fail_summary


class FailureSummaryTest(unittest.TestCase):
    def test_redacts_inputs_and_reports_failure(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            reports = root / "extension" / "target" / "surefire-reports"
            reports.mkdir(parents=True)
            (reports / "TEST-example.xml").write_text(
                '<testsuite><properties><property name="token" value="PRIVATE"/></properties>'
                '<testcase classname="ch.framedev.ExampleTest" name="testEdit(secret-input)" time="0.25">'
                '<failure type="org.opentest4j.AssertionFailedError" message="private-source">'
                'secret-input\n at ch.framedev.ExampleTest.testEdit(ExampleTest.java:32)</failure>'
                '<system-out>PRIVATE</system-out></testcase>'
                '<testcase classname="ch.framedev.ExampleTest" name="healthy" time="0.01"/>'
                '</testsuite>', encoding="utf-8")
            report = fail_summary(root)
            self.assertIn("ch.framedev.ExampleTest.testEdit", report)
            self.assertIn("AssertionFailedError", report)
            self.assertIn("0.25s", report)
            self.assertIn("ExampleTest.java:32", report)
            for private in ("PRIVATE", "private-source", "secret-input", "healthy"):
                self.assertNotIn(private, report)

    def test_missing_or_malformed_report(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            reports = root / "target" / "surefire-reports"
            reports.mkdir(parents=True)
            (reports / "TEST-bad.xml").write_text("<", encoding="utf-8")
            report = fail_summary(root)
            self.assertIn("No completed failed", report)
            self.assertIn("1 unreadable", report)


if __name__ == "__main__":
    unittest.main()
