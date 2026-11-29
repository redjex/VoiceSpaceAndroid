"""Run the installed opt-in test APK and score its grouped, speaker-aligned text."""
import argparse
from collections import Counter
import hashlib
import json
import os
from pathlib import Path
import subprocess
import sys
import wave

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE.parent / 'evaluation'))
from asr_edits import align, tokens

def main():
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument('--dir', type=Path, default=HERE.parents[1] / 'build/beam-eval')
    p.add_argument('--serial', default='emulator-5554')
    p.add_argument('--widths', type=int, choices=(-7, -6, -5, -4, -3, -2, -1, 0, 1, 4), nargs='+', default=[1, 4])
    p.add_argument('--adapter', type=Path, help='Frozen adapter file; install with same basename in private model directory')
    schedule = p.add_mutually_exclusive_group()
    schedule.add_argument('--paired', action='store_true', help='Run frozen CTC schedule 0,-2,-2,0,-1 in fresh processes')
    schedule.add_argument('--chunk-paired', action='store_true', help='Run frozen chunker schedule -2,-3,-3,-2')
    schedule.add_argument('--phone-paired', action='store_true', help='Run frozen phone schedule -2,-4,-4,-2')
    schedule.add_argument('--clean-phone-paired', action='store_true', help='Run frozen clean-phone schedule -2,-5,-5,-2')
    schedule.add_argument('--distinct-paired', action='store_true', help='Run eighth holdout schedule -2,-6,-6,-2')
    schedule.add_argument('--strong-paired', action='store_true', help='Run ninth holdout schedule -2,-7,-7,-2')
    args = p.parse_args()
    if len(set(args.widths)) != len(args.widths):
        p.error('Duplicate width')
    audio, reference = args.dir / 'holdout.wav', args.dir / 'reference.txt'
    ref = tokens(reference.read_text('utf-8-sig'))
    if not ref:
        raise ValueError('Empty reference')
    with wave.open(str(audio)) as wav:
        duration = wav.getnframes() / wav.getframerate()
    adb = str(Path(os.environ['ANDROID_HOME']) / 'platform-tools/adb') if 'ANDROID_HOME' in os.environ else 'adb'
    def call(*cmd, **kwargs):
        return subprocess.check_output([adb, '-s', args.serial, *cmd], **kwargs)
    pkg, remote = 'com.voicespace.app', 'cache/beam-eval'
    durable = args.strong_paired or -7 in args.widths
    if durable: remote = 'files/strong-scratch/beam-eval'
    def apk_hash(package):
        apk = call('shell', 'pm', 'path', package).decode().splitlines()[0].removeprefix('package:')
        return call('shell', 'sha256sum', apk).decode().split()[0]
    def installed_models():
        roots = call('shell', 'run-as', pkg, 'find', 'no_backup', '-type', 'f').decode().splitlines()
        paths = sorted(p for p in roots if p.startswith('no_backup/speech-') or p.endswith(('.onnx', '.onnx_data', 'tokens.txt')))
        lines = call('shell', 'run-as', pkg, 'sha256sum', *paths).decode().splitlines()
        return {name: h for h, name in (line.split(None, 1) for line in lines)}
    call('shell', 'run-as', pkg, 'mkdir', '-p', remote)
    audio_hash = hashlib.sha256(audio.read_bytes()).hexdigest()
    staging = f'/data/local/tmp/beam-{audio_hash}.wav'
    call('push', str(audio), staging)
    call('shell', 'run-as', pkg, 'cp', staging, f'{remote}/holdout.wav')
    call('shell', 'rm', staging)
    if call('shell', 'run-as', pkg, 'sha256sum', f'{remote}/holdout.wav').decode().split()[0] != audio_hash:
        raise ValueError('Device WAV hash mismatch')
    report = dict(audioSHA256=audio_hash,
                  referenceSHA256=hashlib.sha256(reference.read_bytes()).hexdigest(), audioSeconds=duration,
                  fingerprint=call('shell', 'getprop', 'ro.build.fingerprint').decode().strip(), referenceWords=len(ref), runs=[])
    manifest = args.dir / 'clips.jsonl'
    eighth = args.distinct_paired or args.dir.name == 'distinct-blind'
    ninth = args.strong_paired or args.dir.name == 'strong-blind'
    if eighth or ninth or args.clean_phone_paired or args.dir.name == 'clean-phone-blind':
        fixture = json.loads((HERE / ('ninth-freeze.json' if ninth else 'eighth-freeze.json' if eighth else 'seventh-freeze.json')).read_text('utf8'))
        report['clipsSHA256'] = hashlib.sha256(manifest.read_bytes()).hexdigest()
        if any(report[k] != fixture[k] for k in ('audioSHA256', 'referenceSHA256', 'clipsSHA256')):
            raise ValueError('Fixture changed since freeze')
    domains = []
    if manifest.exists():
        refs = []
        for clip in map(json.loads, manifest.read_text('utf8').splitlines()):
            words = tokens(clip['reference'])
            refs.extend(words)
            domains.extend([clip['id'].split('/')[0]] * len(words))
        if refs != ref: raise ValueError('Manifest/reference mismatch')
    phone_pair = args.phone_paired or args.clean_phone_paired
    if args.chunk_paired or phone_pair:
        if not domains: raise ValueError('Missing chunker clip manifest')
        report['clipsSHA256'] = hashlib.sha256(manifest.read_bytes()).hexdigest()
    acoustic_pair = args.distinct_paired or args.strong_paired
    paired = args.paired or args.chunk_paired or phone_pair or acoustic_pair
    if paired:
        args.widths = [-2, -4, -4, -2] if args.phone_paired else [-2, -3, -3, -2] if args.chunk_paired else [0, -2, -2, 0, -1]
        if args.clean_phone_paired: args.widths = [-2, -5, -5, -2]
        if acoustic_pair: args.widths = fixture['schedule']
        model = 'no_backup/speech-compact-v2/ru-ctc.lm'
        lm = HERE.parents[1] / 'build/ctc-fusion/ru-ctc.lm'
        report.update(schedule=args.widths, appAPK=apk_hash(pkg), testAPK=apk_hash(pkg+'.test'),
                      lmSHA256=hashlib.sha256(lm.read_bytes()).hexdigest())
        if acoustic_pair: report['installedModels'] = installed_models()
        if call('shell', 'run-as', pkg, 'sha256sum', model).decode().split()[0] != report['lmSHA256']:
            raise ValueError('Device LM hash mismatch')
        if phone_pair:
            if not args.adapter: p.error('Phone pair requires --adapter')
            if args.phone_paired and (report['audioSHA256'], report['referenceSHA256'], report['clipsSHA256']) != (
                    '6809b050736139b5b8d2f6379a795ce88df92e58cc729c1e844af7501c796b7a',
                    'ca7d87b034eb4d797a3242b634672cd1106e9e6b2731a98df8813d7e271661e8',
                    '1c17c41fa4f2a3fe7136b7a46481af17df409f4c61cf50379e8c7201f55a9898'):
                raise ValueError('Sixth holdout changed since baseline freeze')
            expected = 'ru-clean-phone.adapter' if args.clean_phone_paired else 'ru-phone-ctc.adapter'
            if args.adapter.name != expected: p.error('Unexpected adapter basename')
            report['adapterName'] = args.adapter.name
            report['adapterSHA256'] = hashlib.sha256(args.adapter.read_bytes()).hexdigest()
            def verify_adapter():
                path = 'no_backup/speech-compact-v2/' + args.adapter.name
                if call('shell', 'run-as', pkg, 'sha256sum', path).decode().split()[0] != report['adapterSHA256']:
                    raise ValueError('Device adapter hash mismatch')
            verify_adapter()
        freeze = args.dir / 'paired-freeze.json'
        frozen = {k:v for k,v in report.items() if k != 'runs'}
        if freeze.exists() and json.loads(freeze.read_text('utf8')) != frozen:
            raise ValueError('Frozen configuration changed')
        if not freeze.exists():
            freeze.write_text(json.dumps(frozen, indent=2), 'utf8')
    summary = args.dir / ('android-paired.json' if paired else 'android-results.json')
    if summary.exists():
        saved = json.loads(summary.read_text('utf8'))
        if any(report[k] != saved[k] for k in report if k != 'runs'):
            raise ValueError('Existing measurements have different inputs or device')
        report = saved
    for index, width in enumerate(args.widths):
        if paired and index < len(report['runs']):
            assert report['runs'][index]['width'] == width
            continue
        if not paired and any(row['width'] == width for row in report['runs']):
            print(f'Width {width} already measured; skipping', flush=True)
            continue
        call('shell', 'am', 'force-stop', pkg)
        if phone_pair: verify_adapter()
        call('shell', 'run-as', pkg, 'rm', '-f', f'{remote}/width-{width}.json')
        output = call('shell', 'am', 'instrument', '-w', '-r', '-e', 'width', str(width),
                      *(['-e', 'durableScratch', '1'] if durable else []),
                      f'{pkg}.test/{pkg}.BeamImportCheck').decode('utf8')
        if 'INSTRUMENTATION_CODE: -1' not in output:
            raise RuntimeError(output)
        data = json.loads(call('exec-out', 'run-as', pkg, 'cat', f'{remote}/width-{width}.json'))
        if data['width'] != width or data['status'] != 'completed':
            raise ValueError(data)
        name = f'android-pair-{index+1}-width-{width}.json' if paired else f'android-width-{width}.json'
        (args.dir / name).write_text(json.dumps(data, ensure_ascii=False, indent=2), 'utf8')
        hyp = tokens(' '.join(seg['text'] for seg in data['segments']))
        alignment = align(ref, hyp, positions=True)
        counts = Counter(e[0] for e in alignment)
        edits = sum(counts.values())
        elapsed = data['elapsedNs'] / 1e9
        row = dict(width=width, seconds=elapsed, rtf=elapsed/duration, substitutions=counts['S'], deletions=counts['D'],
                   insertions=counts['I'], edits=edits, werPct=100*edits/len(ref), speakerCount=data['speakerCount'],
                   segments=len(data['segments']), appAPK=apk_hash(pkg), testAPK=apk_hash(pkg+'.test'))
        if paired and (row['appAPK'] != report['appAPK'] or row['testAPK'] != report['testAPK']):
            raise ValueError('Installed APK changed during pair')
        if domains:
            domain_errors = Counter(domains[e[3]] for e in alignment)
            row['domains'] = {d: dict(words=n, edits=domain_errors[d], werPct=100*domain_errors[d]/n)
                              for d,n in Counter(domains).items()}
        print(json.dumps(row), flush=True)
        report['runs'].append(row)
        if acoustic_pair and index == len(args.widths) - 1 and installed_models() != report['installedModels']:
            raise ValueError('Installed model files changed during pair')
        temp = summary.with_suffix('.tmp')
        temp.write_text(json.dumps(report, indent=2) + '\n', 'utf8')
        temp.replace(summary)

if __name__ == '__main__':
    main()
