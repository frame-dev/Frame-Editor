"""Pure runner tests: no Maven or extension execution."""
import hashlib
import os
from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch

from extension_harness import approved_environment, receipt


class HarnessRunnerTest(unittest.TestCase):
    def test_default_does_not_use_stale_artifact_or_hash(self):
        with patch.dict(os.environ, {"FRAME_HARNESS_JAR": "stale.jar", "FRAME_HARNESS_SHA256": "old"}):
            env = approved_environment(None, None)
        self.assertNotIn("FRAME_HARNESS_JAR", env)
        self.assertNotIn("FRAME_HARNESS_SHA256", env)
        self.assertEqual("true", env["FRAME_HARNESS_REQUIRED"])

    def test_exact_hash_is_required(self):
        with tempfile.TemporaryDirectory() as folder:
            jar = Path(folder) / "candidate.jar"
            jar.write_bytes(b"fixture")
            good = hashlib.sha256(b"fixture").hexdigest()
            with self.assertRaises(ValueError):
                approved_environment(jar, None)
            with self.assertRaises(ValueError):
                approved_environment(None, good)
            with self.assertRaises(ValueError):
                approved_environment(jar, "0" * 64)
            env = approved_environment(jar, good.upper())
            self.assertEqual(good, env["FRAME_HARNESS_SHA256"])
            self.assertEqual(str(jar.resolve()), env["FRAME_HARNESS_JAR"])

    def test_receipts_refuse_absent_failed_or_skipped_tests(self):
        with tempfile.TemporaryDirectory() as folder:
            root = Path(folder)
            report = root / "TEST-ch.framedev.ui.Sample.xml"
            with self.assertRaises(ValueError):
                receipt(root, ("Sample",))
            for attrs in ('tests="0"', 'tests="2" failures="1"', 'tests="2" errors="1"', 'tests="2" skipped="1"'):
                report.write_text(f"<testsuite {attrs}/>")
                with self.assertRaises(ValueError):
                    receipt(root, ("Sample",))
            report.write_text('<testsuite tests="2" failures="0" errors="0" skipped="0"/>')
            self.assertEqual(2, receipt(root, ("Sample",)))


if __name__ == "__main__":
    unittest.main()
