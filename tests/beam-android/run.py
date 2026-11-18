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
    p.add_argument('--widths', type=int, choices=(-2, -1, 0, 1, 4), nargs='+', default=[1, 4])
    p.add_argument('--paired', action='store_true', help='Run frozen CTC schedule 0,-2,-2,0,-1 in fresh processes')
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
    def apk_hash(package):
        apk = call('shell', 'pm', 'path', package).decode().splitlines()[0].removeprefix('package:')
        return call('shell', 'sha256sum', apk).decode().split()[0]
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
    if args.paired:
        args.widths = [0, -2, -2, 0, -1]
        model = 'no_backup/speech-compact-v2/ru-ctc.lm'
        lm = HERE.parents[1] / 'build/ctc-fusion/ru-ctc.lm'
        report.update(schedule=args.widths, appAPK=apk_hash(pkg), testAPK=apk_hash(pkg+'.test'),
                      lmSHA256=hashlib.sha256(lm.read_bytes()).hexdigest())
        if call('shell', 'run-as', pkg, 'sha256sum', model).decode().split()[0] != report['lmSHA256']:
            raise ValueError('Device LM hash mismatch')
        freeze = args.dir / 'paired-freeze.json'
        frozen = {k:v for k,v in report.items() if k != 'runs'}
        if freeze.exists() and json.loads(freeze.read_text('utf8')) != frozen:
            raise ValueError('Frozen configuration changed')
        if not freeze.exists():
            freeze.write_text(json.dumps(frozen, indent=2), 'utf8')
    summary = args.dir / ('android-paired.json' if args.paired else 'android-results.json')
    if summary.exists():
        saved = json.loads(summary.read_text('utf8'))
        if any(report[k] != saved[k] for k in report if k != 'runs'):
            raise ValueError('Existing measurements have different inputs or device')
        report = saved
    for index, width in enumerate(args.widths):
        if args.paired and index < len(report['runs']):
            assert report['runs'][index]['width'] == width
            continue
        if not args.paired and any(row['width'] == width for row in report['runs']):
            print(f'Width {width} already measured; skipping', flush=True)
            continue
        call('shell', 'am', 'force-stop', pkg)
        call('shell', 'run-as', pkg, 'rm', '-f', f'{remote}/width-{width}.json')
        output = call('shell', 'am', 'instrument', '-w', '-r', '-e', 'width', str(width),
                      f'{pkg}.test/{pkg}.BeamImportCheck').decode('utf8')
        if 'INSTRUMENTATION_CODE: -1' not in output:
            raise RuntimeError(output)
        data = json.loads(call('exec-out', 'run-as', pkg, 'cat', f'{remote}/width-{width}.json'))
        if data['width'] != width or data['status'] != 'completed':
            raise ValueError(data)
        name = f'android-pair-{index+1}-width-{width}.json' if args.paired else f'android-width-{width}.json'
        (args.dir / name).write_text(json.dumps(data, ensure_ascii=False, indent=2), 'utf8')
        hyp = tokens(' '.join(seg['text'] for seg in data['segments']))
        counts = Counter(op for op, _, _ in align(ref, hyp))
        edits = sum(counts.values())
        elapsed = data['elapsedNs'] / 1e9
        row = dict(width=width, seconds=elapsed, rtf=elapsed/duration, substitutions=counts['S'], deletions=counts['D'],
                   insertions=counts['I'], edits=edits, werPct=100*edits/len(ref), speakerCount=data['speakerCount'],
                   segments=len(data['segments']), appAPK=apk_hash(pkg), testAPK=apk_hash(pkg+'.test'))
        print(json.dumps(row), flush=True)
        report['runs'].append(row)
        temp = summary.with_suffix('.tmp')
        temp.write_text(json.dumps(report, indent=2) + '\n', 'utf8')
        temp.replace(summary)

if __name__ == '__main__':
    main()
