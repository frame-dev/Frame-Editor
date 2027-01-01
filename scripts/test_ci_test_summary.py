"""Check that CI failure summaries omit arbitrary test output and secrets."""
import tempfile
import unittest
from pathlib import Path
from ci_test_summary import fail_summary, timing_summary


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


    def test_timings_sanitized_counts_sorting_and_skips(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            reports = root / "target" / "surefire-reports"
            reports.mkdir(parents=True)
            (reports / "TEST-example.xml").write_text(
                '<testsuite><properties><property name="token" value="PRIVATE"/></properties>'
                '<testcase classname="ch.framedev.SlowTest" name="slow(secret-input)" time="2.5"/>'
                '<testcase classname="ch.framedev.SlowTest" name="another" time="1.0"><error type="Oops">PRIVATE</error></testcase>'
                '<testcase classname="ch.framedev.FastTest" name="fast" time="0.25"><failure message="PRIVATE"/></testcase>'
                '<testcase classname="ch.framedev.FastTest" name="skipped" time="999"><skipped/></testcase>'
                '</testsuite>', encoding="utf-8")
            report = timing_summary(root)
            self.assertIn("Reported cases: 4; passed 1; failed 1; errors 1; skipped 1.", report)
            self.assertIn("| `ch.framedev.SlowTest` | 2 | 3.500 |", report)
            self.assertLess(report.index("SlowTest.slow"), report.index("FastTest.fast"))
            for private in ("PRIVATE", "secret-input", "999.000"):
                self.assertNotIn(private, report)

    def test_timings_missing_or_malformed(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            reports = root / "target" / "surefire-reports"
            reports.mkdir(parents=True)
            (reports / "TEST-bad.xml").write_text("<", encoding="utf-8")
            report = timing_summary(root)
            self.assertIn("No completed testcase reports found", report)
            self.assertIn("1 unreadable", report)



if __name__ == "__main__":
    unittest.main()
