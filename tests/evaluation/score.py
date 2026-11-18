from prepare import base,cache
from pathlib import Path
from collections import Counter, defaultdict
import re,json,hashlib
import numpy as np
from scipy.optimize import linear_sum_assignment

def words(s): return re.findall(r'[^\W_]+',s.lower().replace('ё','е'))

def edits(a,b):
    prev=list(range(len(b)+1))
    for i,x in enumerate(a,1):
        cur=[i]
        for j,y in enumerate(b,1): cur.append(min(prev[j]+1,cur[-1]+1,prev[j-1]+(x!=y)))
        prev=cur
    return prev[-1]

def der(ref,hyp,nsamples):
    # Score at 10 ms frame centers over the complete recording; no collar. Include overlap.
    t=(np.arange(nsamples//160)+.5)/100
    def masks(segs):
        speakers=sorted(set(z for _,_,z in segs)); m=np.zeros((len(t),len(speakers)),int)
        for s,e,z in segs: m[(s<=t)&(t<e),speakers.index(z)]=1
        return m
    a,b=masks(ref),masks(hyp); ov=a.T@b; i,j=linear_sum_assignment(-ov)
    r=a.sum(1); h=b.sum(1); total=int(r.sum()); assert total
    miss=int(np.maximum(r-h,0).sum()); fa=int(np.maximum(h-r,0).sum()); conf=int(np.minimum(r,h).sum()-ov[i,j].sum())
    return dict(ref_speakers=a.shape[1],hyp_speakers=b.shape[1],ref_speaker_sec=total/100,miss_sec=miss/100,false_alarm_sec=fa/100,confusion_sec=conf/100,DER=(miss+fa+conf)/total)

stats=defaultdict(Counter); diar={}
with (base/'results.jsonl').open('w',encoding='utf8') as out:
    for name,expected in [('open',200),('shows',21),('standup',1)]:
        lines=(cache/(name+'.out')).read_text('utf8').splitlines(); assert len(lines)==expected
        for line in lines:
            path,n,hyp,turns=line.split('\t'); p=Path(path); ident=p.resolve().relative_to(cache).as_posix(); group=ident.split('/')[0]; n=int(n)
            ref=p.with_suffix('.txt').read_text('utf-8-sig').strip(); a,b=words(ref),words(hyp); err=edits(a,b)
            ts=[list(map(int,q.split(','))) for q in turns.split(';') if q]; st=stats[group]
            st.update(clips=1,samples=n,ref_words=len(a),edits=err)
            entry=dict(id=ident,sha256=hashlib.sha256(p.read_bytes()).hexdigest(),ref_sha256=hashlib.sha256(ref.encode()).hexdigest(),samples=n,hyp_sha256=hashlib.sha256(hyp.encode()).hexdigest(),ref_words=len(a),edits=err,turns_ms=ts)
            if p.with_suffix('.labels').exists():
                diar[ident]=der(json.loads(p.with_suffix('.labels').read_text('utf8')),[(s/1000,e/1000,z) for s,e,z in ts],n)
            print(json.dumps(entry,ensure_ascii=False),file=out)
for g,s in stats.items(): s['WER']=s['edits']/s['ref_words']; s['seconds']=s.pop('samples')/16000
print(json.dumps(dict(asr=stats,diarization=diar),indent=2))
(base/'metrics.json').write_text(json.dumps(dict(asr=stats,diarization=diar),indent=2)+'\n','utf8')
