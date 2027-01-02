"""Validate native packages and prepare readable GitHub release notes."""
import argparse
import hashlib
import shutil
import json
import re
import subprocess
import tarfile
import xml.etree.ElementTree as ET
import zipfile
from pathlib import Path
from urllib.parse import quote
import release_evidence

ROOT = Path(__file__).resolve().parent.parent
NS = {"m": "http://maven.apache.org/POM/4.0.0"}


def app_version():
    pom = ET.parse(ROOT / "pom.xml")
    value = pom.findtext("m:version", namespaces=NS)
    release = pom.findtext("m:properties/m:frame.release.version", namespaces=NS)
    if not value or not re.fullmatch(r"\d+\.\d+\.\d+", value):
        raise ValueError("Expected numeric Maven application version in pom.xml")
    if release not in (value, "${project.version}"):
        raise ValueError("POM application version and release version must match")
    return value


def validation_build(changelog, version, run_number):
    """Use real run metadata for a development section; otherwise validate the published fixture."""
    headings = {line.strip() for line in changelog.splitlines() if line.startswith("## ")}
    if f"## Current development build ({version})" in headings:
        return str(run_number)
    pattern = re.compile(r"## Frame Editor " + re.escape(version) + r" \(Build (\d+)\)")
    builds = [int(match.group(1)) for heading in headings if (match := pattern.fullmatch(heading))]
    if not builds:
        raise ValueError(f"No matching development or published changelog for {version}")
    return str(max(builds))


def extension_modules():
    pom = ET.parse(ROOT / "extensions/pom.xml")
    parent = pom.findtext("m:version", namespaces=NS)
    result = []
    for module in pom.findall("m:modules/m:module", NS):
        folder = ROOT / "extensions" / module.text
        xml = ET.parse(folder / "pom.xml")
        artifact = xml.findtext("m:artifactId", namespaces=NS)
        version = xml.findtext("m:version", namespaces=NS) or parent
        if not artifact or not re.fullmatch(r"frame-[a-z0-9-]+", artifact):
            raise ValueError(f"Invalid extension artifact ID: {artifact}")
        if not version or not re.fullmatch(r"\d+\.\d+\.\d+", version):
            raise ValueError(f"Expected independent semantic extension version: {artifact}")
        result.append((folder, artifact, version))
    if len({item[1] for item in result}) != len(result):
        raise ValueError("Duplicate extension ID")
    return result


def extension_names():
    return {artifact + ".jar" for _, artifact, _ in extension_modules()}


# These source modules now require extension/renderer capabilities added after published
# 1.0.4 Build 27. The local 1.0.5 manifests now declare these minimums;
# refuse to stage mislabeled production assets even if built from stale binaries.
REQUIRED_FRAME_FLOORS = {"frame-codex": "1.0.5", "frame-copilot": "1.0.5"}


def _version_tuple(value):
    if not re.fullmatch(r"\d+\.\d+\.\d+", value):
        raise ValueError("Invalid extension Frame version: " + value)
    return tuple(map(int, value.split(".")))


def validate_extension_compatibility(artifact, metadata, host_version):
    minimum = _version_tuple(metadata["minFrameVersion"])
    maximum = _version_tuple(metadata["maxFrameVersion"])
    host = _version_tuple(host_version)
    floor = REQUIRED_FRAME_FLOORS.get(artifact)
    if floor and minimum < _version_tuple(floor):
        raise ValueError(f"{artifact} requires minFrameVersion={floor} or newer; "
                         "finish the coordinated development-version and compatibility update before staging")
    if not minimum <= host < maximum:
        raise ValueError(f"{artifact} does not support Frame {host_version}")
    lower, upper = metadata["minApiVersion"], metadata["maxApiVersion"]
    if not re.fullmatch(r"\d+", lower) or not re.fullmatch(r"\d+", upper) or not int(lower) <= 1 < int(upper):
        raise ValueError(f"{artifact} must support the current extension API 1")


def validate_catalog_metadata(metadata):
    """Match the editor's bounded, optional catalog metadata grammar before staging."""
    category = metadata.get("category", "")
    if category and category not in {"languages", "web", "config", "ai", "formatting", "tools", "other"}:
        raise ValueError("Invalid catalog category")
    description = metadata.get("description", "")
    if len(description) > 500 or any(ord(c) < 32 or 127 <= ord(c) <= 159 for c in description):
        raise ValueError("Invalid catalog description")
    seen = set()
    for key in ("dependencies", "optionalDependencies"):
        raw = metadata.get(key, "").strip()
        if not raw:
            continue
        for token in raw.split(";"):
            parts = token.strip().split(":")
            if (len(parts) != 3 or not re.fullmatch(r"[a-zA-Z0-9][a-zA-Z0-9_.-]{0,127}", parts[0])
                    or parts[0] == metadata["id"] or parts[0] in seen or len(seen) >= 64):
                raise ValueError("Invalid or duplicate declared dependency")
            if any(not re.fullmatch(r"(?:0|[1-9][0-9]{0,8})(?:\.(?:0|[1-9][0-9]{0,8})){2}", version) for version in parts[1:]):
                raise ValueError("Invalid declared dependency version")
            if _version_tuple(parts[1]) >= _version_tuple(parts[2]):
                raise ValueError("Invalid declared dependency range")
            seen.add(parts[0])

