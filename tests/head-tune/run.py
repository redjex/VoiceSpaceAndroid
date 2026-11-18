"""Run from repository root. All generated assets stay under build/head-tune."""
from pathlib import Path
import gc, hashlib, json, os, random, subprocess, sys
from collections import Counter
import numpy as np
import torch
from torch.nn import functional as F
from torch.nn.utils.rnn import pad_sequence

here=Path('tests/head-tune'); work=Path('build/head-tune'); work.mkdir(exist_ok=True)
sys.path.insert(0,str(work/'deps'))
import onnx, onnxruntime as ort
from onnx import helper, numpy_helper as nh, TensorProto as TP
sys.path.insert(0,'tests/phone-adapt'); from train import target
sys.path.insert(0,'tests/evaluation'); from asr_edits import tokens,align
data=Path('build/phone-adapt'); assets=Path('build/model-alternative'); model=assets/'v3_e2e_ctc.int8.onnx'; tuned=work/'v3_e2e_ctc.head.int8.onnx'
def sha(p):
    with p.open('rb') as f: return hashlib.file_digest(f,'sha256').hexdigest()
def run(*args): subprocess.run(args,check=True)
def session(path):
    o=ort.SessionOptions(); o.intra_op_num_threads=2; o.inter_op_num_threads=1
    return ort.InferenceSession(str(path),o,providers=['CPUExecutionProvider'])
def inputs(id):
    x=np.fromfile(work/(id+'.feat'),'<f4').reshape(1,64,-1)
    return {'features':x,'feature_lengths':np.array([x.shape[-1]],np.int64)}

assert sha(model)=='2e3fcb7a7b66030336fd10c2fcfb033bd1dc7e1bf238fe5cfd83b1d0cfc9d28e'
assert sha(data/'manifest.json')=='3ae80892ab73d2e7c8ef2a4818fbb14dda83a2dcf42519e6900d55a83efb8541'
rows=json.loads((data/'manifest.json').read_text('utf8')); train=[r for r in rows if r[0]=='train'][:512]; test=[r for r in rows if r[0]=='dev']; rows=train+test
assert len(train)==512 and len(test)==160 and len({r[4] for r in rows})==len({r[1] for r in rows})==len(rows)
for _,id,_,_,digest in rows: assert sha(data/(id+'.pcm'))==digest
for name,subset in [('ids',rows),('eval-ids',test)]: (work/name).write_text('\n'.join(r[1] for r in subset),'ascii')
jar=Path('build/research/onnxruntime-desktop-1.24.3.jar'); src=Path('app/src/main/java/com/voicespace/app')
run('javac','-encoding','UTF-8','-cp',jar,'-d',work,src/'GigaAmFrontend.java',src/'GigaAmRecognizer.java',src/'AsrBoundary.java','tests/evaluation/RecordingStore.java',here/'HeadIO.java')
java=['java','-Xmx768m','-cp',os.pathsep.join(map(str,[work,jar])),'com.voicespace.app.HeadIO']; run(*java,'features')
print('features ready',flush=True)
m=onnx.load(model); ns=m.graph.node; dq=ns[-8]; assert dq.op_type=='DynamicQuantizeLinear'; taps=list(dq.output)
for name,typ,shape in zip(taps,[TP.UINT8,TP.FLOAT,TP.UINT8],[[1,768,'T'],[],[]]): m.graph.output.append(helper.make_tensor_value_info(name,typ,shape))
tap=work/'tap.onnx'; onnx.save(m,tap); del m,ns,dq; gc.collect()
p='head.decoder_layers.0.'; wk=p+'weight_quantized'; bk=p+'bias'
m=onnx.load(model); init={v.name:v for v in m.graph.initializer}; arr=lambda name:nh.to_array(init[name]).copy()
q0=arr(wk); scale=float(arr(p+'weight_scale')); zero=int(arr(p+'weight_zero_point')); b0=arr(bk); assert q0.shape==(257,768,1)
torch.set_num_threads(2); torch.manual_seed(145); rng=random.Random(145)
w=torch.nn.Parameter(torch.tensor((q0[:,:,0].astype('float32')-zero)*scale)); b=torch.nn.Parameter(torch.tensor(b0)); s=session(tap)
vocab=['']*257
for line in (assets/'v3_e2e_ctc_vocab.txt').read_text('utf8').splitlines(): piece,i=line.rsplit(' ',1); vocab[int(i)]=piece
samples=[]; maxdiff=0
for _,id,ref,_,_ in train:
    lp,q,sc,z=s.run(['log_probs']+taps,inputs(id)); h=torch.from_numpy(((q[0].astype('float32')-int(z))*float(sc)).T.copy())
    diff=float(np.max(np.abs(F.linear(h,w,b).log_softmax(-1).detach().numpy()-lp[0]))); maxdiff=max(maxdiff,diff)
    y=target(lp[0],ref,vocab); assert y and ''.join(vocab[i] for i in y).replace('▁',' ').strip().lower().replace('ё','е').rstrip('.?!')==ref.replace('ё','е')
    samples.append((h,torch.tensor(y)))
