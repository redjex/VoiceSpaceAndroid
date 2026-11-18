from collections import Counter
from pathlib import Path
import hashlib,json,os,subprocess,sys
H=Path(__file__).parent; D=Path('build/phone-adapt'); OUT=Path('build/clean-phone'); OUT.mkdir(exist_ok=True)
sys.path.insert(0,str(H.parent/'evaluation')); from asr_edits import tokens,align
def sha(p):
    with p.open('rb') as f: return hashlib.file_digest(f,'sha256').hexdigest()
def main():
    fr=json.loads((H/'frozen.json').read_text()); M=Path('build/model-alternative'); name=fr['adapter']; assert sha(H/name)==sha(M/name)==fr['sha256'] and sha(D/'manifest.json')==fr['manifest_sha256'] and sha(H/'verification.json')==fr['verification_sha256']
    for k,v in fr['base_files'].items(): assert sha(M/k)==v
    refs={}
    for split,id,text,n,digest in json.loads((D/'manifest.json').read_text('utf8')):
        if split=='dev': assert sha(D/(id+'.pcm'))==digest; refs[id]=tokens(text)
    (OUT/'dev-ids').write_text('\n'.join(refs),'ascii'); jar=Path('build/research/onnxruntime-desktop-1.24.3.jar'); src=Path('app/src/main/java/com/voicespace/app')
    subprocess.run(['javac','-encoding','UTF-8','-cp',jar,'-d',OUT,*[src/(n+'.java') for n in ['GigaAmRecognizer','AsrBoundary','GigaAmFrontend']],H.parent/'evaluation/RecordingStore.java',H/'CleanPhoneDev.java'],check=True)
    subprocess.run(['java','-Xmx768m','-cp',os.pathsep.join(map(str,[OUT,jar])),'com.voicespace.app.CleanPhoneDev'],check=True)
    seen=set(); c=Counter(); total=sum(map(len,refs.values()))
    for line in (OUT/'dev.tsv').read_text('utf8').splitlines():
        id,hyp=line.split('\t'); assert id not in seen; seen.add(id); c.update(op for op,_,_ in align(refs[id],tokens(hyp)))
    assert seen==set(refs); report=dict(c,ref=total,wer_pct=100*sum(c.values())/total); results=json.loads((H.parent/'phone-adapt/dev.json').read_text()); results['-5']=report
    if (H/'dev.json').exists(): assert results==json.loads((H/'dev.json').read_text())
    (H/'dev.json').write_text(json.dumps(results,indent=2)+'\n');print(results)
if __name__=='__main__': main()
