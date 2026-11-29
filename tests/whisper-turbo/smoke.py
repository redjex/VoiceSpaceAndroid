"""Measure the full Android import of the public Russian Zipformer smoke WAV."""
import argparse
import json
import os
from pathlib import Path
import subprocess as sp
from provision import OUT, verify

p = argparse.ArgumentParser(description=__doc__)
p.add_argument('--serial', default='emulator-5554')
args = p.parse_args()
audio = OUT.parent / 'new-acoustic/sherpa-onnx-zipformer-ru-2024-09-18/test_wavs/1.wav'
verify(audio, 'd6e768803b3bc3afcb08326677f3bb872c9beeed29af40d3579bcc14e74484f8')
adb = [str(Path(os.environ['ANDROID_HOME']) / 'platform-tools/adb'), '-s', args.serial]
pkg = 'com.voicespace.app'
remote = 'files/strong-scratch/beam-eval'
tmp = '/data/local/tmp/turbo-smoke.wav'
def call(*args): return sp.check_output([*adb, *args]).decode('utf8')
call('push', audio, tmp)
try:
    call('shell', 'run-as', pkg, 'mkdir', '-p', remote)
    call('shell', 'run-as', pkg, 'cp', tmp, remote + '/holdout.wav')
finally: call('shell', 'rm', '-f', tmp)
call('shell', 'am', 'force-stop', pkg)
call('shell', 'run-as', pkg, 'rm', '-f', remote + '/width--7.json')
result = call('shell', 'am', 'instrument', '-w', '-r', '-e', 'width', '-7', '-e', 'durableScratch', '1', pkg+'.test/'+pkg+'.BeamImportCheck')
if 'INSTRUMENTATION_CODE: -1' not in result: raise RuntimeError(result)
report = json.loads(call('exec-out', 'run-as', pkg, 'cat', remote + '/width--7.json'))
if not (report['width'] == -7 and report['status'] == 'completed' and report['speakerCount'] > 0 and report['segments']
        and all(0 <= s['startMs'] < s['endMs'] <= 7080 and s['text'].strip() for s in report['segments'])):
    raise ValueError(report)
(OUT / 'smoke.json').write_text(json.dumps(report, ensure_ascii=False, indent=2), 'utf8')
print(f"Smoke: {report['elapsedNs']/1e9:.3f} s for 7.080 s audio; {len(report['segments'])} segment(s)")
