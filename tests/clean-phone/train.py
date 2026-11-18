"""Fit from identity, freeze before invoking any decoder evaluation."""
from collections import Counter
from pathlib import Path
import hashlib,json,random,struct,re
import numpy as np
import torch
from torch.nn.utils.rnn import pad_sequence
from torch.nn.functional import ctc_loss

D=Path('build/phone-adapt'); M=Path('build/model-alternative'); H=Path(__file__).parent
def sha(p):
    with p.open('rb') as f: return hashlib.file_digest(f,'sha256').hexdigest()
def words(s): return re.findall(r'[^\W_]+',s.lower().replace('ё','е'))

def main():
    rng=random.Random(585); torch.manual_seed(585); torch.set_num_threads(1)
    pins=json.loads((H.parent/'phone-adapt/frozen.json').read_text()); audit=H/'verification.json'; manifest=D/'manifest.json'
    assert sha(manifest)==pins['manifest_sha256']; assert all(sha(M/k)==v for k,v in pins['files'].items() if not k.endswith('.adapter'))
    decisions=json.loads(audit.read_text('utf8')); verified={r['id']:r for r in decisions if r['decision']=='accept'}
    vocab=dict((int(i),p) for p,i in [l.rsplit(' ',1) for l in (M/'v3_e2e_ctc_vocab.txt').read_text('utf8').splitlines()]); examples=[]; used=[]; seconds=0.; word_count=0
    for split,id,text,n,pcm in json.loads(manifest.read_text('utf8')):
        if id not in verified: continue
        r=verified[id]; p=D/(id+'.f32'); assert split=='train' and sha(D/(id+'.pcm'))==pcm and sha(p)==r['logits_sha256']
        a=np.fromfile(p,'<f4').reshape(-1,257); x=a.argmax(1); y=x[(x!=256)&np.r_[True,x[1:]!=x[:-1]]]
        assert words(''.join(vocab[i] for i in y).replace('▁',' '))==words(text)==r['whisper']==r['giga'] and r['coverage']>=.95 and r['max_distance_s']<=.45
        examples.append((torch.tensor(a),torch.tensor(y,dtype=torch.long))); used.append(id); seconds+=n/16000; word_count+=len(words(text))
    assert len(used)==len(verified)>0
    d=torch.nn.Parameter(torch.zeros(257)); b=torch.nn.Parameter(torch.zeros(257)); opt=torch.optim.Adam([d,b],lr=.003)
    for epoch in range(32):
        rng.shuffle(examples)
        for i in range(0,len(examples),12):
            x,y=zip(*examples[i:i+12]); z=pad_sequence(x)*(1+d)+b
            loss=ctc_loss(z.log_softmax(-1),torch.cat(y),list(map(len,x)),list(map(len,y)),blank=256)+.03*(d.square().mean()+b.square().mean()); assert torch.isfinite(loss)
            opt.zero_grad(); loss.backward(); opt.step()
    data=struct.pack('>4sI',b'VPA1',257)+torch.stack([d,b]).detach().numpy().astype('>f4').tobytes(); name='ru-clean-phone.adapter'
    report=dict(adapter=name,sha256=hashlib.sha256(data).hexdigest(),verification_sha256=sha(audit),manifest_sha256=sha(manifest),shard_sha256=pins['shard_sha256'],decisions=Counter(r['decision'] for r in decisions),train_clips=len(used),train_seconds=seconds,train_words=word_count,epochs=32,seed=585,torch=torch.__version__,base_files={k:v for k,v in pins['files'].items() if not k.endswith('.adapter')})
    if (H/'frozen.json').exists(): assert report==json.loads((H/'frozen.json').read_text()),'refusing to change freeze'
    for dest in [M,H]: (dest/name).write_bytes(data)
    (H/'frozen.json').write_text(json.dumps(report,indent=2)+'\n'); print(report)
if __name__=='__main__': main()
