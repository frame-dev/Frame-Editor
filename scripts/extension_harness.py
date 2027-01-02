"""Run the focused, native Frame Extension developer harness. No release CI or real profile."""
from __future__ import annotations

import argparse
import hashlib
import os
from pathlib import Path
import re
import shutil
import subprocess
import sys
import xml.etree.ElementTree as ET

ROOT = Path(__file__).resolve().parents[1]
SUITES = ("ExtensionHarnessTest", "ExtensionCapabilityContractTest", "ExtensionExampleJarLifecycleTest", "ExtensionJarValidatorTest")


def approved_environment(jar: Path | None, fingerprint: str | None) -> dict[str, str]:
    env = dict(os.environ)
    # Never inherit an old selected artifact or trust fingerprint from a previous run.
    for key in ("FRAME_HARNESS_JAR", "FRAME_HARNESS_SHA256"):
        env.pop(key, None)
    env["FRAME_HARNESS_REQUIRED"] = "true"
    if jar is None and fingerprint is None:
        return env
    if jar is None or fingerprint is None or not re.fullmatch(r"[0-9a-fA-F]{64}", fingerprint):
        raise ValueError("--trusted-jar and its exact 64-digit --sha256 must be supplied together")
    if jar.is_symlink() or not jar.is_file() or jar.suffix.lower() != ".jar" or jar.stat().st_size > 256 * 1024 * 1024:
        raise ValueError("Select an ordinary local JAR, at most 256 MiB")
    with jar.open("rb") as source:
        actual = hashlib.file_digest(source, "sha256").hexdigest()
    if actual != fingerprint.lower():
        raise ValueError("JAR fingerprint mismatch: no extension code was run")
    env["FRAME_HARNESS_JAR"] = str(jar.resolve(strict=True))
    env["FRAME_HARNESS_SHA256"] = actual
    return env


def receipt(report_dir: Path, suites: tuple[str, ...] = SUITES) -> int:
    total = 0
    for suite in suites:
        filename = report_dir / f"TEST-ch.framedev.ui.{suite}.xml"
        if not filename.is_file():
            raise ValueError(f"Missing current test receipt: {suite}")
        result = ET.parse(filename).getroot()
        count = int(result.attrib["tests"])
        if not count or any(int(result.attrib.get(key, "0")) for key in ("failures", "errors", "skipped")):
            raise ValueError(f"Test receipt not fully successful: {suite}")
        total += count
    return total


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__, epilog="Explicitly supplied trusted JARs execute with your normal OS account permissions; temporary editor settings are not a sandbox.")
    parser.add_argument("--trusted-jar", type=Path, help="already reviewed local extension artifact to execute in the isolated native editor")
    parser.add_argument("--sha256", help="exact approved artifact SHA-256; mandatory with --trusted-jar")
    parser.add_argument("--maven", help="Maven executable (defaults to mvn on PATH)")
    parser.add_argument("--offline", action="store_true", help="use already cached Maven dependencies only")
    args = parser.parse_args(argv)
    try:
        env = approved_environment(args.trusted_jar, args.sha256)
        executable = shutil.which(args.maven or "mvn")
        if not executable:
            raise ValueError("Maven executable not found; use --maven or set PATH")
        report_dir = ROOT / "target" / "surefire-reports"
        # Remove only these generated test receipts so a stale success cannot count.
        for suite in SUITES:
            (report_dir / f"TEST-ch.framedev.ui.{suite}.xml").unlink(missing_ok=True)
        command = [executable, "-B", "-Dtest=" + ",".join(SUITES), "test"]
        if args.offline:
            command.insert(1, "-o")
        outcome = subprocess.run(command, cwd=ROOT, env=env, check=False)
        if outcome.returncode:
            return outcome.returncode
        total = receipt(report_dir)
        print(f"Native extension harness: {total}/{total} passed, no failures or skips.")
        return 0
    except (OSError, ValueError, ET.ParseError) as error:
        print(f"Extension harness: {error}", file=sys.stderr)
        return 2


if __name__ == "__main__":
    raise SystemExit(main())
