"""Score complete 180s prefix on 10ms grid, no collar, overlap included."""
import json
from pathlib import Path
import numpy as np
from scipy.optimize import linear_sum_assignment

work = Path('build/live-diar')
subs = json.loads((work/'901.json').read_text('utf8'))['subs']
n = 18000
speakers = sorted({s['author'] for s in subs if s['stime'] < 180})
ref = np.zeros((n,len(speakers)), dtype=int)
for s in subs:
    if s['stime'] < 180:
        ref[round(100*s['stime']):round(100*s['etime']),speakers.index(s['author'])] = 1
for which in ('offline','32','24'):
    hyp = np.zeros((n,8), dtype=int)
    delay, costs = [], []
    for line in (work/f'{which}.txt').read_text().splitlines():
        tag, *v = line.split(); v = list(map(int,v))
        if tag == 'turn':
            a,b,k = v; hyp[a//10:b//10,k-1] = 1
        elif tag == 'compute':
            costs = v; first = n*10 + costs[0]
        elif tag == 'snapshot':
            i,available,compute = v; costs.append(compute)
            if i == 1: first = available + compute
            # Arrival-to-publication latency for each emitted frame, ideal real-time input.
            for t in range((i-1)*int(which)*80,min(i*int(which)*80,n*10),10):
                delay.append(available+compute-t)
    pairs = ref.T @ hyp
    rows,cols = linear_sum_assignment(-pairs)
    r,h = ref.sum(axis=1),hyp.sum(axis=1)
    miss = np.maximum(r-h,0).sum(); fa = np.maximum(h-r,0).sum()
    confusion = np.minimum(r,h).sum()-pairs[rows,cols].sum()
    print(which,'ref-sec',r.sum()/100,'miss/fa/conf sec', [x/100 for x in (miss,fa,confusion)],
          'DER%',round(100*(miss+fa+confusion)/r.sum(),2),'first-ms',first,'compute-ms',sum(costs),
          'frame-lag-p50/p95-ms', np.percentile(delay,[50,95]) if delay else 'EOF')
