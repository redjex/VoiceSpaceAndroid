"""Run after run.py: replay a preexisting mixed-domain recording with both full recognizers."""
from pathlib import Path
import os,json,wave,hashlib,subprocess,sys,shutil
from collections import Counter
sys.path.insert(0,'tests/evaluation'); from asr_edits import tokens,align
work=Path('build/head-tune'); here=Path('tests/head-tune'); ext=Path('build/strong-blind'); assets=Path('build/model-alternative'); dest=work/'merged'; dest.mkdir(exist_ok=True)
def sha(p):
    with p.open('rb') as f: return hashlib.file_digest(f,'sha256').hexdigest()
freeze=json.loads((ext/'paired-freeze.json').read_text()); model=work/'v3_e2e_ctc.head.int8.onnx'
assert sha(model)=='211db816ddc5ea5bd9d902c485d6cb5dd5eae5e524118dba1d7ed81f5e362e39'
for name,key in [('holdout.wav','audioSHA256'),('reference.txt','referenceSHA256'),('clips.jsonl','clipsSHA256')]: assert sha(ext/name)==freeze[key]
rows=json.loads(Path('build/phone-adapt/manifest.json').read_text('utf8')); known={r[4] for r in rows}; ids={r[1] for r in rows}
with wave.open(str(ext/'holdout.wav')) as w:
    assert (w.getnchannels(),w.getframerate(),w.getsampwidth())==(1,16000,2); audio=w.readframes(w.getnframes())
clips=[json.loads(l) for l in (ext/'clips.jsonl').read_text('utf8').splitlines()]; seen=set()
for c in clips:
    h=hashlib.sha256(audio[c['start_sample']*2:c['end_sample']*2]).hexdigest(); assert h==c['pcm_sha256'] and h not in known|seen and Path(c['id']).name not in ids; seen.add(h)
(work/'external.pcm').write_bytes(audio)
for name in ['ru-ctc.lm','v3_e2e_ctc_vocab.txt','v3_e2e_ctc.int8.onnx']:
    base=assets/name; assert sha(base)==freeze['installedModels']['no_backup/speech-compact-v2/'+name]; shutil.copyfile(model if name.endswith('.onnx') else base,dest/name)
jar=Path('build/research/onnxruntime-desktop-1.24.3.jar'); cp=os.pathsep.join(map(str,[work,jar])); subprocess.run(['javac','-encoding','UTF-8','-cp',cp,'-d',work,here/'HeadIO.java'],check=True)
subprocess.run(['java','-Xmx1g','-cp',cp,'com.voicespace.app.HeadIO','recording'],check=True)
ref=tokens((ext/'reference.txt').read_text('utf-8-sig')); assert len(ref)==freeze['referenceWords']; report=dict(clips=len(clips),seconds=len(audio)/32000,reference_words=len(ref),audio_sha256=freeze['audioSHA256'],results={})
for label,name in [('baseline','model-alternative'),('head','merged')]:
    c=Counter(e[0] for e in align(ref,tokens((work/(name+'.txt')).read_text('utf8')))); report['results'][label]=dict(c,errors=sum(c.values()),wer_pct=100*sum(c.values())/len(ref))
(work/'external.json').write_text(json.dumps(report,indent=2)+'\n'); print(json.dumps(report,indent=2))
