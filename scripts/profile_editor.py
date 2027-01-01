"""Short native JFR diagnostics against a built JAR, using only generated fixtures."""
import argparse
from collections import Counter
import json
import os
from pathlib import Path
import subprocess
import tempfile
from compare_workbench import sha256


def summarize_recording(recording):
    events = recording['recording']['events']
    frames = Counter()
    leaves = Counter()
    edt_count = 0
    for event in events:
        values = event['values']
        thread = values.get('sampledThread') or {}
        if 'AWT-EventQueue' not in (thread.get('javaName') or ''):
            continue
        edt_count += 1
        trace = (values.get('stackTrace') or {}).get('frames') or []
        names = [f['method']['type']['name'].replace('/', '.') + '.' + f['method']['name'] for f in trace]
        frames.update({name for name in names if name.startswith(('ch.framedev.', 'org.fife.'))
                       and '$$Lambda.' not in name})
        leaves.update(names[:1])
    if not edt_count:
        raise ValueError('No EDT samples: profiling did not measure the workbench')
    return {'all_samples': len(events), 'edt_samples': edt_count,
            'edt_stack_inclusions': dict(frames.most_common(30)), 'edt_leaves': dict(leaves.most_common(15))}


def run(args):
    jar = args.jar.resolve(strict=True)
    jdk = args.java_home.resolve(strict=True)
    suffix = '.exe' if os.name == 'nt' else ''
    java, javac, jfr = [str((jdk / 'bin' / (name + suffix)).resolve(strict=True))
                       for name in ('java', 'javac', 'jfr')]
    repo = Path(__file__).resolve().parent.parent
    output = args.output.resolve()
    if output == repo or repo in output.parents:
        raise ValueError('Use a dedicated output directory outside the source checkout')
    output.mkdir(parents=True, exist_ok=True)
    work = Path(tempfile.mkdtemp(prefix='frame-profile-', dir=output))
    classes = work / 'classes'
    classes.mkdir()
    subprocess.run([javac, '--release', '25', '-cp', str(jar), '-d', str(classes),
                    str(repo / 'scripts/WorkbenchPerformanceProbe.java'),
                    str(repo / 'scripts/LongestLineEditProbe.java')], check=True, timeout=90)
    result = {'jar_sha256': sha256(jar), 'jdk': subprocess.check_output(
        [java, '-version'], stderr=subprocess.STDOUT, text=True, timeout=15).strip(), 'workloads': {}}
    for label, classname, extra in [('startup', 'WorkbenchPerformanceProbe', ['1200']),
                                   ('large', 'WorkbenchPerformanceProbe', ['12000']),
                                   ('longest', 'LongestLineEditProbe', [])]:
        fixture = work / label
        recording = work / (label + '.jfr')
        cmd = [java, '-Xmx1g', '-Dapple.awt.UIElement=true', '-Duser.home=' + str(fixture / 'home'),
               '-XX:StartFlightRecording=filename=' + str(recording) + ',settings=profile,dumponexit=true',
               '-cp', os.pathsep.join((str(classes), str(jar))), 'ch.framedev.ui.' + classname,
               str(fixture), *extra]
        with (work / (label + '.log')).open('w', encoding='utf-8') as log:
            subprocess.run(cmd, cwd=work, stdout=log, stderr=subprocess.STDOUT, check=True, timeout=90)
        recorded = subprocess.check_output([jfr, 'print', '--json', '--events',
            'jdk.ExecutionSample,jdk.NativeMethodSample', '--stack-depth', '64', str(recording)], timeout=30)
        entry = summarize_recording(json.loads(recorded))
        lines = (work / (label + '.log')).read_text(encoding='utf-8', errors='replace').splitlines()
        entry['measurement'] = next(line for line in lines if line.startswith(('PERF ', 'LONGEST_LINE_PERF ')))
        result['workloads'][label] = entry
        print(label, entry['measurement'], 'EDT samples', entry['edt_samples'], flush=True)
    (work / 'summary.json').write_text(json.dumps(result, indent=2) + '\n', encoding='utf-8')
    print(work, flush=True)


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--jar', required=True, type=Path)
    parser.add_argument('--java-home', required=True, type=Path, help='Full JDK including jfr tool')
    parser.add_argument('--output', required=True, type=Path, help='Outside checkout; generated fixture files only')
    run(parser.parse_args())
