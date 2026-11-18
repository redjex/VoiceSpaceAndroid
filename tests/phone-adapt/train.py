"""Fit only the 514-parameter diagonal residual adapter using supervised CTC."""
import hashlib,json,random,struct,subprocess,sys,os
from pathlib import Path
import numpy as np
import torch
from torch.nn.utils.rnn import pad_sequence
from torch.nn.functional import ctc_loss

D=Path('build/phone-adapt'); M=Path('build/model-alternative'); HERE=Path(__file__).parent
BLANK=256

def target(x,ref,vocab):
    """Viterbi over valid CTC tokenizations of the labeled words (case-insensitive).
    Recompute neither labels nor segmentations with the trainable adapter."""
    text='▁'+ref.replace(' ','▁').replace('ё','е'); N=len(text)
    # (start,end,token); blank states occupy gaps; optional terminal punctuation.
    nodes=[(i,i,BLANK) for i in range(N+2)]
    for t,p in enumerate(vocab[:BLANK]):
        p=p.lower().replace('ё','е')
        if not p: continue
        if p in ('.','?','!'): nodes.append((N,N+1,t))
        for i in range(N):
            if text.startswith(p,i): nodes.append((i,i+len(p),t))
    ends={i:[] for i in range(N+2)}
    for j,(_,e,_) in enumerate(nodes): ends[e].append(j)
    pred=[]
    for j,(s,e,t) in enumerate(nodes):
        pred.append([j]+[k for k in ends[s] if nodes[k][2]!=t])
    width=max(map(len,pred)); idx=np.array([p+[p[0]]*(width-len(p)) for p in pred]); ar=np.arange(len(nodes)); tids=[n[2] for n in nodes]
    score=np.full(len(nodes),-np.inf); score[:2]=0.; back=[]
    for frame in x:
        v=score[idx]; prev=idx[ar,v.argmax(axis=1)]; back.append(prev); score=score[prev]+frame[tids]
    final=ends[N]+ends[N+1]; j=final[np.argmax(score[final])]; path=[]
    if not np.isfinite(score[j]): return None
    for prev in reversed(back):
        if nodes[j][2]!=BLANK and j!=prev[j]: path.append(nodes[j][2])
        j=prev[j]
    return list(reversed(path))

def main():
    torch.set_num_threads(1); torch.manual_seed(401); rng=random.Random(401)
    vocab=['']*257
    for line in (M/'v3_e2e_ctc_vocab.txt').read_text('utf8').splitlines():
        p,i=line.rsplit(' ',1); vocab[int(i)]=p
    rows=json.loads((D/'manifest.json').read_text('utf8')); groups={'train':[],'dev':[]}; used=[]
    for split,id,ref,n,sha in rows:
        x=np.fromfile(D/(id+'.f32'),'<f4').reshape(-1,257); assert np.isfinite(x).all()
        y=target(x,ref,vocab)
        if not y: continue
        groups[split].append((torch.from_numpy(x),torch.tensor(y))); used.append(id)
    (D/'dev-ids').write_text('\n'.join(r[1] for r in rows if r[0]=='dev'),'ascii') # include every dev reference in WER
    delta=torch.nn.Parameter(torch.zeros(257)); bias=torch.nn.Parameter(torch.zeros(257)); opt=torch.optim.Adam([delta,bias],lr=.003)
    def loss(batch):
        x,y=zip(*batch); z=pad_sequence(x)*(1+delta)+bias
        return ctc_loss(z.log_softmax(-1),torch.cat(y),list(map(len,x)),list(map(len,y)),blank=BLANK)
    def evaluate():
        with torch.no_grad(): return float(np.mean([float(loss([r])) for r in groups['dev']]))
    hist=[evaluate()]; best=hist[0]; weights=None; epoch=-1
    for ep in range(1,9):
        order=list(groups['train']); rng.shuffle(order)
        for i in range(0,len(order),16):
            l=loss(order[i:i+16])+.03*(delta.square().mean()+bias.square().mean()); opt.zero_grad(); l.backward(); opt.step()
        hist.append(evaluate()); print(ep,hist[-1],flush=True)
        if hist[-1]<best:
            epoch=ep; best=hist[-1]; weights=torch.stack([delta,bias]).detach().numpy().copy()
    assert weights is not None
    # Before freezing: select interpolation strength against production-beam word errors.
    strengths=[.125,.25,.5,.75,1.0]
    for j,s in enumerate(strengths): (D/f'candidate-{j}').write_bytes(struct.pack('>4sI',b'VPA1',257)+(weights*s).astype('>f4').tobytes())
    jar=Path('build/research/onnxruntime-desktop-1.24.3.jar')
    subprocess.run(['java','-Xmx768m','-cp',os.pathsep.join(map(str,[D,jar])),'com.voicespace.app.PhoneScores','tune'],check=True)
    sys.path.insert(0,str(HERE.resolve().parent/'evaluation')); from asr_edits import align,tokens
    refs={r[1]:tokens(r[2]) for r in rows if r[0]=='dev'}; errors=[0]*6; seen=set()
    for line in (D/'tune.tsv').read_text('utf8').splitlines():
        id,*hyps=line.split('\t'); assert len(hyps)==6 and id not in seen; seen.add(id)
        for j,h in enumerate(hyps): errors[j]+=len(align(refs[id],tokens(h)))
    assert seen==set(refs); j=int(np.argmin(errors[1:])); data=(D/f'candidate-{j}').read_bytes()
    for dest in [M,HERE]: (dest/'ru-phone-ctc.adapter').write_bytes(data)
    def digest(p):
        with p.open('rb') as f: return hashlib.file_digest(f,'sha256').hexdigest()
    report=dict(source='Malecc/asr_public_phone_calls_2',revision='b5fc77f6f717706e9d5e6f931ec5133465e14a78',shard='data/train-00000-of-00139.parquet',
        shard_sha256=digest(Path('build/phone-train.parquet')),manifest_sha256=digest(D/'manifest.json'),selected_epoch=epoch, dev_ctc_by_epoch=hist,
        strengths=[0]+strengths,dev_word_errors_by_strength=errors,selected_strength=strengths[j],files={p:digest(M/p) for p in ['ru-phone-ctc.adapter','v3_e2e_ctc_vocab.txt','ru-ctc.lm','v3_e2e_ctc.int8.onnx']},splits={})
    for split in groups:
        subset=[r for r in rows if r[0]==split]; eligible=[r for r in subset if r[1] in used]; report['splits'][split]=dict(clips=len(subset),seconds=sum(r[3]/16000 for r in subset),ctc_clips=len(eligible),ctc_seconds=sum(r[3]/16000 for r in eligible),used_ids_sha256=hashlib.sha256('\n'.join(r[1] for r in eligible).encode()).hexdigest())
    (HERE/'frozen.json').write_text(json.dumps(report,indent=2)+'\n','utf8')

if __name__=='__main__': main()
