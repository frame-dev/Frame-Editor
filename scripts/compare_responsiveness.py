"""Native event queue/viewport-paint comparison with real concurrent generated-project indexing."""
import argparse
import json
import os
from pathlib import Path
import statistics
import subprocess
import tempfile
from compare_workbench import metrics, sha256


def run(args):
    jars = {k: v.resolve(strict=True) for k, v in {'baseline': args.baseline, 'candidate': args.candidate}.items()}
    if jars['baseline'] == jars['candidate']:
        raise ValueError('Distinct baseline and candidate JARs required')
    sources = Path(__file__).resolve().parent
    output = args.output.resolve()
    if output == sources.parent or sources.parent in output.parents:
        raise ValueError('Use an output directory outside the repository')
    output.mkdir(parents=True, exist_ok=True)
    work = Path(tempfile.mkdtemp(prefix='frame-responsive-', dir=output))
    classes = work / 'classes'
    classes.mkdir()
    jdk = args.java_home.resolve(strict=True)
    suffix = '.exe' if os.name == 'nt' else ''
    java, javac = (str(jdk / 'bin' / (name + suffix)) for name in ('java', 'javac'))
    subprocess.run([javac, '--release', '25', '-cp', str(jars['baseline']), '-d', str(classes),
                    str(sources / 'CompletionFilterPerformanceProbe.java'), str(sources / 'EditorResponsivenessProbe.java')], check=True, timeout=90)
    rows = []
    for pair in range(1, args.pairs + 1):
        order = ('baseline', 'candidate') if pair % 2 else ('candidate', 'baseline')
        for variant in order:
            for lines in (1200, 12000):
                for mode in ('idle', 'index'):
                    label = f'{pair}-{variant}-{lines}-{mode}'
                    fixture = work / label
                    result = subprocess.run([java, '-Xmx1g', '-Dapple.awt.UIElement=true', '-Duser.home=' + str(fixture / 'home'),
                            '-cp', os.pathsep.join((str(classes), str(jars[variant]))), 'ch.framedev.ui.EditorResponsivenessProbe',
                            str(fixture), str(lines), mode], cwd=work, capture_output=True, text=True, encoding='utf-8', errors='replace', timeout=120)
                    (work / (label + '.log')).write_text(result.stdout + '\n' + result.stderr, encoding='utf-8')
                    if result.returncode:
                        raise RuntimeError(f'{label}: {result.stdout[-1000:]} {result.stderr[-2000:]}')
                    values = metrics(result.stdout, 'RESPONSIVENESS_PERF')
                    if mode == 'index':
                        values.update({'completion_' + k: v for k, v in metrics(result.stdout, 'COMPLETION_FILTER_PERF').items()})
                        if values['overlapping_samples'] <= 0 or values['index_passes'] <= 0 or values['completion_matches'] != 300:
                            raise RuntimeError('Missing concurrent index or verified completion results')
                    rows.append(dict(pair=pair, variant=variant, mode=mode, **values))
                    print(label, json.dumps(values, sort_keys=True), flush=True)
    summary = []
    for lines in (1200, 12000):
        for mode in ('idle', 'index'):
            for variant in ('baseline', 'candidate'):
                group = [r for r in rows if r['lines'] == lines and r['mode'] == mode and r['variant'] == variant]
                summary.append(dict(lines=lines, mode=mode, variant=variant, runs=len(group), medians={
                    k: round(statistics.median(r[k] for r in group), 2) for k in group[0] if k.endswith('_ms')}))
    report = {'jar_sha256': {k: sha256(v) for k, v in jars.items()}, 'samples': rows, 'summary': summary}
    (work / 'comparison.json').write_text(json.dumps(report, indent=2) + '\n', encoding='utf-8')
    lines = ['## Native responsiveness comparison', '', 'Event queue to completed software viewport paint; not physical scanout.',
             'Concurrent index cases verify the generated file inventory, 300 exact completion labels, and worker exit.', '']
    for entry in summary:
        lines.append(f"- **{entry['lines']}, {entry['mode']}, {entry['variant']}** ({entry['runs']} runs): " +
                     ', '.join(f'{k}={v}' for k, v in entry['medians'].items()))
    text = '\n'.join(lines) + '\n'
    print(text)
    if args.summary:
        with args.summary.open('a', encoding='utf-8') as stream:
            stream.write(text)


if __name__ == '__main__':
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument('--baseline', required=True, type=Path)
    p.add_argument('--candidate', required=True, type=Path)
    p.add_argument('--java-home', required=True, type=Path)
    p.add_argument('--output', required=True, type=Path)
    p.add_argument('--summary', type=Path)
    p.add_argument('--pairs', type=int, choices=(1, 2, 3), default=1)
    run(p.parse_args())
