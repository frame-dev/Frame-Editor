import hashlib
import tempfile
import unittest
from pathlib import Path
from compare_workbench import metrics, summarize, sha256


class CompareWorkbenchTest(unittest.TestCase):
    def test_fingerprint_matches_all_bytes(self):
        with tempfile.TemporaryDirectory() as root:
            jar = Path(root) / "fixture.jar"
            data = b"frame-test-asset" * 100_000
            jar.write_bytes(data)
            self.assertEqual(hashlib.sha256(data).hexdigest(), sha256(jar))
    def test_metric_parser_requires_exact_row(self):
        self.assertEqual({"startup_ms": 10.5, "heap_used_mib": 2.0},
                         metrics("note\nPERF startup_ms=10.5 heap_used_mib=2\n", "PERF"))
        for invalid in ("", "PERF broken", "PERF a=1\nPERF a=2"):
            with self.assertRaises(ValueError):
                metrics(invalid, "PERF")

    def test_median_is_separate_for_variants_and_profiles(self):
        rows = []
        for variant, profile, values in (
                ("baseline", "fresh", (9, 1, 3)), ("candidate", "fresh", (4, 2, 8)),
                ("baseline", "reused", (5, 5, 5))):
            rows += [dict(probe="workbench", fixture=1200, variant=variant, profile=profile,
                          metrics={"typing_ms": value}) for value in values]
        result = {(r["variant"], r["profile"]): r["medians"]["typing_ms"] for r in summarize(rows)}
        self.assertEqual({("baseline", "fresh"): 3, ("candidate", "fresh"): 4,
                          ("baseline", "reused"): 5}, result)


if __name__ == "__main__":
    unittest.main()
