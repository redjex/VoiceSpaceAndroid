"""Offline verification by default; --train explicitly rebuilds from the pinned shard."""
import hashlib,json,os,subprocess,sys
from pathlib import Path
from collections import Counter
HERE=Path(__file__).resolve().parent; ROOT=HERE.parents[1]; os.chdir(ROOT)
sys.path.insert(0,str(ROOT/'tests/evaluation'))
from asr_edits import align,tokens
D=Path('build/phone-adapt'); M=Path('build/model-alternative'); D.mkdir(exist_ok=True)
def sha(p):
    with p.open('rb') as f: return hashlib.file_digest(f,'sha256').hexdigest()
def run(*args): subprocess.run(args,check=True)
def main():
    train=sys.argv[1:]==['--train']; assert train or not sys.argv[1:]
    src=Path('app/src/main/java/com/voicespace/app'); jar=Path('build/research/onnxruntime-desktop-1.24.3.jar')
    run('javac','-encoding','UTF-8','-cp',jar,'-d',D,src/'GigaAmRecognizer.java',src/'AsrBoundary.java',src/'GigaAmFrontend.java','tests/evaluation/RecordingStore.java',HERE/'PhoneScores.java')
    java=['java','-Xmx768m','-cp',os.pathsep.join(map(str,[D,jar])),'com.voicespace.app.PhoneScores']
    if train:
        run(sys.executable,HERE/'prepare.py'); run(*java,'extract'); run(sys.executable,HERE/'train.py')
    frozen=json.loads((HERE/'frozen.json').read_text()); assert sha(D/'manifest.json')==frozen['manifest_sha256']
    for name,expected in frozen['files'].items(): assert sha(M/name)==expected,name
    assert sha(HERE/'ru-phone-ctc.adapter')==frozen['files']['ru-phone-ctc.adapter']
    run(*java,'score'); rows=json.loads((D/'manifest.json').read_text('utf8')); refs={r[1]:tokens(r[2]) for r in rows if r[0]=='dev'}
    counts=[Counter(),Counter()]; ids=set()
    for line in (D/'hyps.tsv').read_text('utf8').splitlines():
        id,*h=line.split('\t'); assert id not in ids and len(h)==2; ids.add(id)
        for c,text in zip(counts,h): c.update(op for op,_,_ in align(refs[id],tokens(text)))
    assert ids==set(refs); total=sum(map(len,refs.values())); result={str(k):dict(c,ref=total,wer_pct=100*sum(c.values())/total) for k,c in zip([-2,-4],counts)}
    report=HERE/'dev.json'
    if report.exists() and not train: assert result==json.loads(report.read_text())
    else: report.write_text(json.dumps(result,indent=2)+'\n','utf8')
    run(*java,'smoke'); print(result)
if __name__=='__main__': main()
