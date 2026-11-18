"""Run from repo root. Refuses any source other than the pinned TRAIN shard."""
import hashlib, io, json, re
from pathlib import Path
import numpy as np
import pyarrow.parquet as pq
import soundfile as sf
from scipy.signal import resample_poly
from math import gcd

out=Path('build/phone-adapt'); out.mkdir(exist_ok=True)
src=Path('build/phone-train.parquet')
assert hashlib.file_digest(src.open('rb'),'sha256').hexdigest()=='1c241caa31e716645757f3fd99b1db0ebbec291a32821d439410a5a6bd4be153'
seen=set(); rows=[]; counts={'dev':0,'train':0}
for batch in pq.ParquetFile(src).iter_batches(batch_size=24):
    for r in batch.to_pylist():
        name=r['audio_filename']; text=' '.join(r['text'].lower().split())
        if not re.fullmatch(r'[a-f0-9]+\.wav',name) or not re.fullmatch('[а-яё ]+',text): continue
        if not .4<=r['duration']<=15: continue
        pcm,rate=sf.read(io.BytesIO(r['audio']['bytes']),dtype='float32'); assert pcm.ndim==1
        if rate!=16000: pcm=resample_poly(pcm,16000//gcd(rate,16000),rate//gcd(rate,16000))
        data=np.clip(np.rint(pcm*32768),-32768,32767).astype('<i2').tobytes()
        sha=hashlib.sha256(data).hexdigest(); split='dev' if int(sha[:8],16)%8==0 else 'train'
        limit=160 if split=='dev' else 1024
        if sha in seen or name in seen or counts[split]>=limit: continue
        seen.update([sha,name]); counts[split]+=1; (out/(name+'.pcm')).write_bytes(data)
        rows.append([split,name,text,len(data)//2,sha])
    if counts=={'dev':160,'train':1024}: break
assert counts=={'dev':160,'train':1024}
(out/'manifest.json').write_text(json.dumps(rows,ensure_ascii=False,separators=(',',':')),'utf8')
(out/'ids').write_text('\n'.join(r[1] for r in rows),'ascii')
print(counts)
