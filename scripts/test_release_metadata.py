"""Regression tests for the private release gate."""
import tempfile
import unittest
from unittest.mock import patch
import zipfile
from pathlib import Path

import release_metadata as release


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
    def test_complete_release(self):
        native, _, required = release.validate_assets(self.assets())
        self.assertEqual(4, len(native))
        self.assertEqual(len(release.extension_names()) + 6, len(required))

    def test_notes_use_public_tag_instead_of_draft_asset_links(self):
        assets = self.assets()
        for asset in assets:
            asset["url"] = "https://github.com/frame-dev/Frame-Editor/releases/download/untagged-draft/" + asset["name"]
        with patch.object(release.subprocess, "run") as git:
            git.return_value.stdout = ""
            body, sums = release.notes(assets, "1.0.0", "16", "a" * 40, "frame-dev/Frame-Editor", "https://github.com/frame-dev/Frame-Editor/actions/runs/1")
        self.assertNotIn("untagged-draft", body)
        self.assertIn("/releases/download/v1.0.0-build.16/FrameEditor-Windows-x64.zip", body)
        self.assertIn("/releases/download/v1.0.0-build.16/FrameEditor-Language-Extensions.zip", body)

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
                    "id=frame-sample-lsp\nversion=1.1.0\nauthor=Example\nminFrameVersion=1.0.2\nmaxFrameVersion=2.0.0\nminApiVersion=1\nmaxApiVersion=2\n")
                archive.writestr("META-INF/services/ch.framedev.extensions.FrameExtension", "example.Extension")
            output = Path(temp) / "stage"
            with patch.object(release, "extension_modules", return_value=[(folder, artifact, "1.1.0")]):
                release.stage_extensions(output)
            entry = json.loads((output / "FrameEditor-Extensions.json").read_text())["extensions"][0]
            self.assertEqual(entry["asset"], artifact + ".jar")
            self.assertEqual(entry["sha256"], hashlib.sha256(jar.read_bytes()).hexdigest())
            with zipfile.ZipFile(output / "FrameEditor-Language-Extensions.zip") as archive:
                self.assertEqual(archive.namelist(), [artifact + ".jar"])

    def test_incomplete_native_archive(self):
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory) / "FrameEditor-Windows-x64.zip"
            with zipfile.ZipFile(path, "w") as archive:
                archive.writestr("FrameEditor/FrameEditor.exe", b"test")
            with self.assertRaisesRegex(ValueError, "missing"):
                release.verify_archive(path)


if __name__ == "__main__":
    unittest.main()
