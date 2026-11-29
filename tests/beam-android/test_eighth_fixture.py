"""Check the local frozen audio itself against its exclusions and clip boundaries."""
from hashlib import sha256
import json
from pathlib import Path
import unittest
import wave

HERE = Path(__file__).resolve().parent
BUILD = HERE.parents[1] / 'build'
EVAL = HERE.parent / 'evaluation'


def rows(path):
    return list(map(json.loads, path.read_text('utf8').splitlines()))


class EighthFixtureTest(unittest.TestCase):
    fixture_folder = 'distinct-blind'
    freeze_file = 'eighth-freeze.json'
    extra_exclusions = ()

    def test_disjoint_audio_and_transcripts(self):
        folder = BUILD / self.fixture_folder
        frozen = json.loads((HERE/self.freeze_file).read_text())
        for key, name in [('audioSHA256', 'holdout.wav'), ('referenceSHA256', 'reference.txt'), ('clipsSHA256', 'clips.jsonl')]:
            self.assertEqual(frozen[key], sha256((folder/name).read_bytes()).hexdigest())
        ids, hashes = set(), set()
        for name in ('beam-eval', 'beam-blind', 'ctc-fusion-blind', 'chunk-blind', 'phone-blind', 'clean-phone-blind') + self.extra_exclusions:
            for r in rows(BUILD/name/'clips.jsonl'):
                ids.add(r['id']); hashes.add(r['pcm_sha256'])
        cache = EVAL/'cache'
        for path in cache.rglob('*.wav'):
            ids.add(path.relative_to(cache).as_posix())
            with wave.open(str(path)) as w:
                hashes.add(sha256(w.readframes(w.getnframes())).hexdigest())
        train = json.loads((BUILD/'phone-adapt/manifest.json').read_text('utf8'))
        train_names = {r[1] for r in train}
        hashes.update(r[4] for r in train)
        clips = rows(folder/'clips.jsonl')
        self.assertEqual(len(clips), 200)
        self.assertEqual((folder/'reference.txt').read_text('utf8').strip(), ' '.join(r['reference'] for r in clips))
        with wave.open(str(folder/'holdout.wav')) as w:
            for index, r in enumerate(clips):
                if index: self.assertEqual(w.readframes(4000), bytes(8000))
                self.assertEqual(w.tell(), r['start_sample'])
                pcm = w.readframes(r['end_sample'] - w.tell())
                self.assertEqual(sha256(pcm).hexdigest(), r['pcm_sha256'])
                self.assertTrue(r['id'].startswith(('asr_calls_2_val/', 'public_youtube700_val/')[index % 2]))
                self.assertNotIn(r['id'], ids); self.assertNotIn(Path(r['id']).name, train_names)
                self.assertNotIn(r['pcm_sha256'], hashes)
                ids.add(r['id']); hashes.add(r['pcm_sha256'])
            self.assertEqual(w.tell(), w.getnframes())


if __name__ == '__main__': unittest.main()
