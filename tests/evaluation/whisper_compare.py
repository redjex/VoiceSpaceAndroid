from prepare import cache
from pywhispercpp.model import Model
import wave, numpy as np, time, hashlib

weights=cache/'ggml-small-q5_1.bin'
with weights.open('rb') as f: assert hashlib.file_digest(f,'sha256').hexdigest()=='ae85e4a935d7a567bd102fe55afc16bb595bdb618e11b2fc7591bc08120411bb'
m=Model(str(weights),n_threads=2,language='ru',temperature=0.0,
        temperature_inc=0.0,print_progress=False,print_realtime=False,context_params={'use_gpu':False})
with (cache/'whisper.tsv').open('w',encoding='utf8') as out:
    for p in sorted((cache/'holdout').glob('*.wav')):
        with wave.open(str(p)) as f: pcm=np.frombuffer(f.readframes(f.getnframes()),'<i2').astype('float32')/32768
        start=time.perf_counter(); hyp=' '.join(s.text.strip() for s in m.transcribe(pcm)); elapsed=time.perf_counter()-start
        print(p.name,elapsed,hyp,sep='\t',file=out,flush=True)