del s; assert maxdiff<.001,maxdiff
opt=torch.optim.Adam([w,b],lr=0.0003); losses=[]
for epoch in range(4):
    order=list(samples); rng.shuffle(order); total=0
    for i in range(0,len(order),16):
        h,y=zip(*order[i:i+16]); rounded=((w/scale+zero).round().clamp(0,255)-zero)*scale
        logits=F.linear(pad_sequence(h),w+(rounded-w).detach(),b)
        loss=F.ctc_loss(logits.log_softmax(-1),torch.cat(y),list(map(len,h)),list(map(len,y)),blank=256)
        assert torch.isfinite(loss); opt.zero_grad(); loss.backward(); opt.step(); total+=float(loss.detach())*len(h)
    losses.append(total/len(order)); print('epoch',epoch+1,losses[-1],flush=True)
q1=(w.detach()/scale+zero).round().clamp(0,255).numpy().astype('uint8')[:,:,None]; b1=b.detach().numpy(); changed=int((q0!=q1).sum()); assert changed>0
for name,value in [(wk,q1),(bk,b1)]: init[name].CopyFrom(nh.from_array(np.ascontiguousarray(value),name))
onnx.save(m,tuned); del init,m; gc.collect()
# Compare serialized graphs after restoring just these two initializers; tests nodes, attributes, IO, metadata and every encoder tensor.
a=onnx.load(model); c=onnx.load(tuned); orig={v.name:v for v in a.graph.initializer}; delta=[]
for v in c.graph.initializer:
    if v!=orig[v.name]: delta.append(v.name); v.CopyFrom(orig[v.name])
assert set(delta)=={wk,bk} and c==a; del a,c,orig,v; gc.collect()
for kind,path in [('base',model),('tuned',tuned)]:
    s=session(path)
    for _,id,_,_,_ in test: s.run(['log_probs'],inputs(id))[0].tofile(work/(id+'.'+kind))
    del s
run(*java,'decode'); refs={r[1]:tokens(r[2]) for r in test}; counts=[Counter(),Counter()]; seen=set()
for line in (work/'hyps.tsv').read_text('utf8').splitlines():
    id,*hyps=line.split('\t'); assert len(hyps)==2 and id not in seen; seen.add(id)
    for cnt,hyp in zip(counts,hyps): cnt.update(e[0] for e in align(refs[id],tokens(hyp)))
assert seen==set(refs); words=sum(map(len,refs.values()))
report=dict(base_sha256=sha(model),tuned_sha256=sha(tuned),manifest_sha256=sha(data/'manifest.json'),changed_initializers=delta,changed_quantized_weights=changed,projection_weights=q0.size,max_baseline_logprob_reconstruction_error=maxdiff,online_train_ctc=losses,train_clips=len(train),test_clips=len(test),train_seconds=sum(r[3] for r in train)/16000,test_seconds=sum(r[3] for r in test)/16000,reference_words=words,results={k:dict(c,errors=sum(c.values()),wer_pct=sum(c.values())*100/words) for k,c in zip(['baseline','head'],counts)})
(work/'report.json').write_text(json.dumps(report,indent=2)+'\n'); print(json.dumps(report,indent=2))
