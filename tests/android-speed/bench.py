"""Paired GigaAmRecognizer timings on an isolated Android instance (ART via app_process) or the desktop JVM.

  python tests/android-speed/bench.py build TAG [--src DIR] [--profile] [--serial emulator-5556]
  python tests/android-speed/bench.py run NAME --schedule base,opt,opt,base --serial emulator-5556 [--max 120] [--wavs ...]
  python tests/android-speed/bench.py run NAME --schedule base,opt,opt,base --desktop
  python tests/android-speed/bench.py report NAME

build compiles GigaAmRecognizer/AsrBoundary/GigaAmFrontend from DIR (default: production sources) with
SpeedBench against the ORT Android 1.32.0 classes, dexes them and pushes TAG.jar to the device.
The recognizer runs in a shell-uid ART process with the AAR's own x86_64 libonnxruntime.so: same runtime
and native library as the app, but no APK install and no app heap limit. emulator-5554 is refused.
"""
import argparse, os, shutil, statistics, subprocess, sys
from pathlib import Path
root = Path(__file__).resolve().parents[2]; here = Path(__file__).resolve().parent; work = root/'build/android-speed'
SDK = Path(os.environ.get('ANDROID_HOME', 'E:/AndroidStudio/Sdk'))
ORT = work/'ort/classes.jar'; DESKTOP = root/'build/research/onnxruntime-desktop-1.24.3.jar'
REMOTE = '/data/local/tmp/vs'
FILES = ('AsrBoundary.java', 'GigaAmFrontend.java', 'GigaAmRecognizer.java')
DEFAULT_WAVS = [root/'build/beam-eval/holdout.wav', root/'build/beam-blind/holdout.wav']
ENV = dict(os.environ, MSYS_NO_PATHCONV='1')

def adb(serial, *cmd, **kw):
    if not serial or serial == 'emulator-5554': sys.exit('Refusing: pass --serial for your own instance (never emulator-5554)')
    return subprocess.run([str(SDK/'platform-tools/adb.exe'), '-s', serial, *cmd], check=True, env=ENV, **kw)

PROFILE = [  # (exact old, new); every pattern that is present is applied and listed
    ('public final class GigaAmRecognizer implements ChunkRecognizer {',
     'public final class GigaAmRecognizer implements ChunkRecognizer {\n'
     '    static final String[] PROF_NAMES = {"frontendNs","encoderRunNs","decoderRunNs","jointRunNs","predictNs","logitsNs","decodeChunkNs","decoderCalls","jointCalls","chunks"};\n'
     '    static final long[] PROF = new long[PROF_NAMES.length];\n'
     '    interface ProfCall<T> { T call() throws Exception; }\n'
     '    static <T> T prof(int k, ProfCall<T> c) throws Exception { long t = System.nanoTime(); try { return c.call(); } finally { PROF[k] += System.nanoTime() - t; } }\n'),
    ('float[] features = frontend.extract(source, offset, analysisLength);',
     'long profT = System.nanoTime(); float[] features = frontend.extract(source, offset, analysisLength); PROF[0] += System.nanoTime() - profT; PROF[9]++; profT = System.nanoTime();'),
    ('decodeChunk(features, 1 + (analysisLength - 320) / 160, start, length, result);',
     'decodeChunk(features, 1 + (analysisLength - 320) / 160, start, length, result); PROF[6] += System.nanoTime() - profT;'),
    ('OrtSession.Result encoded = encoder.run(inputs)', 'OrtSession.Result encoded = prof(1, () -> encoder.run(inputs))'),
]

def build(a):
    src = Path(a.src); out = work/'variants'/a.tag; shutil.rmtree(out, ignore_errors=True); (out/'src').mkdir(parents=True); (out/'classes').mkdir()
    for n in FILES: shutil.copy(src/n, out/'src'/n)
    if a.profile:
        p = out/'src/GigaAmRecognizer.java'; s = p.read_text('utf8'); patches = list(PROFILE)
        extra = Path(a.patch) if a.patch else None
        if extra: patches += [tuple(l.split('\t')) for l in extra.read_text('utf8').splitlines() if l]
        for old, new in patches:
            if old in s: s = s.replace(old, new); print('profiled:', old[:70])
            else: print('NOT FOUND:', old[:70])
        p.write_text(s, 'utf8')
    common = [str(out/'src'/n) for n in FILES] + [str(root/'tests/evaluation/RecordingStore.java'), str(here/'java/com/voicespace/app/SpeedBench.java')]
    subprocess.run(['javac', '--release', '17', '-encoding', 'UTF-8', '-nowarn', '-cp', str(ORT), '-d', str(out/'classes')] + common, check=True)
    (out/'desktop').mkdir()
    subprocess.run(['javac', '--release', '17', '-encoding', 'UTF-8', '-nowarn', '-cp', str(DESKTOP), '-d', str(out/'desktop')] + common, check=True)
    d8 = sorted((SDK/'build-tools').iterdir())[-1]/'d8.bat'
    classes = [str(c) for c in (out/'classes').rglob('*.class')]
    subprocess.run([str(d8), '--min-api', '26', '--lib', str(SDK/'platforms/android-36/android.jar'), '--output', str(out/'bench.jar'), str(ORT)] + classes, check=True)
    if a.serial: adb(a.serial, 'push', str(out/'bench.jar'), f'{REMOTE}/{a.tag}.jar', stdout=subprocess.DEVNULL)
    print('built', a.tag)

