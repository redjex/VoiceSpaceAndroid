"""Token-level Levenshtein traceback. Usage: python .../asr_edits.py TAG [TAG ...]."""
from collections import Counter,defaultdict
from prepare import cache
from pathlib import Path
import hashlib,json,re,sys,wave

def tokens(text): return re.findall(r'[^\W_]+',text.lower().replace('ё','е'))

def align(a,b, *, positions=False):
    rows=[list(range(len(b)+1))]
    for i,x in enumerate(a,1):
        row=[i]; prev=rows[-1]
        for j,y in enumerate(b,1): row.append(min(prev[j-1]+(x!=y),prev[j]+1,row[-1]+1))
        rows.append(row)
    edits=[]; i,j=len(a),len(b)
    while i or j:
        v=rows[i][j]
        if i and j and rows[i-1][j-1]+(a[i-1]!=b[j-1])==v:
            if a[i-1]!=b[j-1]: edits.append(('S',a[i-1],b[j-1],i-1))
            i-=1; j-=1
        elif i and rows[i-1][j]+1==v: i-=1; edits.append(('D',a[i],'',i))
        else: j-=1; edits.append(('I','',b[j],max(0,i-1)))
    return [e if positions else e[:3] for e in reversed(edits)]

def score(tag):
    groups=defaultdict(Counter); details=[]
    for line in (cache/(tag+'.tsv')).read_text('utf8').splitlines():
        name,elapsed,hyp=line.split('\t'); path=Path(name)
        if path.parent==Path('.'): path=cache/'holdout'/name
        ident=path.resolve().relative_to(cache); group=ident.stem if ident.parts[0] in ('holdout','confirmation') else ident.parts[0]
        ref=path.with_suffix('.txt').read_text('utf-8-sig'); a=tokens(ref); e=align(a,tokens(hyp)); cnt=Counter(op for op,_,_ in e)
        with wave.open(str(path)) as wav: seconds=wav.getnframes()/wav.getframerate()
        groups[group].update(cnt); groups[group].update(ref=len(a),edits=len(e),seconds=seconds,elapsed=float(elapsed),clips=1)
        details.append(dict(id=ident.as_posix(),sha256=hashlib.sha256(path.read_bytes()).hexdigest(),hyp_hash=hashlib.sha256(hyp.encode()).hexdigest(),ref_hash=hashlib.sha256(ref.encode()).hexdigest(),S=cnt['S'],D=cnt['D'],I=cnt['I']))
    (cache/(tag+'-edits.json')).write_text(json.dumps(details,indent=1),'utf8')
    return groups

if __name__=='__main__':
    for tag in sys.argv[1:]:
        print(tag); print(json.dumps(score(tag),indent=1))
