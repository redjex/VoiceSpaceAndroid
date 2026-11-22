"""DER of DiarBench turn files against the labels used by tests/evaluation and tests/live-diar.
python tests/diar-speed/der.py LABEL [LABEL ...]   (10 ms grid, no collar, overlap included, best 1:1 mapping)"""
import json, sys
from pathlib import Path
import numpy as np
from scipy.optimize import linear_sum_assignment
work = Path('build/diar-speed'); live = Path('build/live-diar')

def reference(ep, frames):
    if ep == '900': intervals = json.loads(Path('tests/evaluation/cache/radio-t/900.labels').read_text('utf8'))
    elif ep.isdigit():
        origin = 300 if ep == '800' else 0
        intervals = [(s['stime'] - origin, s['etime'] - origin, s['author']) for s in json.loads((live/f'{ep}.json').read_text('utf8'))['subs']]
    else:
        rows = [s.split() for s in (live/f'{ep}.rttm').read_text().splitlines()]
        intervals = [(float(r[3]), float(r[3]) + float(r[4]), r[7]) for r in rows]
    intervals = [(a, b, k) for a, b, k in intervals if b > 0 and a < frames / 100]
    ids = sorted({k for _, _, k in intervals}); ref = np.zeros((frames, len(ids)), int)
    for a, b, k in intervals: ref[max(0, round(a * 100)):round(b * 100), ids.index(k)] = 1
    return ref

for label in sys.argv[1:]:
    total = np.zeros(4)
    for ep in ('900', '901', '800', 'aepyx', 'aggyz'):
        size = (work/'900.pcm' if ep == '900' else live/f'{ep}.pcm').stat().st_size // 320
        ref = reference(ep, size); hyp = np.zeros((size, 8), int)
        for line in (work/f'{label}.{ep}.pcm.turns').read_text().splitlines():
            k, a, b = map(int, line.split()); hyp[a // 10:b // 10, k - 1] = 1
        r, h = ref.sum(1), hyp.sum(1); pair = ref.T @ hyp; i, j = linear_sum_assignment(-pair)
        err = np.array([np.maximum(r - h, 0).sum(), np.maximum(h - r, 0).sum(), np.minimum(r, h).sum() - pair[i, j].sum(), r.sum()]) / 100
        total += err
        print(f'{label} {ep}: miss/FA/conf {err[0]:.2f}/{err[1]:.2f}/{err[2]:.2f} s of {err[3]:.2f}  DER {100 * err[:3].sum() / err[3]:.2f}%  channels {int((hyp.sum(0) > 0).sum())}')
    print(f'{label} pooled DER {100 * total[:3].sum() / total[3]:.2f}%')
