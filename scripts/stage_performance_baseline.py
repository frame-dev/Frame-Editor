"""Extract exactly the verified published editor JAR for paired performance probes."""
import argparse
import hashlib
from pathlib import Path
import zipfile


def digest(path):
    h = hashlib.sha256()
    with path.open('rb') as f:
        for block in iter(lambda: f.read(1024 * 1024), b''):
            h.update(block)
    return h.hexdigest()


def stage(archive, manifest, output):
    entries = {}
    for line in manifest.read_text(encoding='utf-8').splitlines():
        if not line.strip():
            continue
        sha, name = line.split(maxsplit=1)
        name = name.lstrip('*')
        if name in entries:
            raise ValueError('Duplicate manifest entry')
        entries[name] = sha.lower()
    if entries.get(archive.name) != digest(archive):
        raise ValueError('Published package checksum mismatch')
    with zipfile.ZipFile(archive) as package:
        jars = [name for name in package.namelist() if name.endswith('/app/FrameEditor.jar')]
        if len(jars) != 1:
            raise ValueError('Expected exactly one packaged FrameEditor.jar')
        with package.open(jars[0]) as source, output.open('xb') as destination:
            import shutil
            shutil.copyfileobj(source, destination)
    print(f'BASELINE {archive.name} SHA256={entries[archive.name]} JAR_SHA256={digest(output)}', flush=True)


if __name__ == '__main__':
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument('archive', type=Path); p.add_argument('manifest', type=Path); p.add_argument('output', type=Path)
    a = p.parse_args(); stage(a.archive, a.manifest, a.output)