def stage_extensions(output):
    """Create stable asset names plus a digest-bound official compatibility index."""
    output.mkdir(parents=True, exist_ok=False)
    entries = []
    host_version = app_version()
    properties = "META-INF/frame-editor/extension.properties"
    required = ("id", "version", "author", "minFrameVersion", "maxFrameVersion",
                "minApiVersion", "maxApiVersion")
    for folder, artifact, version in extension_modules():
        source = folder / "target" / f"{artifact}-{version}.jar"
        name = artifact + ".jar"
        with zipfile.ZipFile(source) as archive:
            metadata = {}
            for line in archive.read(properties).decode("utf-8").splitlines():
                line = line.strip()
                if not line or line.startswith(("#", "!")):
                    continue
                key, sep, value = line.partition("=")
                if not sep:
                    raise ValueError(f"Invalid metadata line in {source.name}")
                metadata[key.strip()] = value.strip()
            if any(not metadata.get(key) for key in required):
                raise ValueError(f"Missing metadata in {source.name}")
            if metadata["id"] != artifact or metadata["version"] != version:
                raise ValueError(f"Maven and extension metadata mismatch: {source.name}")
            validate_extension_compatibility(artifact, metadata, host_version)
            validate_catalog_metadata(metadata)
            if "META-INF/services/ch.framedev.extensions.FrameExtension" not in archive.namelist():
                raise ValueError(f"Missing extension service entry: {source.name}")
            if bad := archive.testzip():
                raise ValueError(f"Invalid JAR CRC: {bad}")
        target = output / name
        shutil.copyfile(source, target)
        sha = hashlib.sha256(target.read_bytes()).hexdigest()
        optional = ("platforms", "architectures", "minJavaVersion", "requiresCapabilities", "declaresCapabilities", "category", "description", "dependencies", "optionalDependencies")
        entries.append({**{key: metadata[key] for key in required + optional if key in metadata}, "asset": name, "sha256": sha})
    entries.sort(key=lambda entry: entry["id"])
    (output / "FrameEditor-Extensions.json").write_text(
        json.dumps({"schema": 1, "extensions": entries}, indent=2) + "\n", encoding="utf-8")
    with zipfile.ZipFile(output / "FrameEditor-Language-Extensions.zip", "w", zipfile.ZIP_DEFLATED) as archive:
        for entry in entries:
            archive.write(output / entry["asset"], entry["asset"])
    print(f"Staged {len(entries)} versioned extensions and compatibility index")


def expected_native(names):
    subsets = [
        [n for n in names if re.fullmatch(r"FrameEditor-Windows-(x64|arm64)\.zip", n)],
        [n for n in names if re.fullmatch(r"FrameEditor-macOS-(arm64|x86_64)\.zip", n)],
        [n for n in names if re.fullmatch(r"FrameEditor-Linux-(x86_64|aarch64)\.zip", n)],
    ]
    if any(len(group) != 1 for group in subsets):
        raise ValueError("Expected exactly one Windows, macOS and Linux ZIP")
    windows, mac, linux = (group[0] for group in subsets)
    tar = linux.removesuffix(".zip") + ".tar.gz"
    if tar not in names:
        raise ValueError("Missing Linux tar.gz matching Linux ZIP")
    return windows, mac, linux, tar


