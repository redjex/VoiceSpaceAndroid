"""Exact WER over the Cartesian product of whole-chunk N-best lists."""
from pathlib import Path
import hashlib, json, math, re, sys, wave


def tokens(s):
    return tuple(re.findall(r'[^\W_]+', s.lower().replace('ё', 'е')))


def oracle(chunks, ref):
    # D[j] = minimum distance to reference[:j]. At a fork each alternative
    # inherits the SAME row. Merge only at its end; never switch mid-chunk.
    row = list(range(len(ref)+1))
    history = []
    for choices in chunks:
        endpoints = []
        for rank, words in enumerate(choices, 1):
            d = row
            origin = list(range(len(d)))
            for w in words:
                nd, no = [d[0]+1], [origin[0]]
                for j, r in enumerate(ref, 1):
                    a, b, c = d[j-1]+(w != r), d[j]+1, nd[-1]+1
                    v = min(a,b,c)
                    nd.append(v)
                    no.append(origin[j-1] if v == a else origin[j] if v == b else no[-1])
                d, origin = nd, no
            endpoints.append([(v,rank,j) for v,j in zip(d,origin)])
        winners = list(map(min,zip(*endpoints)))
        row = [x[0] for x in winners]
        history.append(winners)
    j = len(ref); ranks = []
    for winners in reversed(history):
        _, rank, j = winners[j]; ranks.append(rank)
    return row[-1], ranks[::-1]


def main(fixture):
    work = fixture/'oracle'
    raw = []; spans = []; mass = []
    for line in (work/'nbest.tsv').read_text('utf8').splitlines():
        a,b,k,m,text = line.split('\t'); a,b,k,m = int(a),int(b),int(k),float(m)
        if k == 1:
            assert a == (spans[-1][1] if spans else 0) and a < b
            spans.append((a,b)); raw.append([]); mass.append([])
        assert spans[-1] == (a,b) and k == len(raw[-1])+1 <= 4 and text not in raw[-1]
        assert math.isfinite(m) and (not mass[-1] or m <= mass[-1][-1])
        raw[-1].append(text); mass[-1].append(m)
    with wave.open(str(fixture/'holdout.wav')) as w:
        assert spans[-1][1] == w.getnframes()
    ref = tokens((fixture/'reference.txt').read_text('utf8'))
    chunks = [[tokens(s) for s in choices] for choices in raw]
    edits,ranks = oracle(chunks,ref)
    base = oracle([[c[0]] for c in chunks],ref)[0]
    assert oracle([[c[k-1]] for c,k in zip(chunks,ranks)],ref)[0] == edits
    report = dict(referenceWords=len(ref),chunks=len(chunks),rawDistinct=sum(map(len,raw)),
                  normalizedDistinct=sum(len(set(c)) for c in chunks),rank1Edits=base,oracleEdits=edits,
                  rank1WER=base/len(ref),oracleWER=edits/len(ref),recoverableFraction=(base-edits)/base if base else None,
                  oracleChoiceRanks=ranks,sha256={p.name:hashlib.sha256(p.read_bytes()).hexdigest() for p in
                      [fixture/'holdout.wav',fixture/'reference.txt',work/'nbest.tsv']})
    android = fixture/'android-width-4.json'
    if android.exists():
        hyp = tokens(' '.join(s['text'] for s in json.loads(android.read_text('utf8'))['segments']))
        report['androidRank1Identical'] = hyp == sum((c[0] for c in chunks), ())
    print(json.dumps(report,indent=2))
    (work/'metrics.json').write_text(json.dumps(report,indent=2)+'\n','utf8')


if __name__ == '__main__':
    main(Path(sys.argv[1]) if len(sys.argv)>1 else Path('build/beam-eval'))
