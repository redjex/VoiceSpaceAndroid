"""Select only on #901. Evaluate the frozen decoder on independent recordings."""
import itertools
import json
import sys
from pathlib import Path

import numpy as np
from scipy.optimize import linear_sum_assignment
from scipy.ndimage import minimum_filter1d, maximum_filter1d

work = Path('build/live-diar')


def load(ep):
    x = np.fromfile(work/f'{ep}.logits', '>f4').reshape(-1, 8).astype('f')
    assert len(x) == (work/f'{ep}.pcm').stat().st_size//320
    if ep.isdigit():
        subs = json.loads((work/f'{ep}.json').read_text('utf8'))['subs']
        assert all(s['issue'] == int(ep) for s in subs)
        origin = 300 if ep == '800' else 0
        intervals = [(s['stime']-origin, s['etime']-origin, s['author']) for s in subs]
    else:
        lines = [s.split() for s in (work/f'{ep}.rttm').read_text().splitlines()]
        assert all(row[1] == ep for row in lines)
        intervals = [(float(r[3]), float(r[3])+float(r[4]), r[7]) for r in lines]
    intervals = [(a,b,k) for a,b,k in intervals if b>0 and a<len(x)/100]
    ids = sorted({k for _,_,k in intervals}); ref = np.zeros((len(x),len(ids)), 'i')
    for a,b,k in intervals: ref[max(0,round(a*100)):round(b*100), ids.index(k)] = 1
    return ref,x


def decode(x, on, off, attack, release):
    # Trailing windows (no lookahead): stay in the last decisively entered state.
    a = minimum_filter1d(x, attack, axis=0, origin=(attack-1)//2, mode='constant', cval=-np.inf)>on
    b = maximum_filter1d(x, release, axis=0, origin=(release-1)//2, mode='constant', cval=np.inf)<=off
    t = np.arange(1,len(x)+1, dtype='i')[:,None]
    return np.maximum.accumulate(t*a,axis=0)>np.maximum.accumulate(t*b,axis=0)


def errors(ref,h):
    r,k=ref.sum(axis=1), h.sum(axis=1)
    pair=ref.T @ h.astype('i'); i,j=linear_sum_assignment(-pair)
    return np.array([np.maximum(r-k,0).sum(),np.maximum(k-r,0).sum(),np.minimum(r,k).sum()-pair[i,j].sum()])


def score(ep, config):
    ref,x=load(ep); base=x>0
    # Independent parity check against Java's returned turns.
    turns=(work/f'{ep}.turns').read_text().split('snapshot')[-1].splitlines()
    actual=np.zeros_like(base)
    for line in filter(str.strip, turns):
        _,a,b,k=line.split(); actual[int(a)//10:int(b)//10,int(k)-1]=1
    assert np.array_equal(base, actual)
    totals=[]
    for decoder,h in [('base',base),('candidate',decode(x,*config))]:
        err=errors(ref,h); print(ep, decoder, 'speakers',ref.shape[1],'ref seconds',ref.sum()/100,
                                'miss/FA/conf seconds',err/100,'DER %.2f%%'%(100*err.sum()/ref.sum()))
        totals.append(err.sum())
    return np.array([ref.sum(), *totals])


if __name__ == '__main__':
    if sys.argv[1] == 'fit':
        ref,x=load('901'); trials=[]
        for on,off,attack,release in itertools.product([-1,0,1,2,3],[-2,-1,0,1,2],[1,5,12],[1,5,12]):
            if off>on: continue
            cfg=(on,off,attack,release); trials.append((errors(ref,decode(x,*cfg)).sum(),cfg))
        _,cfg=min(trials); print('selected',cfg,'from',len(trials),'on 901 only'); score('901',cfg)
        (work/'frozen.json').write_text(json.dumps(cfg))
    else:
        cfg=json.loads((work/'frozen.json').read_text()); print('frozen:',cfg)
        n,b,c=sum(score(ep,cfg) for ep in sys.argv[2:]); print('pooled baseline / candidate DER %.2f%% / %.2f%%'%(100*b/n,100*c/n))
