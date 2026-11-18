"""Keep the reference index during standard word-error traceback for localization."""
from collections import Counter, defaultdict
import json, re
from run import HERE, FIX, clips

def tokens(text):
    return re.findall(r'[^\W_]+',text.lower().replace('ё','е'))

def trace(a,b):
    rows = [list(range(len(b)+1))]
    for i,x in enumerate(a,1):
        row,prev = [i],rows[-1]
        for j,y in enumerate(b,1):
            row.append(min(prev[j-1]+(x!=y),prev[j]+1,row[-1]+1))
        rows.append(row)
    i,j = len(a),len(b)
    while i or j:
        v = rows[i][j]
        if i and j and rows[i-1][j-1]+(a[i-1]!=b[j-1])==v:
            i-=1; j-=1
            yield i, '=' if a[i]==b[j] else 'S'
        elif i and rows[i-1][j]+1==v:
            i-=1
            yield i,'D'
        else:
            j-=1
            yield max(0,i-1),'I'  # preceding word; leading insertions use first

def main():
    hyps = dict(s.split('\t',1) for s in (HERE/'hypotheses.tsv').read_text('utf8').splitlines())
    rows,refs,locations = clips(),[],[]
    assert len(rows)==200 and set(hyps)=={'montage',*(c['id'] for c in rows)}
    counts = defaultdict(Counter)
    def score(mode,a,b,loc):
        for idx,op in trace(a,b):
            dom,pos = loc[idx]
            for d in (dom,'all'):
                for p in (pos,'all'):
                    counts[mode,d,p][op]+=1
    joined_sep = []
    for c in rows:
        dom = {'asr_calls_2_val':'calls','public_youtube700_val':'YouTube'}[c['id'].split('/')[0]]
        a,b = tokens(c['reference']),tokens(hyps[c['id']]); assert a
        loc = [(dom,'edge' if k in (0,len(a)-1) else 'interior') for k in range(len(a))]
        score('separate',a,b,loc)
        refs.extend(a); locations.extend(loc); joined_sep.extend(b)
    assert refs==tokens((FIX/'reference.txt').read_text('utf-8-sig'))
    score('montage',refs,tokens(hyps['montage']),locations)
    score('separate_global_alignment',refs,joined_sep,locations)
    summary=[]
    for (mode,domain,position),c in sorted(counts.items()):
        n=c['=']+c['S']+c['D']; sd=c['S']+c['D']; edits=sd+c['I']
        summary.append(dict(mode=mode,domain=domain,position=position,words=n,
                            S=c['S'],D=c['D'],I=c['I'],edits=edits,
                            sdPct=round(100*sd/n,4),werPct=round(100*edits/n,4)))
    (HERE/'results.json').write_text(json.dumps(summary,indent=2)+'\n','utf8')
    for r in summary:
        print('{mode:26s} {domain:8s} {position:9s} {words:4} {S:3} {D:3} {I:2} {sdPct:7.2f} {werPct:7.2f}'.format(**r))

if __name__=='__main__': main()
