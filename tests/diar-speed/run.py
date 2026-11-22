"""Desktop-JVM before/after timing of the offline speaker pass. From the repository root:
  python tests/diar-speed/run.py prepare        decode the long recordings, compile every variant
  python tests/diar-speed/run.py turns          baseline vs production turns on every recording
  python tests/diar-speed/run.py time [ROUNDS]  paired base,new,new,base passes per recording
  python tests/diar-speed/run.py frontend       feature hashes and frontend-only time
  python tests/diar-speed/run.py live           32/8 live path: logits and snapshots, baseline vs production
  python tests/diar-speed/run.py pass           recorder WAV read in place vs PCM; alignment cost
  python tests/diar-speed/run.py tune           ORT session settings alternated in one JVM (901)
  python tests/diar-speed/run.py report
Baseline is NemotronDiarizer/NemotronFrontend at commit 064059b. Needs JDK 17, numpy, imageio-ffmpeg,
build/nemotron (quantized model), build/research/onnxruntime-desktop-1.24.3.jar, and the caches of
tests/evaluation and tests/live-diar. Nothing here touches Android."""
import hashlib, os, shutil, statistics, subprocess, sys, wave
from pathlib import Path
root = Path(__file__).resolve().parents[2]; os.chdir(root)
work = Path('build/diar-speed'); here = Path('tests/diar-speed'); src = Path('app/src/main/java/com/voicespace/app')
jar = Path('build/research/onnxruntime-desktop-1.24.3.jar'); model = 'build/nemotron'
SHORT = {'900': work/'900.pcm', '901': Path('build/live-diar/901.pcm'), '800': Path('build/live-diar/800.pcm'),
         'aepyx': Path('build/live-diar/aepyx.pcm'), 'aggyz': Path('build/live-diar/aggyz.pcm')}
LONG = {'899full': 'tests/evaluation/cache/899.mp3', '898full': 'tests/evaluation/cache/898.mp3', '800full': 'build/live-diar/800.mp3'}
EDGE = ['zeros', 'noise']
def pcm(name): return SHORT.get(name, work/f'{name}.pcm')
def run(*a, **k): return subprocess.run([str(x) for x in a], check=True, **k)

def splice(text, old, new):
    assert text.count(old) == 1, old
    return text.replace(old, new)

def instrument(text, feature_call):
    text = splice(text, feature_call, 'long p0 = System.nanoTime();\n' + feature_call
                  + '\nProf.t[0] += System.nanoTime() - p0; p0 = System.nanoTime();')
    text = splice(text, '                        checkCancelled();\n                        float[] logits = tensor(',
                  '                        checkCancelled(); Prof.t[1] += System.nanoTime() - p0;\n                        float[] logits = tensor(')
    old = ('if (needCache) state.update(tensor(result, "chunk_embeds", inputEmbeds * HIDDEN),\n'
           '                                logits, tensor(result, "silence_embeds", HIDDEN), mask, count, cachedFrames);')
    return splice(text, old, 'p0 = System.nanoTime();\n' + old + '\nProf.t[2] += System.nanoTime() - p0;')

def prepare():
    import imageio_ffmpeg, numpy as np
    work.mkdir(parents=True, exist_ok=True)
    for name, source in LONG.items():
        if not pcm(name).exists():
            run(imageio_ffmpeg.get_ffmpeg_exe(), '-loglevel', 'error', '-y', '-i', source, '-ar', '16000', '-ac', '1', '-f', 's16le', pcm(name))
    if not pcm('900').exists():
        with wave.open('tests/evaluation/cache/radio-t/900.wav') as w:
            assert (w.getnchannels(), w.getsampwidth(), w.getframerate()) == (1, 2, 16000)
            pcm('900').write_bytes(w.readframes(w.getnframes()))
    pcm('zeros').write_bytes(bytes(32000 * 40 + 2468))
    x = (np.random.default_rng(1).standard_normal(16000 * 31) * 9000).clip(-32768, 32767).astype('<i2')
    x[5000:90000] = 0; x[0] = -32768
    pcm('noise').write_bytes(x.tobytes())
    base = work/'base-src'; base.mkdir(exist_ok=True)
    for n in ('NemotronDiarizer.java', 'NemotronFrontend.java'):
        (base/n).write_bytes(subprocess.run(['git', 'show', f'064059b:{(src/n).as_posix()}'], check=True, capture_output=True).stdout)
    calls = {'base': '                float[] features = source.extract(start * FACTOR, featureCount);',
             'new': '                float[] features = features(source, start * FACTOR, featureCount);'}
    for tag, origin in (('base', base), ('new', src)):
        timed = work/f'{tag}-timed-src'; timed.mkdir(exist_ok=True)
        (timed/'NemotronDiarizer.java').write_text(instrument((origin/'NemotronDiarizer.java').read_text('utf8'), calls[tag]), 'utf8')
        for variant, diarizer in ((tag, origin), (tag + '-timed', timed)):
            out = work/f'classes-{variant}'
            if out.exists(): shutil.rmtree(out)
            out.mkdir()
            run('javac', '--release', '17', '-encoding', 'UTF-8', '-nowarn', '-cp', jar, '-d', out, diarizer/'NemotronDiarizer.java',
                origin/'NemotronFrontend.java', *(f for f in here.glob('*.java') if f.name not in ('PassCheck.java', 'TuneBench.java')), 'tests/live-diar/CalibrationBench.java', 'tests/live-diar/LiveBench.java')

def bench(variant, label, out, names):
    run('java', '-Xmx1g', '-cp', f'{work}/classes-{variant}{os.pathsep}{jar}', 'com.voicespace.app.DiarBench',
        model, label, out, work, pcm('noise'), *map(pcm, names))

