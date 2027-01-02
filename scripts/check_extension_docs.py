"""Validate current bilingual authoring links and exact implemented capability inventory."""
from pathlib import Path
import re
import sys
from urllib.parse import unquote, urlsplit

ROOT = Path(__file__).resolve().parents[1]
HANDBOOKS = (ROOT / 'docs/EXTENSION-HANDBOOK-1.0.7-EN.md', ROOT / 'docs/EXTENSION-HANDBOOK-1.0.7-DE.md')
LINK_DOCS = HANDBOOKS + (ROOT / 'examples/api-tour-extension/README.md', ROOT / 'sdk/README.md')


def capability_ids(source: str) -> set[str]:
    return set(re.findall(r'entry\("([a-z0-9.-]+)",\s*1\)', source))


def handbook_ids(text: str) -> set[str]:
    rows = '\n'.join(line for line in text.splitlines() if line.startswith('|'))
    return set(re.findall(r'`([a-z][a-z0-9-]*(?:\.[a-z][a-z0-9-]*)+)`', rows))


def local_link_errors(path: Path) -> list[str]:
    errors = []
    for target in re.findall(r'\]\(([^)]+)\)', path.read_text(encoding='utf-8-sig')):
        parsed = urlsplit(target)
        if parsed.scheme or target.startswith('#'):
            continue
        destination = (path.parent / unquote(parsed.path)).resolve()
        if not destination.exists() or not destination.is_relative_to(ROOT):
            errors.append(f'{path.relative_to(ROOT)}: {target}')
        elif parsed.fragment and destination.suffix == '.md':
            headings = set()
            for line in destination.read_text(encoding='utf-8-sig').splitlines():
                if line.startswith('#'):
                    heading = re.sub(r'[^\w\s-]', '', line.lstrip('#').strip().lower()).replace(' ', '-')
                    headings.add(heading)
            if unquote(parsed.fragment) not in headings:
                errors.append(f'{path.relative_to(ROOT)}: missing anchor {target}')
    return errors


def main() -> int:
    source = (ROOT / 'src/main/java/ch/framedev/ui/ExtensionHostCapabilities.java').read_text(encoding='utf-8')
    live = capability_ids(source)
    errors = []
    # Refuse partial parsing if the registry begins using a newer revision or a new entry syntax.
    if not live or len(live) != len(re.findall(r'entry\(', source)):
        errors.append('Host capability registry contains unrecognized or duplicate entries; update the bilingual inventory check')
    for path in HANDBOOKS:
        documented = handbook_ids(path.read_text(encoding='utf-8-sig'))
        if documented != live:
            errors.append(f'{path.name}: missing {sorted(live - documented)}; extra {sorted(documented - live)}')
    for path in LINK_DOCS:
        errors.extend(local_link_errors(path))
    if errors:
        print('\n'.join(errors), file=sys.stderr)
        return 1
    print(f'Both English and German handbooks document all {len(live)} implemented revision-1 capabilities; local links and anchors validated.')
    return 0


if __name__ == '__main__':
    raise SystemExit(main())
