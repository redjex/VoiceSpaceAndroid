"""Run from project root. Commands: reference, android, score (see README)."""
import argparse, collections, hashlib, json, os, re, struct, subprocess as sp, sys, wave
from pathlib import Path

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[1]
OUT = ROOT/'build/zip-parity'
OUT.mkdir(parents=True, exist_ok=True)
sys.path[:0] = [str(ROOT/'tests/new-acoustic'), str(OUT/'reference')]
import provision
def normalize(s): return ' '.join(re.findall(r'[^\W_]+',s.lower().replace('ё','е')))

MODEL = provision.ROOT/provision.MODEL
FIX = ROOT/'build/beam-eval'
def rows(path): return [json.loads(s) for s in path.read_text('utf8').splitlines()]
def dump(out,obj): print(json.dumps(obj,ensure_ascii=False), file=out)
def clips():
    with wave.open(str(FIX/'holdout.wav')) as w:
        assert (w.getframerate(), w.getsampwidth(), w.getnchannels()) == (16000,2,1)
        for row in rows(FIX/'clips.jsonl'):
            w.setpos(row['start_sample']); pcm=w.readframes(row['end_sample']-row['start_sample'])
            assert hashlib.sha256(pcm).hexdigest() == row['pcm_sha256']
            yield row,pcm

def reference():
    import numpy as np, sherpa_onnx as sherpa
    assert sherpa.__version__ == '1.12.28'
    asr = sherpa.OfflineRecognizer.from_transducer(**{k:str(MODEL/v) for k,v in zip(
        ['encoder','decoder','joiner','tokens'],provision.WEIGHTS)}, provider='cpu',num_threads=2,
        decoding_method='modified_beam_search',max_active_paths=4,model_type='',debug=True,lm_scale=0.5,lodr_scale=0.01)
    with (OUT/'reference.jsonl').open('w',encoding='utf8') as f:
        for row,pcm in clips():
            s=asr.create_stream(); s.accept_waveform(16000,np.frombuffer(pcm,'<i2').astype('float32')/32768)
            asr.decode_stream(s); r=s.result
            dump(f,dict(id=row['id'],text=r.text,pieces=r.tokens,times=r.timestamps))

def android(serial):
    sdk=Path(os.environ['ANDROID_HOME']); lib=sdk/'platforms/android-35/android.jar'; jar=provision.ROOT/'sherpa.jar'
    classes=OUT/'classes'; classes.mkdir(exist_ok=True)
    sp.run(['javac','--release','8','-cp',os.pathsep.join(map(str,[jar,lib])),'-d',classes,
            HERE/'Probe.java', ROOT/'tests/evaluation/RecordingStore.java',
            next((ROOT/'tests/new-acoustic/java').rglob('ZipformerRecognizer.java'))],check=True)
    dex=OUT/'probe.jar'
    sp.run([sdk/'build-tools/35.0.0/d8.bat','--min-api','26','--lib',lib,'--output',dex,jar,*classes.rglob('*.class')],check=True)
    def adb(*cmd): return sp.check_output([sdk/'platform-tools/adb','-s',serial,*cmd])
    root='/data/local/tmp/voicespace-zip-parity'; remote=root+'/zipformer-ru'; adb('shell','mkdir','-p',remote)
    def push_verify(file,path):
        adb('push',file,path); assert adb('shell','sha256sum',path).decode().split()[0]==hashlib.sha256(file.read_bytes()).hexdigest()
    for name in provision.WEIGHTS: push_verify(MODEL/name,remote+'/'+name)
    abi=adb('shell','getprop','ro.product.cpu.abi').decode().strip()
    push_verify(provision.ROOT/'jniLibs'/abi/'libsherpa-onnx-jni.so',root+'/libsherpa-onnx-jni.so')
    with (OUT/'pcm').open('wb') as f:
        f.write(struct.pack('>i',len(rows(FIX/'clips.jsonl'))))
        for _,pcm in clips(): f.write(struct.pack('>i',len(pcm)//2)+pcm)
    push_verify(OUT/'pcm',root+'/pcm'); push_verify(dex,root+'/probe.jar')
    data=adb('shell',f'CLASSPATH={root}/probe.jar LD_LIBRARY_PATH={root} app_process / com.voicespace.app.Probe {root}')
    (OUT/'android.jsonl').write_bytes(data)

def distance(a,b):
    prev=list(range(len(b)+1))
    for i,x in enumerate(a,1):
        cur=[i]
        for j,y in enumerate(b,1): cur.append(min(cur[-1]+1,prev[j]+1,prev[j-1]+(x!=y)))
        prev=cur
    return prev[-1]

def score():
    vocab=dict((x,int(y)) for x,y in [s.rsplit(maxsplit=1) for s in (MODEL/'tokens.txt').read_text('utf8').splitlines()]); stats={}
    with (OUT/'comparison.jsonl').open('w',encoding='utf8') as f:
        for i,(r,h,a) in enumerate(zip(rows(FIX/'clips.jsonl'),rows(OUT/'reference.jsonl'),rows(OUT/'android.jsonl'),strict=True)):
            assert r['id']==h['id'] and a['index']==i
            for result in [h,a]: result['ids']=[vocab[p.replace(' ','▁')] for p in result['pieces']]
            ref=normalize(r['reference']).split(); assembled=' '.join(a['words']); counts=dict(clips=1,words=len(ref),
                ref_errors=distance(ref,normalize(h['text']).split()), android_errors=distance(ref,normalize(assembled).split()),
                ids_differ=int(h['ids']!=a['ids']),raw_text_differ=int(h['text']!=a['text']),
                direct_differ=int((a['direct_pieces'],a['direct_text'],a['direct_times'])!=(a['pieces'],a['text'],a['times'])),
                assembly_differ=int(assembled!=a['text'].strip()),times_differ=int([round(t*1000) for t in h['times']]!=[round(t*1000) for t in a['times']]))
            stats.setdefault(r['id'].split('/')[0],collections.Counter()).update(counts)
            dump(f,dict(reference=r['reference'],pcm_sha256=r['pcm_sha256'],upstream=h,android=a,counts=counts))
    print(json.dumps(stats,indent=2)); (OUT/'summary.json').write_text(json.dumps(stats,indent=2),'utf8')
    if any(s['assembly_differ'] or s['direct_differ'] for s in stats.values()):
        raise SystemExit('Wrapper output differs from same-runtime upstream decode; inspect comparison.jsonl')

if __name__=='__main__':
    p=argparse.ArgumentParser(); p.add_argument('command',choices=['android','reference','score']); p.add_argument('--serial',default='emulator-5554'); args=p.parse_args()
    for name,digest in provision.WEIGHTS.items(): provision.verify(MODEL/name,digest)
    if args.command=='android': android(args.serial)
    elif args.command=='reference': reference()
    else: score()
