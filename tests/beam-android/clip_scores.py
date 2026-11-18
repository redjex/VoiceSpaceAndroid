"""Attribute whole-montage edit counts to reference clip time intervals."""
from collections import Counter
import json
from pathlib import Path
import sys

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / 'evaluation'))
from asr_edits import align, tokens


def score(folder, transcript):
    clips = list(map(json.loads, (folder/'clips.jsonl').read_text('utf8').splitlines()))
    ref, positions, rows = [], [], []
    for i, clip in enumerate(clips):
        words = tokens(clip['reference'])
        ref.extend(words)
        positions.extend([i] * len(words))
        rows.append(dict(id=clip['id'], source=clip['id'].split('/')[0], startSec=clip['start_sample']/16000,
                         endSec=clip['end_sample']/16000, words=len(words)))
    hyp = tokens(' '.join(s['text'] for s in json.loads(transcript.read_text('utf8'))['segments']))
    counts = Counter((positions[pos], op) for op, _, _, pos in align(ref, hyp, positions=True))
    for i, row in enumerate(rows):
        edits = {op: counts[i, op] for op in 'SDI'}
        row.update(edits, werPct=100*sum(edits.values())/row['words'])
    transcript.with_suffix('.clips.jsonl').write_text('\n'.join(map(json.dumps, rows))+'\n', 'utf8')


if __name__ == '__main__':
    folder = Path(sys.argv[1])
    for pattern in ('android-width-*.json', 'android-pair-*-width-*.json'):
        for transcript in folder.glob(pattern):
            score(folder, transcript)
