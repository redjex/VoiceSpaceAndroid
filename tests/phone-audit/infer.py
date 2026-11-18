"""From repo root: python tests/phone-audit/infer.py {inspect,java,whisper}."""
import hashlib, json, sys, subprocess, os, io
from collections import Counter
from pathlib import Path
import numpy as np

W=Path('build/phone-audit'); A=Path('build/phone-adapt'); H=Path('tests/phone-audit'); W.mkdir(exist_ok=True)
def sha(p):
    with p.open('rb') as f: return hashlib.file_digest(f,'sha256').hexdigest()
manifest=A/'manifest.json'
assert sha(manifest)==json.loads(Path('tests/phone-adapt/frozen.json').read_text())['manifest_sha256']
rows=sorted((r for r in json.loads(manifest.read_text('utf8')) if r[0]=='train'),key=lambda r:r[4])[:48]
for _,name,_,_,digest in rows: assert sha(A/(name+'.pcm'))==digest

def main(mode):
    if mode=='inspect':
        sys.path.insert(0,str(Path('build/phone-deps').resolve()))
        import pyarrow.parquet as pq, soundfile as sf
        src=Path('build/phone-train.parquet'); shard=sha(src)
        assert shard=='1c241caa31e716645757f3fd99b1db0ebbec291a32821d439410a5a6bd4be153'
        hist=Counter(); meta={}; index={r[1]:r for r in rows}
        for batch in pq.ParquetFile(src).iter_batches(batch_size=32):
            for r in batch.to_pylist():
                blob=r['audio']['bytes']; f=sf.info(io.BytesIO(blob)); hist[f'{f.format}/{f.subtype}/{f.samplerate}Hz/{f.channels}ch']+=1
                name=r['audio_filename']
                if name in index:
                    assert ' '.join(r['text'].lower().split())==index[name][2]
                    samples,rate=sf.read(io.BytesIO(blob),dtype='int16'); assert rate==16000 and samples.ndim==1
                    assert hashlib.sha256(samples.astype('<i2').tobytes()).hexdigest()==index[name][4]
                    meta[index[name][4]]=hashlib.sha256(blob).hexdigest()
        assert len(meta)==len(rows)
        (W/'source.json').write_text(json.dumps(dict(shard=shard,formats=hist,sample=meta),indent=2))
    elif mode=='java':
        src=Path('app/src/main/java/com/voicespace/app'); jar=Path('build/research/onnxruntime-desktop-1.24.3.jar')
        (W/'ids').write_text('\n'.join(r[1] for r in rows),'ascii')
        subprocess.run(['javac','-encoding','UTF-8','--release','17','-cp',jar,'-d',W,*[src/(s+'.java') for s in ('GigaAmRecognizer','AsrBoundary','GigaAmFrontend','NemotronDiarizer','NemotronFrontend')],'tests/evaluation/RecordingStore.java',H/'Infer.java'],check=True)
        subprocess.run(['java','-Xmx768m','-cp',str(W)+os.pathsep+str(jar),'com.voicespace.app.Infer'],check=True)
    elif mode=='whisper':
        import torch, whisper
        torch.set_num_threads(4); model=whisper.load_model('small',device='cpu',download_root=str(W))
        with (W/'whisper.jsonl').open('w',encoding='utf8') as out:
            for _,name,_,_,digest in rows:
                x=np.fromfile(A/(name+'.pcm'),'<i2').astype('float32')/32768
                result=model.transcribe(x,language='ru',temperature=0,word_timestamps=True,condition_on_previous_text=False,fp16=False)
                words=[w for seg in result['segments'] for w in seg['words']]
                print(json.dumps([digest,words],ensure_ascii=False),file=out,flush=True)
    else: raise ValueError(mode)
if __name__=='__main__': main(sys.argv[1])
