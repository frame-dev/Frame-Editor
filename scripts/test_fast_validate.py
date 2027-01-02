"""Policy regressions for changed-area fast feedback; no actual build required."""
import tempfile
import unittest
from pathlib import Path
import subprocess

from fast_validate import BASE, selection, verify_reports, changed_paths


class FastValidationTest(unittest.TestCase):
    def test_docs_and_baseline(self):
        tests, unknown = selection({"roadmaps/ROADMAP-1.0.6.md", "docs/EXTENSION-API.md", "README.md"})
        self.assertEqual(set(BASE), tests)
        self.assertFalse(unknown)

    def test_changed_source_includes_area_regression(self):
        tests, unknown = selection({"src/main/java/ch/framedev/editor/LspEdits.java"})
        self.assertIn("ch.framedev.editor.CompletionPresentationTest", tests)
        self.assertFalse(unknown)
        self.assertTrue(set(BASE) <= tests)

    def test_unreviewed_change_is_not_covered(self):
        for path in ["pom.xml", ".github/workflows/desktop.yml", "src/main/java/ch/framedev/ui/Editor.java",
                     "src/main/resources/settings.yml", "extensions/codex/pom.xml", "docs/new.java"]:
            self.assertEqual({path}, selection({path})[1])

    def test_unknown_does_not_disappear_with_known_change(self):
        tests, unknown = selection({"src/main/java/ch/framedev/ui/DoubleShiftGesture.java", "pom.xml"})
        self.assertIn("ch.framedev.ui.CommandPaletteTest", tests)
        self.assertEqual({"pom.xml"}, unknown)

    def test_changed_paths_includes_dirty_staged_untracked_and_deleted(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            def git(*args):
                subprocess.run(["git", *args], cwd=root, check=True, capture_output=True)
            git("init")
            git("config", "user.email", "fixture@example.invalid")
            git("config", "user.name", "Fixture")
            for name in ["dirty", "staged", "deleted"]:
                (root / name).write_text("old", encoding="utf-8")
            git("add", ".")
            git("commit", "-m", "fixture")
            (root / "dirty").write_text("new", encoding="utf-8")
            (root / "staged").write_text("new", encoding="utf-8")
            git("add", "staged")
            (root / "deleted").unlink()
            (root / "untracked").write_text("new", encoding="utf-8")
            self.assertEqual({"dirty", "staged", "deleted", "untracked"}, changed_paths("HEAD", root))

    def test_missing_report_fails(self):
        with tempfile.TemporaryDirectory() as directory:
            with self.assertRaises(FileNotFoundError):
                verify_reports(Path(directory), {"example.Required"})

    def test_empty_skipped_failed_reports_fail(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            report = root / "TEST-example.Required.xml"
            for tests, failures, errors, skipped in [(0, 0, 0, 0), (1, 0, 0, 1), (1, 1, 0, 0), (1, 0, 1, 0)]:
                report.write_text(f'<testsuite name="example.Required" tests="{tests}" failures="{failures}" errors="{errors}" skipped="{skipped}"/>', encoding="utf-8")
                with self.assertRaises(ValueError):
                    verify_reports(root, {"example.Required"})
            report.write_text('<testsuite name="example.Required" tests="3" failures="0" errors="0" skipped="0"/>', encoding="utf-8")
            self.assertEqual(3, verify_reports(root, {"example.Required"}))


if __name__ == "__main__":
    unittest.main()
