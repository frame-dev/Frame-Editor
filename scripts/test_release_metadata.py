"""Regression tests for the private release gate."""
import tempfile
import unittest
from unittest.mock import patch
import zipfile
from pathlib import Path

import release_metadata as release
import release_evidence


class ReleaseGateTest(unittest.TestCase):
    def assets(self):
        names = release.extension_names() | {
            "FrameEditor-Windows-x64.zip", "FrameEditor-macOS-arm64.zip",
            "FrameEditor-Linux-x86_64.zip", "FrameEditor-Linux-x86_64.tar.gz",
            "FrameEditor-Language-Extensions.zip", "FrameEditor-Extensions.json",
        }
        return [{"name": name, "state": "uploaded", "size": 10, "digest": "sha256:" + "a" * 64}
                for name in names]

    def test_changelog_excludes_previous_release(self):
        value = "# Changelog\n\n## Current development build\n\n### IDE\n- New feature\n\n## Build 11\n- Old feature"
        self.assertEqual("### IDE\n- New feature", release.current_changelog(value))
    def test_validation_build_uses_matching_published_notes(self):
        text = "## Frame Editor 1.0.5 (Build 31)\nNotes\n## Frame Editor 1.0.5 (Build 9)\nOlder\n## Frame Editor 1.0.4 (Build 99)"
        self.assertEqual("31", release.validation_build(text, "1.0.5", "32"))
        with self.assertRaisesRegex(ValueError, "No matching"):
            release.validation_build(text, "1.0.6", "32")
        self.assertEqual("32", release.validation_build("## Current development build (1.0.6)\nNew", "1.0.6", "32"))

    def test_complete_release(self):
        native, _, required = release.validate_assets(self.assets())
        self.assertEqual(4, len(native))
        self.assertEqual(len(release.extension_names()) + 6, len(required))

    def evidence(self):
        return [{"platform": name, "sha": "a" * 40, "build": "16", "run_id": "1",
                 "cases": 12, "passed": 11, "failures": 0, "errors": 0, "skipped": 1}
                for name in release_evidence.PLATFORMS]

    def make_notes(self, assets=None, evidence=None, changelog=None):
        return release.notes(self.assets() if assets is None else assets, "1.0.6", "16", "a" * 40,
                             "frame-dev/Frame-Editor", "https://github.com/frame-dev/Frame-Editor/actions/runs/1",
                             self.evidence() if evidence is None else evidence,
                             "## Current development build (1.0.6)\n- New change\n## Frame Editor 1.0.5\n- Old change" if changelog is None else changelog)

    def test_notes_use_public_tag_instead_of_draft_asset_links(self):
        assets = self.assets()
        for asset in assets:
            asset["url"] = "https://github.com/frame-dev/Frame-Editor/releases/download/untagged-draft/" + asset["name"]
        body, sums = self.make_notes(assets)
        self.assertNotIn("untagged-draft", body)
        self.assertIn("/releases/download/v1.0.6-build.16/FrameEditor-Windows-x64.zip", body)
        self.assertIn("/releases/download/v1.0.6-build.16/FrameEditor-Language-Extensions.zip", body)
        self.assertIn("| Windows | 12 | 11 | 1 | 0 |", body)
        self.assertIn("| Size |", body)
        self.assertIn("10 B", body)
        self.assertIn("SHA256SUMS.txt", body)
        self.assertIn("ROADMAP-1.0.6.md", body)
        self.assertIn("New change", body)
        self.assertNotIn("Old change", body)
        self.assertEqual(len(self.assets()), len(sums.splitlines()))

    def test_notes_reject_missing_mismatched_or_failed_native_evidence(self):
        with self.assertRaisesRegex(ValueError, "Complete"):
            self.make_notes(evidence=self.evidence()[:2])
        for mutation in ({"sha": "b"*40}, {"run_id":"2"}, {"build":"17"}, {"failures":1}, {"passed":0}, {"cases":99}):
            altered = self.evidence()
            altered[0].update(mutation)
            with self.assertRaises(ValueError):
                self.make_notes(evidence=altered)
        with self.assertRaisesRegex(ValueError, "Matching"):
            self.make_notes(changelog="## Current development build (1.0.5)\n- Old change")

    def test_evidence_collects_only_aggregate_counts_from_exact_checkout(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            reports = root / "target" / "surefire-reports"
            reports.mkdir(parents=True)
            report = reports / "TEST-fixture.xml"
            report.write_text('<testsuite tests="2" failures="0" errors="0" skipped="1"><testcase name="private-name"/><testcase><skipped/></testcase>'
                              '<system-out>private token</system-out></testsuite>', encoding="utf-8")
            for group in ("extensions/fixture", "examples/fixture"):
                folder = root / group / "target/surefire-reports"
                folder.mkdir(parents=True)
                (folder / "TEST-fixture.xml").write_text('<testsuite tests="1" failures="0" errors="0" skipped="0"><testcase/></testsuite>',encoding="utf-8")
            with patch.object(release_evidence.subprocess, "run") as git:
                git.return_value.stdout = "a"*40 + "\n"
                row = release_evidence.collect(root,"Linux","a"*40,"16","1")
                self.assertEqual(4,row["cases"])
                self.assertEqual(3,row["passed"])
                self.assertEqual(1,row["skipped"])
                self.assertNotIn("private",str(row))
                report.write_text('<testsuite tests="1" failures="1" errors="0" skipped="0"><testcase><failure/></testcase></testsuite>',encoding="utf-8")
                with self.assertRaisesRegex(ValueError,"Failed tests"):
                    release_evidence.collect(root,"Linux","a"*40,"16","1")
                git.return_value.stdout = "b"*40
                with self.assertRaisesRegex(ValueError,"does not match"):
                    release_evidence.collect(root,"Linux","a"*40,"16","1")

    def test_missing_extension(self):
        missing = next(iter(release.extension_names()))
        assets = [a for a in self.assets() if a["name"] != missing]
        with self.assertRaisesRegex(ValueError, "Missing release assets"):
            release.validate_assets(assets)

    def test_missing_digest(self):
        assets = self.assets()
        assets[0]["digest"] = None
        with self.assertRaisesRegex(ValueError, "Missing release checksum"):
            release.validate_assets(assets)

    def test_native_archive_requires_application_license(self):
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory) / "FrameEditor-Windows-x64.zip"
            required = ["FrameEditor/FrameEditor.exe", "FrameEditor/runtime/bin/java.exe",
                        "FrameEditor/runtime/bin/javac.exe", "FrameEditor/app/FrameEditor.jar",
                        "FrameEditor/THIRD-PARTY-NOTICES.txt"]
            with zipfile.ZipFile(path, "w") as archive:
                for name in required:
                    archive.writestr(name, b"test")
            with self.assertRaisesRegex(ValueError, "LICENSE.txt"):
                release.verify_archive(path)
            with zipfile.ZipFile(path, "a") as archive:
                archive.writestr("FrameEditor/LICENSE.txt", b"Frame Editor License")
            release.verify_archive(path)

    def test_stage_stable_extension_artifacts_and_index(self):
        import hashlib
        import json
        with tempfile.TemporaryDirectory() as temp:
            folder = Path(temp) / "module"
            target = folder / "target"
            target.mkdir(parents=True)
            artifact = "frame-sample-lsp"
            jar = target / (artifact + "-1.1.0.jar")
            with zipfile.ZipFile(jar, "w") as archive:
                archive.writestr("META-INF/frame-editor/extension.properties",
                    "id=frame-sample-lsp\nversion=1.1.0\nauthor=Example\nminFrameVersion=1.0.2\nmaxFrameVersion=2.0.0\nminApiVersion=1\nmaxApiVersion=2\ncategory=languages\ndescription=Sample language\ndependencies=frame-other-lsp:1.0.0:2.0.0\noptionalDependencies=frame-tool:0.0.1:1.0.0\n")
                archive.writestr("META-INF/services/ch.framedev.extensions.FrameExtension", "example.Extension")
            output = Path(temp) / "stage"
            with patch.object(release, "extension_modules", return_value=[(folder, artifact, "1.1.0")]):
                release.stage_extensions(output)
            entry = json.loads((output / "FrameEditor-Extensions.json").read_text())["extensions"][0]
            self.assertEqual(entry["asset"], artifact + ".jar")
            self.assertEqual(entry["sha256"], hashlib.sha256(jar.read_bytes()).hexdigest())
            self.assertEqual("languages", entry["category"])
            self.assertEqual("Sample language", entry["description"])
            self.assertEqual("frame-other-lsp:1.0.0:2.0.0", entry["dependencies"])
            self.assertEqual("frame-tool:0.0.1:1.0.0", entry["optionalDependencies"])
            with zipfile.ZipFile(output / "FrameEditor-Language-Extensions.zip") as archive:
                self.assertEqual(archive.namelist(), [artifact + ".jar"])

    def test_every_official_source_has_catalog_category_and_description(self):
        modules = release.extension_modules()
        self.assertEqual(20, len(modules))
        for folder, artifact, _ in modules:
            text = (folder / "src/main/resources/META-INF/frame-editor/extension.properties").read_text(encoding="utf-8")
            fields = dict(line.split("=", 1) for line in text.splitlines() if line and not line.startswith(("#", "!")))
            self.assertEqual(artifact, fields["id"])
            self.assertTrue(fields["category"])
            self.assertTrue(fields["description"])
            release.validate_catalog_metadata(fields)
    def test_optional_catalog_metadata_rejects_invalid_and_duplicate_dependencies(self):
        base = {"id": "frame-sample", "category": "tools", "dependencies": "frame-core:1.0.0:2.0.0"}
        release.validate_catalog_metadata(base)
        for fields in ({"category": "<html>"}, {"description": "bad\ntext"}, {"dependencies": "frame-sample:1.0.0:2.0.0"},
                       {"dependencies": "frame-core:2.0.0:1.0.0"}, {"optionalDependencies": "frame-core:1.0.0:2.0.0"}):
            with self.assertRaises(ValueError):
                release.validate_catalog_metadata(dict(base, **fields))
    def test_upcoming_ai_extension_floors_and_host_range(self):
        metadata = {"minFrameVersion": "1.0.4", "maxFrameVersion": "2.0.0",
                    "minApiVersion": "1", "maxApiVersion": "2"}
        for artifact in ("frame-codex", "frame-copilot"):
            with self.assertRaisesRegex(ValueError, "requires minFrameVersion=1.0.5"):
                release.validate_extension_compatibility(artifact, metadata, "1.0.4")
            with self.assertRaisesRegex(ValueError, "requires minFrameVersion=1.0.5"):
                release.validate_extension_compatibility(artifact, metadata, "1.0.5")
            future = dict(metadata, minFrameVersion="1.0.5")
            with self.assertRaisesRegex(ValueError, "does not support Frame"):
                release.validate_extension_compatibility(artifact, future, "1.0.4")
            release.validate_extension_compatibility(artifact, future, "1.0.5")
            with self.assertRaisesRegex(ValueError, "does not support Frame"):
                release.validate_extension_compatibility(artifact, future, "2.0.0")
            with self.assertRaisesRegex(ValueError, "current extension API 1"):
                release.validate_extension_compatibility(artifact, dict(future, minApiVersion="2"), "1.0.5")
        # Existing non-AI extensions without new required API keep older compatibility.
        release.validate_extension_compatibility("frame-python-lsp", metadata, "1.0.5")

    def test_incomplete_native_archive(self):
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory) / "FrameEditor-Windows-x64.zip"
            with zipfile.ZipFile(path, "w") as archive:
                archive.writestr("FrameEditor/FrameEditor.exe", b"test")
            with self.assertRaisesRegex(ValueError, "missing"):
                release.verify_archive(path)


if __name__ == "__main__":
    unittest.main()
