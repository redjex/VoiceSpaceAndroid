"""Frozen dev-only paired import chunk/recognizer check, desktop ORT."""
from collections import Counter
import hashlib, json, os, subprocess, sys, wave
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
os.chdir(ROOT)
sys.path.insert(0, str(ROOT/'tests/evaluation'))
from asr_edits import align, tokens

def pinned(path, digest):
    data = Path(path).read_bytes()
    if hashlib.sha256(data).hexdigest() != digest:
        raise ValueError(f'Hash mismatch: {path}')
    return data

out = Path('build/pause-policy'); out.mkdir(exist_ok=True)
src = Path('app/src/main/java/com/voicespace/app')
jar = Path('build/research/onnxruntime-desktop-1.24.3.jar')
pinned('build/model-alternative/ru-ctc.lm','944eb7f56a4aac4c46982b2c3209e90d06d9755f9a387f075f2eed125dd89f5a')
subprocess.run(['javac','-encoding','UTF-8','-cp',jar,'-d',out,*[src/(s+'.java') for s in ('GigaAmRecognizer','GigaAmFrontend','PcmChunks','AsrBoundary')], 'tests/evaluation/RecordingStore.java','tests/pause-policy/Compare.java'],check=True)
rows = []
for name, audio, ref, ah, rh in [
    ('old','build/beam-eval/holdout.wav','build/beam-eval/reference.txt','c00440568e8eedc074ac2b0d5606f8e3e4a69530abb12fd7b62939b947bf182d','3359a15b00bc58129b5d680f915433384c6f8f24fab12ffc7bd30d367ea56343'),
    ('radio900','tests/evaluation/cache/radio-t/900.wav','tests/evaluation/cache/radio-t/900.txt','94f98a6ac7625844474e60bb0e99145cb8aaa8a8d15366849bc48876f57c6791','7ddd6762756db3833e59d35e4205faee5eb1663f320cf03da13e7d5722268405')]:
    pinned(audio, ah); words = tokens(pinned(ref,rh).decode('utf-8-sig')); pcm = out/(name+'.pcm')
    with wave.open(audio) as wav:
        assert (wav.getframerate(),wav.getnchannels(),wav.getsampwidth()) == (16000,1,2)
        pcm.write_bytes(wav.readframes(wav.getnframes()))
    subprocess.run(['java','-Xmx768m','-cp',os.pathsep.join(map(str,[out,jar])),'com.voicespace.app.Compare',pcm],check=True)
    for selector in [-2,-3]:
        prefix = str(pcm)+str(selector)
        hyp = tokens(Path(prefix+'.txt').read_text('utf8'))
        counts = Counter(op for op,_,_ in align(words,hyp))
        cuts = json.loads(Path(prefix+'.cuts.json').read_text())
        row = dict(input=name,selector=selector,referenceWords=len(words),chunks=len(cuts),seconds=cuts[-1]/16000,S=counts['S'],D=counts['D'],I=counts['I'],werPct=100*sum(counts.values())/len(words))
        rows.append(row); print(row,flush=True)
    (out/'results.json').write_text(json.dumps(rows,indent=2)+'\n','utf8')
