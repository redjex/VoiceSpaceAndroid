"""Validate frozen inputs, then decode acoustic inputs (no references passed to Java)."""
from pathlib import Path
import hashlib, json, os, subprocess, wave

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[1]
FIX = ROOT/'build/ctc-fusion-blind'
MODEL = ROOT/'build/model-alternative'
WORK = ROOT/'build/seam-study'
JAR = ROOT/'build/research/onnxruntime-desktop-1.24.3.jar'
SRC = ROOT/'app/src/main/java/com/voicespace/app'
HASHES = {
    JAR:'ca7664d1bec1527606629cdae0803beb124ef47cadd90e2f0201b092141ec107',
    FIX/'holdout.wav':'8bb7896d523659242c527f93be00cb5ea043bf307db8d2013f6e536074f34d9c',
    FIX/'reference.txt':'797bfbdce173cbe8195e59b86601e9c804e39111dc5ab3ff0867d8b88ee7d9cb',
    FIX/'clips.jsonl':'31bf3c07abd85161d1e8062622e3b8b604d5ff17511099eb2f6665d73811f850',
    MODEL/'ru-ctc.lm':'944eb7f56a4aac4c46982b2c3209e90d06d9755f9a387f075f2eed125dd89f5a',
    MODEL/'v3_e2e_ctc.int8.onnx':'2e3fcb7a7b66030336fd10c2fcfb033bd1dc7e1bf238fe5cfd83b1d0cfc9d28e',
    MODEL/'v3_e2e_ctc_vocab.txt':'142de7570b3de5b3035ce111a89c228e80e6085273731d944093ddf24fa539cd'}

def clips():
    return [json.loads(s) for s in (FIX/'clips.jsonl').read_text('utf8').splitlines()]

def main():
    WORK.mkdir(parents=True, exist_ok=True)
    for path, expected in HASHES.items():
        if hashlib.sha256(path.read_bytes()).hexdigest() != expected:
            raise ValueError(f'Frozen input mismatch: {path}')
    with wave.open(str(FIX/'holdout.wav')) as w:
        assert (w.getnchannels(),w.getsampwidth(),w.getframerate()) == (1,2,16000)
        pcm = w.readframes(w.getnframes())
    spans = []
    for c in clips():
        a,b = c['start_sample'],c['end_sample']
        assert hashlib.sha256(pcm[2*a:2*b]).hexdigest() == c['pcm_sha256']
        spans.append(f"{c['id']}\t{a}\t{b}\n")
    offsets = WORK/'spans.tsv'
    offsets.write_text(''.join(spans),'utf8')
    subprocess.run(['javac','-encoding','UTF-8','-cp',JAR,'-d',WORK,
                    *(SRC/s for s in ('GigaAmRecognizer.java','GigaAmFrontend.java','AsrBoundary.java')),
                    ROOT/'tests/evaluation/RecordingStore.java', HERE/'Decode.java'],check=True)
    subprocess.run(['java','-Xmx768m','-cp',os.pathsep.join(map(str,[WORK,JAR])),
                    'com.voicespace.app.Decode',FIX/'holdout.wav',offsets,MODEL,HERE/'hypotheses.tsv'],check=True)

if __name__ == '__main__': main()
