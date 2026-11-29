"""Build the joined OpenSTT evaluation fixture from already-cached archives only."""
from pathlib import Path
import argparse
import csv, hashlib, io, json, re, tarfile, wave

base = Path(__file__).resolve().parent
cache = base / 'cache'
out = base.parents[1] / 'build/beam-eval'
p = argparse.ArgumentParser(description=__doc__)
mode = p.add_mutually_exclusive_group()
mode.add_argument('--blind', action='store_true', help='Exclude the prior beam montage by ID and decoded PCM hash')
mode.add_argument('--ctc-fusion', action='store_true', help='Also exclude beam-blind and cached evaluation WAVs')
mode.add_argument('--chunk-blind', action='store_true', help='Also exclude the fourth (CTC fusion) holdout')
mode.add_argument('--phone-blind', action='store_true', help='Also exclude the fifth (chunking) holdout')
mode.add_argument('--clean-phone-blind', action='store_true', help='Also exclude the sixth holdout and phone train/dev')
mode.add_argument('--distinct-blind', action='store_true', help='Also exclude the seventh holdout')
mode.add_argument('--strong-blind', action='store_true', help='Also exclude the eighth holdout')
args = p.parse_args()
previous = []
if any(vars(args).values()):
    names = ['beam-eval', 'beam-blind', 'ctc-fusion-blind', 'chunk-blind', 'phone-blind']
    names.append('clean-phone-blind')
    names.append('distinct-blind')
    names.append('strong-blind')
    generation = 7 if args.strong_blind else 6 if args.distinct_blind else 5 if args.clean_phone_blind else 4 if args.phone_blind else 3 if args.chunk_blind else 2 if args.ctc_fusion else 1
    folders = names[:generation]
    for folder in folders:
        rows = (out.with_name(folder)/'clips.jsonl').read_text('utf8').splitlines()
        assert len(rows) == 200
        previous.extend(map(json.loads, rows))
    out = out.with_name(names[generation])
out.mkdir(parents=True, exist_ok=True)
splits = ('asr_calls_2_val', 'public_youtube700_val')
gap = 4000  # samples, 250 ms
def sha(b): return hashlib.sha256(b).hexdigest()
def pcm(b):
    with wave.open(io.BytesIO(b)) as w:
        assert (w.getsampwidth(), w.getnchannels(), w.getframerate()) == (2, 1, 16000)
        samples = w.readframes(w.getnframes())
        assert len(samples) == 2*w.getnframes() and any(samples)
        return samples

prior = {r['id']: r for r in map(json.loads, (base/'results.jsonl').read_text('utf8').splitlines())
         if r['id'].split('/')[0] in splits}
used = set()
for name, r in prior.items():
    data = (cache/name).read_bytes()
    assert sha(data) == r['sha256']
    used.add(sha(pcm(data)))
groups = []
excluded = set(prior)
if previous and generation >= 2:
    assert len(list((cache/'round2-final').glob('*.wav'))) == 4
    for wav in cache.rglob('*.wav'):
        excluded.add(wav.relative_to(cache).as_posix())
        used.add(sha(pcm(wav.read_bytes())))
if previous:
    excluded.update(r['id'] for r in previous)
    used.update(r['pcm_sha256'] for r in previous)
train_ids = set()
if previous and generation >= 5:
    train = json.loads((out.parent/'phone-adapt/manifest.json').read_text('utf8'))
    train_ids.update(r[1] for r in train)
    used.update(r[4] for r in train)
for split in splits:
    with (cache/(split+'.csv')).open(encoding='utf8') as f:
        rows = sorted(csv.reader(f), key=lambda r: (sha(r[0].encode()), r[0]))
    assert {r[0] for r in rows[:100]} == {p for p in prior if p.startswith(split+'/')}
    candidates = [r for r in rows if r[0] not in excluded and Path(r[0]).name not in train_ids][:150]
    wanted = {p for r in candidates for p in r[:2]}
    files = {}
    with tarfile.open(cache/(split+'.tar.gz'), 'r|gz') as archive:
        for entry in archive:
            if entry.name in wanted:
                files[entry.name] = archive.extractfile(entry).read()
                wanted.remove(entry.name)
                if not wanted: break
    assert not wanted
    clips = []
    for name, ref, duration in candidates:
        audio = pcm(files[name]); digest = sha(audio)
        if digest in used: continue
        raw = files[ref].decode('utf-8-sig')
        norm = ' '.join(re.findall(r'[^\W_]+', raw.lower().replace('ё','е')))
        if not norm: continue
        used.add(digest)
        clips.append((audio, dict(id=name, ref_id=ref, wav_sha256=sha(files[name]), pcm_sha256=digest,
                                 ref_sha256=sha(files[ref]), raw=raw, reference=norm)))
        if len(clips) == 100: break
    assert len(clips) == 100
    groups.append(clips)

records = []; pos = 0
with wave.open(str(out/'holdout.wav'), 'wb') as w:
    w.setparams((1,2,16000,0,'NONE','not compressed'))
    for pair in zip(*groups):
        for audio, record in pair:
            if records:
                w.writeframesraw(bytes(2*gap)); pos += gap
            record.update(start_sample=pos, end_sample=pos+len(audio)//2)
            w.writeframesraw(audio); pos = record['end_sample']; records.append(record)
for name, text in [('clips.jsonl','\n'.join(json.dumps(r, ensure_ascii=False) for r in records)),
                   ('reference.txt',' '.join(r['reference'] for r in records))]:
    (out/name).write_text(text+'\n', encoding='utf8', newline='\n')
print(f'{len(records)} clips, {pos/16000:.3f}s joined, {sum(len(r["reference"].split()) for r in records)} words')