def turns():
    names = list(SHORT) + list(LONG) + EDGE
    for variant in ('base', 'new'): bench(variant, variant, work/'turns.tsv', names)
    for n in names:
        a, b = ((work/f'{v}.{pcm(n).name}.turns').read_text() for v in ('base', 'new'))
        print(n, 'turns', len(a.splitlines()), 'IDENTICAL' if a == b else 'DIFFERENT')

def time(rounds):
    names = ['900', '901', '899full', '800full']
    for r in range(rounds):
        for n in names:
            for variant in (('base', 'new', 'new', 'base') if r % 2 == 0 else ('new', 'base', 'base', 'new')):
                bench(variant + '-timed', variant, work/'time.tsv', [n])
        print('round', r + 1, 'done', flush=True)

def frontend():
    names = list(SHORT) + list(LONG) + EDGE
    for variant in ('base', 'new', 'new', 'base'):
        print(variant, flush=True)
        run('java', '-cp', f'{work}/classes-{variant}', 'com.voicespace.app.FeatureHash', '7', *map(pcm, names))

def live():
    # CalibrationBench replays a finalized recorder file through follow(32, 8) and stores every committed logit.
    for name in ('901', 'aggyz'):
        digests = []
        for variant in ('base', 'new'):
            stem = work/f'live-{variant}-{name}'; shutil.copy(pcm(name), f'{stem}.pcm')
            run('java', '-cp', f'{work}/classes-{variant}{os.pathsep}{jar}', 'com.voicespace.app.CalibrationBench', stem, model)
            digests.append([hashlib.sha256(Path(f'{stem}.{ext}').read_bytes()).hexdigest() for ext in ('logits', 'turns')])
        print(name, 'live logits', 'IDENTICAL' if digests[0][0] == digests[1][0] else 'DIFFERENT',
              'snapshots', 'IDENTICAL' if digests[0][1] == digests[1][1] else 'DIFFERENT')

def passcheck():
    out = work/'classes-pass'; out.mkdir(exist_ok=True)
    run('javac', '--release', '17', '-encoding', 'UTF-8', '-nowarn', '-cp', jar, '-d', out, src/'NemotronDiarizer.java', src/'NemotronFrontend.java',
        src/'SpeakerAlignment.java', 'tests/evaluation/RecordingStore.java', here/'PassCheck.java')
    for name in ('901', '899full'):
        run('java', '-cp', f'{out}{os.pathsep}{jar}', 'com.voicespace.app.PassCheck', model, pcm(name), work/'recorder.wav')

def tune():
    # Session settings read from system properties in a copy; production keeps its fixed settings.
    text = (src/'NemotronDiarizer.java').read_text('utf8')
    text = splice(text, 'options.setIntraOpNumThreads(Math.max(1, Math.min(4, Runtime.getRuntime().availableProcessors())));',
                  'options.setIntraOpNumThreads(Integer.getInteger("t", 4)); if (System.getProperty("spin") != null) '
                  'options.addConfigEntry("session.intra_op.allow_spinning", System.getProperty("spin"));')
    text = splice(text, 'options.setCPUArenaAllocator(false);', 'options.setCPUArenaAllocator(Boolean.getBoolean("arena"));')
    text = splice(text, 'options.setMemoryPatternOptimization(false);', 'options.setMemoryPatternOptimization(Boolean.getBoolean("pattern"));')
    tuned = work/'tune-src'; tuned.mkdir(exist_ok=True); (tuned/'NemotronDiarizer.java').write_text(text, 'utf8')
    out = work/'classes-tune'; out.mkdir(exist_ok=True)
    run('javac', '--release', '17', '-encoding', 'UTF-8', '-nowarn', '-cp', jar, '-d', out, tuned/'NemotronDiarizer.java',
        src/'NemotronFrontend.java', here/'TuneBench.java')
    run('java', '-cp', f'{out}{os.pathsep}{jar}', 'com.voicespace.app.TuneBench', model, work/'tune.tsv', '4', pcm('901'),
        '-', 'arena=true', 'arena=true,pattern=true', 'spin=0', 't=2', 't=6', 't=8')
    print((work/'tune.tsv').read_text())

def report():
    rows = {}
    for line in (work/'time.tsv').read_text().splitlines():
        label, name, *v = line.split('\t'); rows.setdefault((name, label), []).append(list(map(float, v)))
    cols = ['load', 'diarize', 'features', 'model', 'cache', 'other']
    for (name, label), runs in sorted(rows.items()):
        sec = runs[0][0]; data = [r[1:] + [r[2] - r[3] - r[4] - r[5]] for r in runs]
        cells = [f'{c} {statistics.median(x):.3f} [{min(x):.3f}..{max(x):.3f}]' for c, x in zip(cols, zip(*data))]
        per_minute = statistics.median(r[2] for r in runs) * 60 / sec
        print(f'{name} {sec:.0f}s {label} n={len(runs)}: ' + '  '.join(cells) + f'  diarize s/min {per_minute:.2f}')
    for name in sorted({n for n, _ in rows}):
        b, n = (rows[(name, v)] for v in ('base', 'new'))
        for k, c in ((2, 'diarize'), (3, 'features')):
            d = [x[k] - y[k] for x, y in zip(b, n)]
            print(f'{name} {c}: paired base-new median {statistics.median(d):+.3f}s [{min(d):+.3f}..{max(d):+.3f}], '
                  f'base median {statistics.median(x[k] for x in b):.3f}s')

if __name__ == '__main__':
    cmd = sys.argv[1]
    if cmd == 'time': time(int(sys.argv[2]) if len(sys.argv) > 2 else 3)
    else: {'prepare': prepare, 'turns': turns, 'frontend': frontend, 'live': live, 'pass': passcheck, 'tune': tune, 'report': report}[cmd]()
