"""From repository root: python tests/evaluation/asr_compare.py TAG [--full]"""
from prepare import cache, base
import os, sys, subprocess
from pathlib import Path

tag=sys.argv[1]; work=cache/('classes-'+tag); work.mkdir(exist_ok=True)
src=Path('app/src/main/java/com/voicespace/app'); jar=Path('build/research/onnxruntime-desktop-1.24.3.jar')
recognizer=src/'GigaAmRecognizer.java'; boundary=src/'AsrBoundary.java'
frontend=src/'GigaAmFrontend.java'
if '--prior-frontend' in sys.argv:
    frontend=work/frontend.name
    frontend.write_bytes(subprocess.check_output(['git','cat-file','blob','890ea346f9db66c53a5b419e1d030dd83853e0f3']))
if '--wide-cut' in sys.argv:
    code=boundary.read_text('utf8'); assert code.count('limit - 3 * RATE')==1
    boundary=work/boundary.name; boundary.write_text(code.replace('limit - 3 * RATE','limit - 8 * RATE'),'utf8')
if '--baseline' in sys.argv:
    # Reference implementation differs only in this blank logit offset.
    code=recognizer.read_text('utf8'); assert code.count('logits[blank] += blankBias;')==1
    recognizer=work/recognizer.name; recognizer.write_text(code.replace('logits[blank] += blankBias;', ''),'utf8')
subprocess.run(['javac','--release','17','-encoding','UTF-8','-cp',jar,'-d',work,
    boundary,frontend,recognizer,base/'RecordingStore.java',base/'AsrBench.java'],check=True)
groups=['confirmation'] if '--confirm' in sys.argv else ['holdout']
if '--round2-final' in sys.argv: groups=['round2-final']
files=sorted(p.relative_to(Path.cwd()).as_posix() for g in groups for p in (cache/g).glob('*.wav')); assert len(files)==(4 if groups==['round2-final'] else 2)
if '--full' in sys.argv:
    for g,n in [('podlodka',20),('radio-t',1),('standup',1),('asr_calls_2_val',100),('public_youtube700_val',100)]:
        paths=sorted(p.relative_to(Path.cwd()).as_posix() for p in (cache/g).rglob('*.wav')); assert len(paths)==n
        files.extend(paths)
lst=work/'inputs'; lst.write_text('\n'.join(files),'utf8')
models=Path('build/research/models')
if '--fp32' in sys.argv:
    original=models; models=cache/'models-fp32'; models.mkdir(exist_ok=True)
    for suffix in ('encoder.onnx','decoder.onnx','joint.onnx','vocab.txt'):
        name='v3_e2e_rnnt_'+suffix
        if not (models/name).exists(): os.link(original/name,models/name)
subprocess.run(['java','-Xmx3g','-cp',str(work)+os.pathsep+str(jar),'com.voicespace.app.AsrBench',
    models,lst,cache/(tag+'.tsv')],check=True)