def verify_archive(path):
    if path.name.startswith("FrameEditor-Windows-"):
        needed = {"FrameEditor/FrameEditor.exe", "FrameEditor/runtime/bin/java.exe",
                  "FrameEditor/runtime/bin/javac.exe", "FrameEditor/app/FrameEditor.jar",
                  "FrameEditor/THIRD-PARTY-NOTICES.txt", "FrameEditor/LICENSE.txt"}
    elif path.name.startswith("FrameEditor-macOS-"):
        base = "Frame Editor.app/Contents/"
        needed = {base + "MacOS/Frame Editor", base + "runtime/Contents/Home/bin/java",
                  base + "runtime/Contents/Home/bin/javac", base + "app/FrameEditor.jar",
                  base + "app/THIRD-PARTY-NOTICES.txt", base + "app/LICENSE.txt"}
    elif path.name.startswith("FrameEditor-Linux-"):
        needed = {"FrameEditor/bin/FrameEditor", "FrameEditor/lib/runtime/bin/java",
                  "FrameEditor/lib/runtime/bin/javac", "FrameEditor/lib/app/FrameEditor.jar",
                  "FrameEditor/THIRD-PARTY-NOTICES.txt", "FrameEditor/LICENSE.txt"}
    else:
        raise ValueError(f"Unexpected archive: {path}")
    if path.suffix == ".zip":
        with zipfile.ZipFile(path) as archive:
            names = set(archive.namelist())
            if bad := archive.testzip():
                raise ValueError(f"{path.name}: invalid CRC in {bad}")
    else:
        with tarfile.open(path, mode="r:gz") as archive:
            names = set()
            for member in archive:
                names.add(member.name.removeprefix("./"))
                if member.isfile():
                    with archive.extractfile(member) as stream:
                        while stream.read(1024 * 1024):
                            pass
    if missing := needed - names:
        raise ValueError(f"{path.name}: missing {', '.join(sorted(missing))}")
    print(f"Validated {path.name}")


def validate_assets(assets):
    by_name = {asset["name"]: asset for asset in assets}
    if len(by_name) != len(assets):
        raise ValueError("Duplicate release asset names")
    native = expected_native(by_name)
    required = set(native) | extension_names() | {"FrameEditor-Language-Extensions.zip", "FrameEditor-Extensions.json"}
    if missing := required - by_name.keys():
        raise ValueError(f"Missing release assets: {', '.join(sorted(missing))}")
    for name in required:
        asset = by_name[name]
        if asset.get("state") != "uploaded" or type(asset.get("size")) is not int or asset["size"] <= 0:
            raise ValueError(f"Incomplete release asset: {name}")
        if not re.fullmatch(r"sha256:[a-fA-F0-9]{64}", asset.get("digest") or ""):
            raise ValueError(f"Missing release checksum: {name}")
    return native, by_name, required


def current_changelog(text, version=None):
    """Return only the matching current development changes, never a published release."""
    pattern = r"(?m)^## Current development build(?: \((\d+\.\d+\.\d+)\))?\s*$"
    match = re.search(pattern, text)
    if not match or (version is not None and match.group(1) != version):
        return ""
    return re.split(r"(?m)^##\s+", text[match.end():], maxsplit=1)[0].strip()


