"""Prepare the test-only whisper.cpp JNI library and verify the upstream Q5_0 model."""
import argparse
import hashlib
import os
from pathlib import Path
import shutil
import subprocess as sp
import tarfile

HERE = Path(__file__).resolve().parent
OUT = HERE.parents[1] / 'build/whisper-turbo'
REV = '2eeeba56e9edd762b4b38467bab96c2517163158'
SRC = OUT / ('whisper.cpp-' + REV)
MODEL = 'ggml-large-v3-turbo-q5_0.bin'
SHA = '394221709cd5ad1f40c46e6031ca61bce88931e6e088c188294c6d5a55ffa7e2'
FILES = {
    'source.tar.gz': ('https://codeload.github.com/ggml-org/whisper.cpp/tar.gz/' + REV,
                      '089b898aa83b24a8321e0fd554eeb0967fb03dd687e27f6374c72d3363b5b429'),
    MODEL: ('https://huggingface.co/ggerganov/whisper.cpp/resolve/98aa99a0a9db05ae2342309f5096248665f7cba3/' + MODEL, SHA),
}

def verify(path, sha):
    with path.open('rb') as f:
        if hashlib.file_digest(f, 'sha256').hexdigest() != sha:
            raise ValueError('Incorrect SHA256: ' + str(path))

def build(sdk, abi):
    # Only regular files and directories under the pinned archive root.
    with tarfile.open(OUT / 'source.tar.gz') as archive:
        for member in archive:
            path = (OUT / member.name).resolve()
            if member.isfile() and path.is_relative_to(SRC):
                path.parent.mkdir(parents=True, exist_ok=True)
                with path.open('wb') as dst: shutil.copyfileobj(archive.extractfile(member), dst)
    bin_dir = sdk / 'cmake/3.22.1/bin'
    exe = '.exe' if os.name == 'nt' else ''
    cmake = bin_dir / ('cmake' + exe)
    obj = OUT / ('b-' + abi)
    opts = ['-DGGML_' + i + '=ON' for i in ('AVX', 'AVX2', 'FMA', 'F16C')] if abi == 'x86_64' else []
    sp.run([cmake, '-S', HERE, '-B', obj, '-G', 'Ninja',
            '-DCMAKE_MAKE_PROGRAM=' + str(bin_dir / ('ninja' + exe)),
            '-DCMAKE_TOOLCHAIN_FILE=' + str(sdk / 'ndk/27.2.12479018/build/cmake/android.toolchain.cmake'),
            '-DCMAKE_DISABLE_FIND_PACKAGE_Git=TRUE', '-DCMAKE_BUILD_TYPE=Release', '-DANDROID_PLATFORM=android-26',
            '-DANDROID_STL=c++_static', '-DANDROID_ABI=' + abi, '-DWHISPER_SRC=' + str(SRC), *opts], check=True)
    sp.run([cmake, '--build', obj, '--target', 'voicewhisper', '-j', '3'], check=True)
    dest = OUT / 'jniLibs' / abi
    dest.mkdir(parents=True, exist_ok=True)
    shutil.copy2(obj / 'libvoicewhisper.so', dest)

def push(sdk, serial):
    adb = [str(sdk / 'platform-tools/adb'), '-s', serial]
    pkg = 'com.voicespace.app'
    folder = 'no_backup/speech-compact-v2/whisper-turbo'
    target = folder + '/' + MODEL
    def shell(*cmd): return sp.check_output([*adb, 'shell', *cmd], text=True).strip()
    def private(*cmd): return shell('run-as', pkg, *cmd)
    print(shell('df', '-k', '/data'), shell('grep', 'MemAvailable', '/proc/meminfo'), sep='\n')
    if private('ls', folder, '2>/dev/null', '||', 'true').splitlines().count(MODEL) and private('sha256sum', target).split()[0] == SHA:
        print('Verified existing device model'); return
    private('mkdir', '-p', folder)
    if int(shell('df', '-k', '/data').splitlines()[-1].split()[3])*1024 < (OUT / MODEL).stat().st_size + 64*1024**2:
        raise RuntimeError('Insufficient /data space for model plus 64 MiB headroom')
    tmp = target + '.part'
    try:
        # adb push is binary-safe on Windows. Stage only one 16 MiB block at a time.
        block = OUT / 'transfer.block'
        staging = '/data/local/tmp/voice-turbo-' + SHA[:16]
        try:
            private('truncate', '-s', '0', tmp)
            with (OUT / MODEL).open('rb') as f:
                while data := f.read(16 * 1024**2):
                    block.write_bytes(data)
                    sp.run([*adb, 'push', block, staging], stdout=sp.DEVNULL, check=True)
                    shell(f"run-as {pkg} sh -c 'cat {staging} >> {tmp}'")
        finally:
            block.unlink(missing_ok=True)
            shell('rm', '-f', staging)
        if private('sha256sum', tmp).split()[0] != SHA: raise ValueError('Device checksum mismatch')
        private('mv', tmp, target)
    finally: private('rm', '-f', tmp)
    print('Verified private device model:', target)

def main():
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument('--download', action='store_true'); p.add_argument('--push', action='store_true')
    p.add_argument('--build', choices=['x86_64', 'arm64-v8a']); p.add_argument('--serial', default='emulator-5554')
    args = p.parse_args(); OUT.mkdir(parents=True, exist_ok=True)
    for name, (url, sha) in FILES.items():
        path = OUT / name
        if args.download and not path.exists():
            part = path.with_suffix('.part'); sp.run(['curl', '-fLsS', '--retry', '2', url, '-o', part], check=True)
            verify(part, sha); part.replace(path)
        verify(path, sha)
    if args.build or args.push:
        sdk = Path(os.environ['ANDROID_HOME'])
        if args.build: build(sdk, args.build)
        if args.push: push(sdk, args.serial)

if __name__ == '__main__': main()
