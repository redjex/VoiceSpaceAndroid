"""Desktop-only dev sweep, hard-pinned to the old 200-clip holdout."""
from pathlib import Path
from collections import Counter
import hashlib, json, os, subprocess, sys

ROOT=Path(__file__).resolve().parents[2]
sys.path.insert(0,str(ROOT/'tests/evaluation'))
from asr_edits import align,tokens

def main():
    os.chdir(ROOT); out=Path('build/ctc-fusion'); old=Path('build/beam-eval')
    assert hashlib.sha256((old/'holdout.wav').read_bytes()).hexdigest()=='c00440568e8eedc074ac2b0d5606f8e3e4a69530abb12fd7b62939b947bf182d'
    ref=(old/'reference.txt').read_bytes(); assert hashlib.sha256(ref).hexdigest()=='3359a15b00bc58129b5d680f915433384c6f8f24fab12ffc7bd30d367ea56343'
    jar=Path('build/research/onnxruntime-desktop-1.24.3.jar'); src=Path('app/src/main/java/com/voicespace/app')
    subprocess.run(['javac','-encoding','UTF-8','-cp',jar,'-d',out,src/'GigaAmRecognizer.java',src/'GigaAmFrontend.java',src/'AsrBoundary.java','tests/evaluation/RecordingStore.java','tests/ctc-fusion/OldHoldout.java','tests/ctc-fusion/FusionChecks.java'],check=True)
    subprocess.run(['java','-cp',os.pathsep.join(map(str,[out,jar])),'com.voicespace.app.FusionChecks'],check=True)
    subprocess.run(['java','-Xmx768m','-cp',os.pathsep.join(map(str,[out,jar])),'com.voicespace.app.OldHoldout'],check=True)
    ref=tokens(ref.decode('utf-8-sig')); rows=[]
    for line in (out/'dev.tsv').read_text('utf8').splitlines():
        a,b,hyp=line.split('\t'); edits=Counter(op for op,_,_ in align(ref,tokens(hyp)))
        rows.append(dict(alpha=float(a),bonus=float(b),S=edits['S'],D=edits['D'],I=edits['I'],werPct=100*sum(edits.values())/len(ref)))
    print(json.dumps(rows,indent=1)); (out/'dev.json').write_text(json.dumps(rows,indent=2)+'\n','utf8')

if __name__=='__main__': main()
