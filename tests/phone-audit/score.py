"""Write only counts, anonymous clip digests and relative time intervals."""
from collections import Counter
from pathlib import Path
import re, json, sys
from infer import W,H,rows,sha,manifest

def tokens(s): return re.findall(r'[^\W_]+',s.lower().replace('ё','е'))

def align(a,b):
    """(operation, ref index/gap, hyp index/gap); ties diagonal, deletion, insertion."""
    d=[list(range(len(b)+1))]
    for i,x in enumerate(a,1):
        row=[i]; prev=d[-1]
        for j,y in enumerate(b,1): row.append(min(prev[j-1]+(x!=y),prev[j]+1,row[-1]+1))
        d.append(row)
    i,j=len(a),len(b); ops=[]
    while i or j:
        if i and j and d[i][j]==d[i-1][j-1]+(a[i-1]!=b[j-1]):
            i-=1; j-=1; op='M' if a[i]==b[j] else 'S'
        elif i and d[i][j]==d[i-1][j]+1: i-=1; op='D'
        else: j-=1; op='I'
        ops.append((op,i,j))
    return ops[::-1]

def speaker(start,end,turns):
    active=Counter()
    for a,b,s in turns: active[s]+=max(0,min(b,end)-max(a,start))
    order=active.most_common(); n=end-start
    if n>0 and order and order[0][1]>=.5*n and (len(order)==1 or order[1][1]<.25*n): return str(order[0][0])
    return '?'

def main():
    source=json.loads((W/'source.json').read_text()); wav=source.pop('sample')
    whisper=dict(json.loads(line) for line in (W/'whisper.jsonl').read_text('utf8').splitlines()); java={}
    for line in (W/'java.tsv').read_text('utf8').splitlines():
        name,turns,hyp=line.split('\t'); java[name]=([list(map(int,t.split(','))) for t in turns.split(';') if t],tokens(hyp))
    assert len(rows)==len(whisper)==len(java)==48
    cases=[];summary=Counter(); sums=[Counter(),Counter()]
    for _,name,text,n,digest in rows:
        ref=tokens(text); turns,g=java[name]; w=[]; times=[]; speakers=[]
        for item in whisper[digest]:
            ts=[round(item['start']*1000),round(item['end']*1000)]
            for tok in tokens(item['word']):
                w.append(tok); times.append(ts); speakers.append(speaker(*ts,turns))
        ga=align(ref,g); wa=align(ref,w); gi={j:i for op,i,j in ga if op=='I'}; wi={j:i for op,i,j in wa if op=='I'}
        # Exact consecutive common runs; both must also be insertions at the same reference gap.
        runs=[]; prev=(-2,-2,-1)
        for op,i,j in align(g,w):
            if op=='M' and i in gi and j in wi and gi[i]==wi[j]:
                if prev!=(i-1,j-1,gi[i]): runs.append([])
                runs[-1].append(j); prev=(i,j,gi[i])
        coverage={str(s):Counter() for _,_,s in turns}
        giga_exact={i for op,i,_ in ga if op=='M'}
        consensus_matches=Counter()
        for op,i,j in wa:
            if op!='D': coverage.setdefault(speakers[j],Counter())[op]+=1
            if op=='M' and i in giga_exact: consensus_matches[speakers[j]]+=1
        passages=[];supported=False
        for run in runs:
            if len(run)<2: continue
            sp={speakers[j] for j in run}; other=set(coverage)-sp-{'?'}
            strict=(len(sp)==1 and '?' not in sp and coverage[next(iter(sp))]['M']==0 and any(coverage[s]['M']>=2 for s in other))
            supported|=strict
            passages.append(dict(ms=[times[run[0]][0],times[run[-1]][1]],words=len(run),speaker=sorted(sp),side_proxy=strict))
        counts=[Counter(op for op,_,_ in alignment) for alignment in (ga,wa)]
        for a,b in zip(sums,counts): a.update(b)
        label=('side_proxy' if supported else 'shared_passage_side_ambiguous' if passages else 'insertion_unresolved' if gi or wi else 'no_insertion')
        summary[label]+=1
        cases.append(dict(pcm=digest,wav=wav[digest],samples=n,ref=len(ref),giga=counts[0],whisper=counts[1],turns_ms=turns,speakers=coverage,both_match_by_speaker=consensus_matches,passages=passages,label=label))
    files=[W/'small.pt',*Path('build/nemotron').glob('model_quantized.onnx*'),*[Path('build/model-alternative')/n for n in ['v3_e2e_ctc.int8.onnx','v3_e2e_ctc_vocab.txt','ru-ctc.lm']]]
    result=dict(source=source,manifest_sha256=sha(manifest),models={p.name:sha(p) for p in files},summary=summary,giga=sums[0],whisper=sums[1],cases=cases)
    path=H/'evidence.json'
    if '--write' in sys.argv: path.write_text(json.dumps(result,ensure_ascii=True,indent=1)+'\n','ascii')
    else: assert result==json.loads(path.read_text())
    print(summary,sums)
if __name__=='__main__': main()
