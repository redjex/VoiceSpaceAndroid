"""Word edits per corpus. python tests/decode-study/score.py TAG [TAG ...] [--json]
Montages get one alignment over the whole recording, split by source through the reference position;
separately decoded clips are aligned one by one and summed."""
import json, re, sys
from collections import Counter, defaultdict
from pathlib import Path
root = Path(__file__).resolve().parents[2]; work = root/'build/decode-study'; cache = root/'tests/evaluation/cache'
def tokens(t): return re.findall(r'[^\W_]+', t.lower().replace('ё','е'))
def align(a, b):
    rows = [list(range(len(b)+1))]
    for i, x in enumerate(a, 1):
        row = [i]; prev = rows[-1]
        for j, y in enumerate(b, 1): row.append(min(prev[j-1]+(x != y), prev[j]+1, row[-1]+1))
        rows.append(row)
    edits = []; i, j = len(a), len(b)
    while i or j:
        v = rows[i][j]
        if i and j and rows[i-1][j-1]+(a[i-1] != b[j-1]) == v:
            if a[i-1] != b[j-1]: edits.append(('S', i-1))
            i -= 1; j -= 1
        elif i and rows[i-1][j]+1 == v: i -= 1; edits.append(('D', i))
        else: j -= 1; edits.append(('I', max(0, i-1)))
    return edits
def score(tag):
    out = defaultdict(Counter)
    for line in (work/(tag+'.tsv')).read_text('utf8').splitlines():
        name, elapsed, hyp = line.split('\t'); path = root/name
        if path.name == 'holdout.wav' and (path.parent/'clips.jsonl').exists():
            clips = [json.loads(l) for l in (path.parent/'clips.jsonl').read_text('utf8').splitlines()]
            owner = []
            for c in clips: owner += [c['id'].split('/')[0].replace('asr_calls_2_val','calls').replace('public_youtube700_val','youtube')]*len(c['reference'].split())
            ref = tokens((path.parent/'reference.txt').read_text('utf8')); assert len(ref) == len(owner)
            for g in set(owner): out[path.parent.name+'/'+g]['ref'] += owner.count(g)
            for op, pos in align(ref, tokens(hyp)): out[path.parent.name+'/'+owner[pos]].update([op, 'edits'])
            out[path.parent.name+'/all'].update(elapsed=float(elapsed))
        else:
            rel = path.relative_to(cache) if cache in path.parents else path.relative_to(work/'sets')
            group = '/'.join(rel.parts[:2]) if rel.parts[0].endswith('-clips') else rel.parts[0] if rel.parts[0] not in ('holdout','confirmation','round2-final') else rel.parts[0]+'/'+path.stem
            ref = tokens(path.with_suffix('.txt').read_text('utf-8-sig'))
            out[group]['ref'] += len(ref); out[group]['elapsed'] += float(elapsed)
            for op, _ in align(ref, tokens(hyp)): out[group].update([op, 'edits'])
    return out
if __name__ == '__main__':
    tags = [t for t in sys.argv[1:] if not t.startswith('--')]; scores = {t: score(t) for t in tags}
    if '--json' in sys.argv: print(json.dumps(scores, indent=1, ensure_ascii=False)); sys.exit()
    keys = sorted({k for s in scores.values() for k in s if not k.endswith('/all')})
    print('corpus'.ljust(34)+'ref'.rjust(6)+''.join(t.rjust(22) for t in tags))
    tot = Counter()
    for k in keys:
        row = k.ljust(34)+str(max(s[k]['ref'] for s in scores.values())).rjust(6)
        for t in tags:
            c = scores[t].get(k)
            row += (f"{c['edits']} ({c['S']}/{c['D']}/{c['I']})" if c else '-').rjust(22)
            if c: tot[t] += c['edits']; tot[t+'ref'] += c['ref']
        print(row)
    print('TOTAL'.ljust(40)+''.join(f"{tot[t]}/{tot[t+'ref']}".rjust(22) for t in tags))
