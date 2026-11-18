from pathlib import Path
import csv, hashlib, subprocess, tarfile

base = Path(__file__).resolve().parent
cache = base/'cache'
cache.mkdir(exist_ok=True)
azure = 'https://azureopendatastorage.blob.core.windows.net/openstt/ru_open_stt_opus/'

def download(url, path):
    if not path.exists():
        tmp = path.with_suffix('.download')
        subprocess.run(['curl','-fsSL','--retry','2',url,'-o',tmp],check=True)
        tmp.replace(path)

if __name__=='__main__':
    for split in ['asr_calls_2_val','public_youtube700_val']:
        manifest=cache/(split+'.csv'); archive=cache/(split+'.tar.gz')
        download(azure+'manifests/'+manifest.name,manifest)
        download(azure+'archives/'+archive.name,archive)
        with manifest.open(encoding='utf8') as f: rows=list(csv.reader(f))
        rows=sorted(rows,key=lambda r:hashlib.sha256(r[0].encode()).digest())[:100]
        wanted={s for r in rows for s in r[:2]}
        with tarfile.open(archive,'r|gz') as tar:
            for m in tar:
                if m.name in wanted:
                    dest=cache/m.name; dest.parent.mkdir(parents=True,exist_ok=True)
                    dest.write_bytes(tar.extractfile(m).read()); wanted.remove(m.name)
        assert not wanted, wanted