def notes(assets, version, build, sha, repo, run_url, evidence, changelog):
    if not re.fullmatch(r"\d+\.\d+\.\d+", version) or not re.fullmatch(r"[1-9]\d*", build):
        raise ValueError("Invalid release version or build")
    if not re.fullmatch(r"[0-9a-f]{40}", sha) or not re.fullmatch(r"[\w.-]+/[\w.-]+", repo):
        raise ValueError("Invalid release commit or repository")
    run = re.fullmatch(r"https://github\.com/" + re.escape(repo) + r"/actions/runs/([1-9]\d*)", run_url)
    if not run:
        raise ValueError("Invalid native validation run URL")
    rows = release_evidence.verify(evidence, sha, build, run.group(1))
    native, by_name, required = validate_assets(assets)
    body = current_changelog(changelog, version)
    if not body:
        raise ValueError("Matching current version changelog required")
    def download_url(name):
        return f"https://github.com/{repo}/releases/download/v{version}-build.{build}/{quote(name)}"
    def size(name):
        count = by_name[name]["size"]
        return f"{count / (1024 * 1024):.1f} MiB" if count >= 1024 * 1024 else f"{count / 1024:.1f} KiB" if count >= 1024 else f"{count} B"
    lines = [
        f"# Frame Editor {version} — Build {build}",
        "",
        "## What's new",
        "",
        body,
        "",
        "## Downloads",
        "| Platform | Package | Size | Getting started |",
        "| --- | --- | ---: | --- |",
    ]
    platform_names = (
        "Windows " + native[0].removeprefix("FrameEditor-Windows-").removesuffix(".zip"),
        "macOS " + native[1].removeprefix("FrameEditor-macOS-").removesuffix(".zip"),
        "Linux " + native[2].removeprefix("FrameEditor-Linux-").removesuffix(".zip"),
        "Linux " + native[3].removeprefix("FrameEditor-Linux-").removesuffix(".tar.gz"),
    )
    for label, name, instruction in zip(platform_names, native, (
            "Extract and launch FrameEditor.exe", "Extract and open Frame Editor.app",
            "Extract and run FrameEditor/bin/FrameEditor", "Extract and run FrameEditor/bin/FrameEditor")):
        lines.append(f"| {label} | [{name}]({download_url(name)}) | {size(name)} | {instruction} |")
    ext = "FrameEditor-Language-Extensions.zip"
    index = "FrameEditor-Extensions.json"
    lines += [
        f"| Optional extensions | [{ext}]({download_url(ext)}) | {size(ext)} | Install reviewed JARs in Extension Manager |",
        f"| Compatibility index | [{index}]({download_url(index)}) | {size(index)} | Extension versions and checksums |",
        "",
        f"{len(extension_names())} optional extensions are also available as individual JARs.",
        "",
        "## Runtime and known limitations",
        "- Self-contained desktop runtime includes Java 25, compiler and debugger. Additional project JDKs, SDKs and language servers may require installation.",
        "- Linux needs a graphical desktop and the matching native architecture. macOS signatures are checked after extraction; the app is not Apple-notarized.",
        "- Physical mixed-DPI multi-monitor behavior and external screen-reader speech have not been exhaustively validated.",
        "",
        "## Native release validation",
        "| Platform | Reported Maven cases | Passed | Conditional skips | Failures/errors |",
        "| --- | ---: | ---: | ---: | ---: |",
    ]
    for row in rows:
        lines.append(f"| {row['platform']} | {row['cases']} | {row['passed']} | {row['skipped']} | 0 |")
    lines += [
        "",
        "All three native package jobs passed. Counts are from the exact release run's Maven XML reports; native package/runtime checks also passed, not counted as Maven cases.",
        f"- [Exact source commit]({f'https://github.com/{repo}/commit/{sha}'})",
        f"- [Full workflow logs]({run_url})",
        f"- [Roadmap {version}](https://github.com/{repo}/blob/{sha}/roadmaps/ROADMAP-{version}.md)",
        f"- [Extension API documentation](https://github.com/{repo}/blob/{sha}/docs/EXTENSION-API.md)",
        "",
        "## SHA-256 checksums",
        f"[Download SHA256SUMS.txt]({download_url('SHA256SUMS.txt')}) to verify release assets.",
        "",
    ]
    checksums = "\n".join(f"{by_name[name]['digest'].split(':')[1]}  {name}" for name in sorted(required)) + "\n"
    return "\n".join(lines), checksums


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("command", choices=("version", "validation-build", "verify", "notes", "stage-extensions"))
    parser.add_argument("--directory", type=Path, default=ROOT / "target/desktop")
    parser.add_argument("--assets", type=Path)
    parser.add_argument("--evidence", type=Path)
    parser.add_argument("--build")
    parser.add_argument("--sha")
    parser.add_argument("--repo")
    parser.add_argument("--run-url")
    parser.add_argument("--output", type=Path, default=Path("."))
    args = parser.parse_args()
    if args.command == "version":
        print(app_version())
    elif args.command == "validation-build":
        if not args.build or not re.fullmatch(r"[1-9]\d*", args.build):
            raise ValueError("Expected a positive workflow run number")
        print(validation_build((ROOT / "CHANGELOG.md").read_text(encoding="utf-8"), app_version(), args.build))
    elif args.command == "stage-extensions":
        stage_extensions(args.output)
    elif args.command == "verify":
        archives = sorted(args.directory.glob("FrameEditor-*.zip")) + sorted(args.directory.glob("FrameEditor-*.tar.gz"))
        if not archives:
            raise ValueError("No native desktop archives found")
        for path in archives:
            verify_archive(path)
    else:
        assets = json.loads(args.assets.read_text(encoding="utf-8"))["assets"]
        if args.evidence is None or not args.sha or not re.fullmatch(r"[0-9a-f]{40}", args.sha):
            raise ValueError("Exact source commit and native release evidence required")
        head = subprocess.run(["git", "rev-parse", "HEAD"], cwd=ROOT, check=True, capture_output=True, text=True).stdout.strip()
        if head != args.sha:
            raise ValueError("Release notes checkout does not match source commit")
        changelog = subprocess.run(["git", "show", args.sha + ":CHANGELOG.md"], cwd=ROOT, check=True,
                                   capture_output=True, text=True, encoding="utf-8").stdout
        body, sums = notes(assets, app_version(), args.build, args.sha, args.repo, args.run_url,
                           release_evidence.read_directory(args.evidence), changelog)
        args.output.mkdir(parents=True, exist_ok=True)
        (args.output / "release-notes.md").write_text(body, encoding="utf-8")
        (args.output / "SHA256SUMS.txt").write_text(sums, encoding="utf-8")


if __name__ == "__main__":
    main()
