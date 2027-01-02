"""Stage small, immutable, published Frame Editor compatibility fixtures."""
import hashlib
import os
from pathlib import Path
import subprocess
import tempfile

REPO = "frame-dev/Frame-Editor"
RELEASES = {
    "v1.0.1-build.17": {
        "frame-cpp-lsp-1.0-SNAPSHOT.jar": "d1398693dfdced503f5eb1807a9b85239071f6c82a03d4ea381339bd048e23f9",
        "frame-csharp-lsp-1.0-SNAPSHOT.jar": "a47ddbfeb68e1ffb109ab1560a40ad293d7980b5b1ef7d015c3b811a473d7a44",
        "frame-python-lsp-1.0-SNAPSHOT.jar": "e0b6b8824327e42ef4581dcc7b7a5e568dcefbe578c8d07c55b373c4be2e7110",
    },
    "v1.0.5-build.31": {
        "frame-cpp-lsp.jar": "f201b1f075f6a0c6eb187eda3b538c71ec3c82c4a645d19154498b2af4e5534b",
        "frame-csharp-lsp.jar": "fcfec61b8574d230cbc81cb908e108f74991a46710229e19d3d9cec7c91b0269",
        "frame-python-lsp.jar": "d0d4ad753ef0e8c70ad8ffac2656aaccb0c4641fbfaba82be1f2e01bbc2514f8",
    },
}


def stage(tag, directory):
    directory.mkdir()
    expected = RELEASES[tag]
    command = ["gh", "release", "download", tag, "--repo", REPO, "--dir", str(directory)]
    for name in expected:
        command.extend(["--pattern", name])
    subprocess.run(command, check=True)
    if {entry.name for entry in directory.iterdir()} != set(expected):
        raise RuntimeError(f"Unexpected fixture inventory for {tag}")
    for name, digest in expected.items():
        path = directory / name
        if path.is_symlink() or not path.is_file() or hashlib.sha256(path.read_bytes()).hexdigest() != digest:
            raise RuntimeError(f"Fixture SHA-256 mismatch: {tag} {name}")
        print(f"Verified {tag} {name}")


def main():
    root = Path(tempfile.mkdtemp(prefix="frame-legacy-upgrade-", dir=os.environ["RUNNER_TEMP"]))
    old, next_version = root / "old", root / "next"
    stage("v1.0.1-build.17", old)
    stage("v1.0.5-build.31", next_version)
    with Path(os.environ["GITHUB_ENV"]).open("a", encoding="utf-8") as output:
        output.write(f"FRAME_LEGACY_UPDATE_OLD={old}\nFRAME_LEGACY_UPDATE_NEXT={next_version}\n")


if __name__ == "__main__":
    main()
