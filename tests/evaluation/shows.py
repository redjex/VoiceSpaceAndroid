from prepare import cache, download
import json, subprocess, hashlib
import imageio_ffmpeg, pyarrow.parquet as pq

parquet = cache/'podlodka.parquet'
download('https://huggingface.co/datasets/bond005/podlodka_speech/resolve/4a9161485a70ea849ccaa54a72faa9bfc0a60627/data/test-00000-of-00001.parquet', parquet)
assert hashlib.sha256(parquet.read_bytes()).hexdigest()=='53ebea8e77b6470dbafaa2c867586b5a99a6ffedecec4d22465a6c9148b36625'
p = cache/'podlodka'; p.mkdir(exist_ok=True)
for row in pq.read_table(parquet).to_pylist():
    wav=p/row['audio']['path']; wav.write_bytes(row['audio']['bytes'])
    wav.with_suffix('.txt').write_text(row['transcription'],'utf8')

p=cache/'radio-t'; p.mkdir(exist_ok=True)
download('https://raw.githubusercontent.com/ufian/radio-t-data/f9ac16cb15039ff167b0d40dda8b86ed68928b8f/data_clean/900/900_cc.json',p/'900.json')
subs=json.loads((p/'900.json').read_text('utf8'))['subs']
end=next(x['etime'] for x in subs if x['etime']>=180)
refs=[x for x in subs if x['stime']<end]; assert all(x['etime']<=end for x in refs)
mp3=p/'prefix.mp3'
if not mp3.exists(): subprocess.run(['curl','-fsSL','-r','0-8388607','https://cdn.radio-t.com/rt_podcast900.mp3','-o',mp3],check=True)
subprocess.run([imageio_ffmpeg.get_ffmpeg_exe(),'-loglevel','error','-y','-i',mp3,'-t',str(end),'-ac','1','-ar','16000',p/'900.wav'],check=True)
(p/'900.txt').write_text(' '.join(x['text'] for x in refs),'utf8')
(p/'900.labels').write_text(json.dumps([[x['stime'],x['etime'],x['author']] for x in refs]),'utf8')
