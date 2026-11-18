"""Score the Java CTC backend on the same joined WAV/reference as Android beam."""
import argparse
from collections import Counter
import hashlib
import json
import os
from pathlib import Path
import subprocess
import sys
import wave

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT / 'tests/evaluation'))
from asr_edits import align, tokens

def main():
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument('--fixture', type=Path, default=ROOT/'build/beam-eval')
    p.add_argument('--models', type=Path, default=ROOT/'build/model-alternative')
    p.add_argument('--out', type=Path, default=ROOT/'build/model-alternative/bench')
    p.add_argument('--ort', type=Path, default=ROOT/'build/research/onnxruntime-desktop-1.24.3.jar')
    a = p.parse_args()
    a.out.mkdir(parents=True, exist_ok=True)
    src = ROOT/'app/src/main/java/com/voicespace/app'
    ev = ROOT/'tests/evaluation'
    subprocess.run(['javac', '--release', '17', '-encoding', 'UTF-8', '-cp', a.ort, '-d', a.out,
                    src/'GigaAmRecognizer.java', src/'GigaAmFrontend.java', src/'AsrBoundary.java',
                    ev/'RecordingStore.java', ev/'AsrBench.java'], check=True)
    audio, refpath = a.fixture/'holdout.wav', a.fixture/'reference.txt'
    listing, transcript = a.out/'input.list', a.out/'transcript.tsv'
    listing.write_text(str(audio.resolve())+'\n', 'utf8')
    subprocess.run(['java', '-Dfile.encoding=UTF-8', '-cp', os.pathsep.join(map(str,[a.ort,a.out])),
                    'com.voicespace.app.AsrBench', a.models, listing, transcript, '0'], check=True)
    _, seconds, hypothesis = transcript.read_text('utf8').strip().split('\t', 2)
    ref = tokens(refpath.read_text('utf-8-sig'))
    counts = Counter(op for op, _, _ in align(ref, tokens(hypothesis)))
    with wave.open(str(audio)) as wav:
        duration = wav.getnframes() / wav.getframerate()
    result = dict(backend='v3_e2e_ctc.int8.onnx', runtime='desktop Java ORT CPU', referenceWords=len(ref),
                  audioSHA256=hashlib.sha256(audio.read_bytes()).hexdigest(),
                  referenceSHA256=hashlib.sha256(refpath.read_bytes()).hexdigest(),
                  substitutions=counts['S'], deletions=counts['D'], insertions=counts['I'],
                  werPct=100*sum(counts.values())/len(ref), asrSeconds=float(seconds),
                  audioSeconds=duration, asrRtf=float(seconds)/duration)
    print(json.dumps(result, indent=2))
    (a.out/'results.json').write_text(json.dumps(result, indent=2)+'\n', 'utf8')

if __name__ == '__main__':
    main()
