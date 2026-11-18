"""Stage pinned release files. No network without --download. Python 3.9+, curl, adb."""
import argparse
import hashlib
import os
from pathlib import Path
import shutil
import subprocess
import tarfile

ROOT = Path(__file__).resolve().parents[2] / 'build/new-acoustic'
MODEL = 'sherpa-onnx-zipformer-ru-2024-09-18'
BASE = 'https://github.com/k2-fsa/sherpa-onnx/releases/download/'
FILES = {
    'model.tar.bz2': ('asr-models/' + MODEL + '.tar.bz2', '7659a018a61d9774672720ce653a253e97e707d8bb7ccabd44a80e992d4ab121'),
    'runtime.tar.bz2': ('v1.12.28/sherpa-onnx-v1.12.28-android-static-link-onnxruntime.tar.bz2', '56f582b289ef656a70892c6a8e83647b6d25dd92eb1b016c57a7fd64678d10ed'),
    'sherpa.jar': ('v1.12.28/sherpa-onnx-v1.12.28.jar', 'cf1fc70bccfa2b7737a326d37c021cc8e03e5134d975c4b13978babd4e43f5ae'),
}
WEIGHTS = {
    'encoder.int8.onnx': '69a347ddf7e5d39452d17f059dfedcd8c9471ca1953c320cb04ca19626149fdb',
    'decoder.onnx': '3977101b53640e50dff4274988ef754cd7ea539ae480baed0d18fc4966ad6917',
    'joiner.int8.onnx': 'a6f550b56375326ee4a67dcac2cac027035e2dc137c08fff3557f4ffdc5cbc3e',
    'tokens.txt': '93bbbc0bae6b78c0bbb743d4aa9fded3bb5ff3aac5f0200e3a769a5a05e0fdf6',
}

def verify(path, expected):
    h = hashlib.sha256()
    with path.open('rb') as f:
        for block in iter(lambda: f.read(1024 * 1024), b''):
            h.update(block)
    if h.hexdigest() != expected:
        raise ValueError(f'SHA256 mismatch: {path}')

def extract(archive, names):
    remaining = set(names)
    with tarfile.open(ROOT / archive, 'r|bz2') as tar:
        for member in tar:
            name = member.name.removeprefix('./')
            if name not in remaining or not member.isfile(): continue
            path = ROOT / name
            path.parent.mkdir(parents=True, exist_ok=True)
            with path.open('wb') as out: shutil.copyfileobj(tar.extractfile(member), out)
            remaining.remove(name)
            if not remaining: break
    if remaining: raise ValueError(f'Missing: {remaining}')

def main():
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument('--download', action='store_true')
    p.add_argument('--push', action='store_true')
    p.add_argument('--serial', default='emulator-5554')
    args = p.parse_args()
    ROOT.mkdir(parents=True, exist_ok=True)
    for name, (url, digest) in FILES.items():
        path = ROOT / name
        if args.download and not path.exists():
            tmp = path.with_suffix('.part')
            subprocess.run(['curl', '-fLsS', '--retry', '2', BASE + url, '-o', tmp], check=True)
            verify(tmp, digest); tmp.replace(path)
        verify(path, digest)
    extract('runtime.tar.bz2', [f'jniLibs/{abi}/libsherpa-onnx-jni.so' for abi in ['arm64-v8a','x86_64']])
    extract('model.tar.bz2', [f'{MODEL}/{n}' for n in [*WEIGHTS, 'test_wavs/1.wav']])
    for name, expected in WEIGHTS.items(): verify(ROOT / MODEL / name, expected)
    if not args.push: return
    adb = str(Path(os.environ['ANDROID_HOME']) / 'platform-tools/adb') if 'ANDROID_HOME' in os.environ else 'adb'
    def call(*command): return subprocess.check_output([adb, '-s', args.serial, *command], text=True)
    pkg = 'com.voicespace.app'
    remote = 'no_backup/speech-compact-v2/zipformer-ru'
    call('shell', 'run-as', pkg, 'mkdir', '-p', remote)
    for name, expected in WEIGHTS.items():
        tmp = '/data/local/tmp/zipformer-' + expected
        call('push', str(ROOT / MODEL / name), tmp)
        try: call('shell', 'run-as', pkg, 'cp', tmp, remote + '/' + name)
        finally: call('shell', 'rm', '-f', tmp)
        if call('shell', 'run-as', pkg, 'sha256sum', remote + '/' + name).split()[0] != expected:
            raise ValueError(f'Device SHA256 mismatch: {name}')
    print('Verified private device model:', remote)

if __name__ == '__main__': main()
