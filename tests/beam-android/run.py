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
    args = p.parse_args()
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
    for width in (1, 4):
        call('shell', 'am', 'force-stop', pkg)
        output = call('shell', 'am', 'instrument', '-w', '-r', '-e', 'width', str(width),
                      f'{pkg}.test/{pkg}.BeamImportCheck').decode('utf8')
        if 'INSTRUMENTATION_CODE: -1' not in output:
            raise RuntimeError(output)
        data = json.loads(call('exec-out', 'run-as', pkg, 'cat', f'{remote}/width-{width}.json'))
        if data['width'] != width or data['status'] != 'completed':
            raise ValueError(data)
        (args.dir / f'android-width-{width}.json').write_text(json.dumps(data, ensure_ascii=False, indent=2), 'utf8')
        hyp = tokens(' '.join(seg['text'] for seg in data['segments']))
        counts = Counter(op for op, _, _ in align(ref, hyp))
        edits = sum(counts.values())
        elapsed = data['elapsedNs'] / 1e9
        row = dict(width=width, seconds=elapsed, rtf=elapsed/duration, substitutions=counts['S'], deletions=counts['D'],
                   insertions=counts['I'], edits=edits, werPct=100*edits/len(ref), speakerCount=data['speakerCount'],
                   segments=len(data['segments']))
        print(json.dumps(row), flush=True)
        report['runs'].append(row)
    (args.dir / 'android-results.json').write_text(json.dumps(report, indent=2) + '\n', 'utf8')

if __name__ == '__main__':
    main()
