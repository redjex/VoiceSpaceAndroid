"""Podlodka train split (67 manually transcribed podcast excerpts) as long-form dev/held-out sets.
python tests/decode-study/podlodka.py  -- clips ranked by SHA-256 of file name: first 33 -> podlodka-dev, last 34 -> podlodka-held."""
import hashlib, io, re, subprocess, wave
from pathlib import Path
import pyarrow.parquet as pq
root = Path(__file__).resolve().parents[2]; work = root/'build/decode-study'; cache = root/'tests/evaluation/cache'
parquet = work/'data/podlodka-train.parquet'; parquet.parent.mkdir(parents=True, exist_ok=True)
if not parquet.exists():
    subprocess.run(['curl','-fsSL','--retry','2','https://huggingface.co/datasets/bond005/podlodka_speech/resolve/4a9161485a70ea849ccaa54a72faa9bfc0a60627/data/train-00000-of-00001.parquet','-o',str(parquet)], check=True)
assert hashlib.sha256(parquet.read_bytes()).hexdigest() == 'a0c34e6761f303a15112f0b7c0e04aa58748315785e10528bfa50c1295a6a079'
import imageio_ffmpeg
def pcm(b):
    with wave.open(io.BytesIO(b)) as w:
        if (w.getsampwidth(), w.getnchannels(), w.getframerate()) == (2, 1, 16000): return w.readframes(w.getnframes())
    # Train clips are stereo at 16/44.1/48 kHz: downmix and resample like tests/evaluation/shows.py does for shows.
    return subprocess.run([imageio_ffmpeg.get_ffmpeg_exe(),'-loglevel','error','-i','pipe:0','-ac','1','-ar','16000','-f','s16le','pipe:1'], input=b, stdout=subprocess.PIPE, check=True).stdout
seen = {hashlib.sha256(pcm(p.read_bytes())).hexdigest() for p in (cache/'podlodka').glob('*.wav')}
rows = sorted(pq.read_table(parquet).to_pylist(), key=lambda r: hashlib.sha256(r['audio']['path'].encode()).hexdigest())
assert len(rows) == 67
for i, row in enumerate(rows):
    audio = pcm(row['audio']['bytes']); assert hashlib.sha256(audio).hexdigest() not in seen
    out = work/'sets'/('podlodka-dev' if i < 33 else 'podlodka-held'); out.mkdir(parents=True, exist_ok=True)
    with wave.open(str(out/row['audio']['path']), 'wb') as w:
        w.setparams((1, 2, 16000, 0, 'NONE', 'not compressed')); w.writeframes(audio)
    (out/row['audio']['path']).with_suffix('.txt').write_text(row['transcription'], 'utf8')
    print(out.name, row['audio']['path'], len(audio)/32000, len(re.findall(r'[^\W_]+', row['transcription'])))
