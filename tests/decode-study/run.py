"""Desktop paired runner for the production GigaAM recognizer.
From repository root: python tests/decode-study/run.py TAG [--before] [--src DIR] [--sets a,b] [--selector N] [-D key=value ...]
Compiles AsrBoundary/GigaAmFrontend/GigaAmRecognizer from DIR (default: production sources),
decodes every fixture in the named sets and writes build/decode-study/TAG.tsv."""
import argparse, os, subprocess, sys
from pathlib import Path
root = Path(__file__).resolve().parents[2]
ev = root/'tests/evaluation'; cache = ev/'cache'; work = root/'build/decode-study'
jar = root/'build/research/onnxruntime-desktop-1.24.3.jar'
MONTAGES = ['beam-eval','beam-blind','ctc-fusion-blind','chunk-blind','phone-blind','clean-phone-blind','distinct-blind','strong-blind']
CLIPS = {'podlodka':20,'radio-t':1,'standup':1,'asr_calls_2_val':100,'public_youtube700_val':100,'holdout':2,'confirmation':2,'round2-final':4}
def files(name):
    if name in MONTAGES: return [root/'build'/name/'holdout.wav']
    if name in CLIPS:
        paths = sorted((cache/name).rglob('*.wav')); assert len(paths) == CLIPS[name], (name, len(paths)); return paths
    d = work/'sets'/name; paths = sorted(d.rglob('*.wav')); assert paths, name; return paths
if __name__ == '__main__':
    p = argparse.ArgumentParser(); p.add_argument('tag'); p.add_argument('--src', default=str(root/'app/src/main/java/com/voicespace/app'))
    p.add_argument('--sets', default=','.join(MONTAGES[:2])); p.add_argument('--selector', default='1'); p.add_argument('-D', action='append', default=[]); p.add_argument('--before', action='store_true')
    a = p.parse_args(); src = Path(a.src); classes = work/('classes-'+a.tag); classes.mkdir(parents=True, exist_ok=True)
    if a.before:  # the recognizer as committed before the onset-aware blank bias
        src = classes/'src'; src.mkdir(exist_ok=True)
        for n in ('AsrBoundary.java','GigaAmFrontend.java'): (src/n).write_bytes((Path(a.src)/n).read_bytes())
        (src/'GigaAmRecognizer.java').write_bytes(subprocess.check_output(['git','cat-file','blob','62730980fd4d2dd83c49737d79b5acc4738e0021'], cwd=root))
    subprocess.run(['javac','--release','17','-encoding','UTF-8','-nowarn','-cp',str(jar),'-d',str(classes)] +
        [str(src/n) for n in ('AsrBoundary.java','GigaAmFrontend.java','GigaAmRecognizer.java')] +
        [str(ev/'RecordingStore.java'), str(ev/'AsrBench.java')], check=True)
    lst = classes/'inputs'; lst.write_text('\n'.join(f.relative_to(root).as_posix() for s in a.sets.split(',') for f in files(s)), 'utf8')
    subprocess.run(['java','-Xmx3g'] + ['-D'+d for d in a.D] + ['-cp', str(classes)+os.pathsep+str(jar), 'com.voicespace.app.AsrBench',
        str(root/'build/research/models'), str(lst), str(work/(a.tag+'.tsv')), a.selector], check=True, cwd=root)
