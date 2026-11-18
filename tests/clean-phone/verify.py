"""Filter the pinned TRAIN partition, keeping whole utterances or nothing."""
from pathlib import Path
import json, hashlib, re
import numpy as np
from pywhispercpp.model import Model

D=Path('build/phone-adapt'); M=Path('build/model-alternative'); H=Path(__file__).parent
def sha(p):
    with p.open('rb') as f: return hashlib.file_digest(f,'sha256').hexdigest()
def words(s): return re.findall(r'[^\W_]+',s.lower().replace('ё','е'))

def main():
    pins=json.loads((H.parent/'phone-adapt/frozen.json').read_text())
    assert sha(D/'manifest.json')==pins['manifest_sha256'] and sha(Path('build/phone-train.parquet'))==pins['shard_sha256']
    weights=Path('tests/evaluation/cache/ggml-small-q5_1.bin'); assert sha(weights)=='ae85e4a935d7a567bd102fe55afc16bb595bdb618e11b2fc7591bc08120411bb'
    whisper=Model(str(weights),n_threads=4,language='ru',no_context=True,temperature=0.,temperature_inc=0.,print_progress=False,context_params={'use_gpu':False})
    vocab=dict((int(i),p) for p,i in [l.rsplit(' ',1) for l in (M/'v3_e2e_ctc_vocab.txt').read_text('utf8').splitlines()]); logs=[]; attempted=0
    for split,id,ref,n,digest in json.loads((D/'manifest.json').read_text('utf8')):
        if split!='train': continue
        p=D/(id+'.pcm'); assert sha(p)==digest
        a=np.fromfile(p,'<i2').astype('f')/32768; assert len(a)==n
        logits=np.fromfile(D/(id+'.f32'),'<f4').reshape(-1,257); assert np.isfinite(logits).all(); x=logits.argmax(1)
        frames=np.where((x!=256)&np.r_[True,x[1:]!=x[:-1]])[0]; text=''.join(vocab[x[i]] for i in frames).replace('▁',' ')
        row={'id':id,'decision':'giga_disagrees'}; logs.append(row)
        if words(ref)!=words(text) or not words(ref): continue
        # Local energy coverage around lexical emissions; reject unaccounted-for active regions.
        ts=(frames+.5)*n/(16000*len(x)); ts=ts[[bool(words(vocab[x[i]].replace('▁',''))) for i in frames]]
        rms=np.sqrt(np.mean(a[:len(a)//320*320].reshape(-1,320)**2,axis=1)); active=np.flatnonzero(rms>=max(.003,.08*np.percentile(rms,95)))*.02+.01
        near=np.min(np.abs(active[:,None]-ts),axis=1) if len(ts) and len(active) else []
        row['decision']='uncovered';
        if len(near)==0 or max(near)>.45 or np.mean(near<=.28)<.95: continue
        hyp=' '.join(s.text for s in whisper.transcribe(a)); attempted+=1
        row.update(decision='accept' if words(ref)==words(hyp) else 'whisper_disagrees',coverage=float(np.mean(near<=.28)),max_distance_s=float(max(near)),whisper=words(hyp),giga=words(text),logits_sha256=sha(D/(id+'.f32')))
        if attempted==128: break
    (H/'verification.json').write_text(json.dumps(logs,ensure_ascii=False,separators=(',',':')),'utf8')
    print('Accepted',sum(r['decision']=='accept' for r in logs),'of',len(logs))
if __name__=='__main__': main()
