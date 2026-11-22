"""Cut a montage back into its source clips: python tests/decode-study/slices.py beam-eval [...]
Writes build/decode-study/sets/NAME-clips/{calls,youtube}/NNN.wav with the normalized reference next to each."""
import json, sys, wave
from pathlib import Path
root = Path(__file__).resolve().parents[2]
for name in sys.argv[1:]:
    src = root/'build'/name
    with wave.open(str(src/'holdout.wav')) as w: pcm = w.readframes(w.getnframes())
    for i, line in enumerate((src/'clips.jsonl').read_text('utf8').splitlines()):
        c = json.loads(line); kind = 'calls' if c['id'].startswith('asr_calls') else 'youtube'
        out = root/'build/decode-study/sets'/(name+'-clips')/kind; out.mkdir(parents=True, exist_ok=True)
        with wave.open(str(out/f'{i:03d}.wav'), 'wb') as w:
            w.setparams((1, 2, 16000, 0, 'NONE', 'not compressed')); w.writeframes(pcm[2*c['start_sample']:2*c['end_sample']])
        (out/f'{i:03d}.txt').write_text(c['reference'], 'utf8')