def run(a):
    out = work/'runs'/a.name; out.mkdir(parents=True, exist_ok=True)
    wavs = [Path(w).resolve() for w in a.wavs] if a.wavs else DEFAULT_WAVS
    names = [f'{w.parent.name}-{w.name}' for w in wavs]
    if not a.desktop:
        have = adb(a.serial, 'shell', f'ls {REMOTE}/audio', capture_output=True, text=True).stdout.split()
        for w, n in zip(wavs, names):
            if n not in have: adb(a.serial, 'push', str(w), f'{REMOTE}/audio/{n}', stdout=subprocess.DEVNULL)
    start = len(list(out.glob('*.tsv')))
    for i, entry in enumerate(a.schedule.split(','), start + 1):
        tag, *props = entry.split(':'); props = ['-Dvs.' + x for x in props]  # tag:enc=4:dec=1 sets -Dvs.enc=4 ... (scratch variants only)
        dest = out/f'{i:02d}-{entry.replace(":", "+")}.tsv'
        if a.desktop:
            subprocess.run(['java', '-Xmx3g'] + props + ['-cp', str(work/'variants'/tag/'desktop') + os.pathsep + str(DESKTOP), 'com.voicespace.app.SpeedBench',
                            str(root/'build/research/models'), str(dest), a.selector, str(a.max)] + [str(w) for w in wavs], check=True, cwd=root)
        else:
            remote = f'{REMOTE}/out.tsv'
            adb(a.serial, 'shell', f'rm -f {remote}; CLASSPATH={REMOTE}/{tag}.jar LD_LIBRARY_PATH={REMOTE}/lib app_process -Djava.library.path={REMOTE}/lib {" ".join(props)} / '
                f'com.voicespace.app.SpeedBench {REMOTE}/models {remote} {a.selector} {a.max} ' + ' '.join(f'{REMOTE}/audio/{n}' for n in names))
            adb(a.serial, 'pull', remote, str(dest), stdout=subprocess.DEVNULL)
        print(dest.name, 'done', flush=True)
    report(a)

def report(a):
    out = work/'runs'/a.name; rows = {}
    for f in sorted(out.glob('*.tsv')):
        tag = f.stem.split('-', 1)[1]
        for line in f.read_text('utf8').splitlines():
            name, load, rec, audio, stages, text = line.split('\t')
            rows.setdefault(tag, {}).setdefault(name, []).append((float(load), float(rec), float(audio), stages, text))
    def spread(v): return f'median {statistics.median(v):8.3f}  min {min(v):8.3f}  max {max(v):8.3f}  n={len(v)}'
    texts = {}
    for tag, per in rows.items():
        print(f'== {tag}')
        for name, r in per.items():
            print(f'  {name}: audio {r[0][2]:.1f} s')
            print('    load          ', spread([x[0] for x in r]))
            print('    recognize     ', spread([x[1] for x in r]), f' RTF {statistics.median([x[1] for x in r])/r[0][2]:.4f}')
            if r[0][3]:
                for k in [kv.split('=')[0] for kv in r[0][3].split(',')]:
                    v = [int(dict(kv.split('=') for kv in x[3].split(','))[k]) / (1e9 if k.endswith('Ns') else 1) for x in r]
                    print(f'    {k:14s}', spread(v))
            if len({x[4] for x in r}) != 1: print('    !! transcript differs between runs of the same tag')
            texts.setdefault(name, {})[tag] = r[0][4]
        tot = [sum(per[n][i][1] for n in per) for i in range(min(len(per[n]) for n in per))]
        print('  all files recognize', spread(tot), f' RTF {statistics.median(tot)/sum(per[n][0][2] for n in per):.4f}')
    for name, t in texts.items():
        print(f'{name}: words+timestamps', 'IDENTICAL across ' + ','.join(t) if len(set(t.values())) == 1 else 'DIFFER: ' + str({k: len(v.split()) for k, v in t.items()}))

if __name__ == '__main__':
    p = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter); sub = p.add_subparsers(dest='cmd', required=True)
    b = sub.add_parser('build'); b.add_argument('tag'); b.add_argument('--src', default=str(root/'app/src/main/java/com/voicespace/app'))
    b.add_argument('--profile', action='store_true'); b.add_argument('--patch'); b.add_argument('--serial')
    r = sub.add_parser('run'); r.add_argument('name'); r.add_argument('--schedule', required=True); r.add_argument('--serial'); r.add_argument('--desktop', action='store_true')
    r.add_argument('--max', type=float, default=0); r.add_argument('--selector', default='1'); r.add_argument('--wavs', nargs='*')
    q = sub.add_parser('report'); q.add_argument('name')
    a = p.parse_args(); {'build': build, 'run': run, 'report': report}[a.cmd](a)
