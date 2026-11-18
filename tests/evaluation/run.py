"""Run from the repository root after prepare.py and shows.py."""
from prepare import base, cache
import hashlib,json,os,subprocess
from pathlib import Path

repo=base.parent.parent
os.chdir(repo)
pkg=Path('app/src/main/java/com/voicespace/app')
src=[pkg/(name+'.java') for name in ('AsrBoundary','GigaAmFrontend','GigaAmRecognizer','NemotronFrontend','NemotronDiarizer')]
jar=Path('build/research/onnxruntime-desktop-1.24.3.jar')
asr=Path('build/research/models'); diar=Path('build/nemotron')
def sha(p):
    with p.open('rb') as f: return hashlib.file_digest(f,'sha256').hexdigest()
digests={p.as_posix():sha(p) for p in [*src,jar]}
for line in Path('server/deploy/models.manifest').read_text().splitlines():
    if not line or line.startswith('#'): continue
    family,name,size,digest=line.split(); p=({'asr':asr,'diar':diar}[family])/name
    assert p.stat().st_size==int(size) and sha(p)==digest,p
    digests[p.as_posix()]=digest
subprocess.run(['javac','--release','17','-encoding','UTF-8','-cp',jar,'-d',cache,*src,*base.glob('*.java')],check=True)
for batch,groups,count in [('open',('asr_calls_2_val','public_youtube700_val'),200),('shows',('podlodka','radio-t'),21),('standup',('standup',),1)]:
    files=sorted(p.relative_to(repo).as_posix() for g in groups for p in (cache/g).rglob('*.wav')); assert len(files)==count
    listing=cache/(batch+'.list'); listing.write_text('\n'.join(files),'utf8')
    subprocess.run(['java','-Xmx4g','-cp',str(cache)+os.pathsep+str(jar),'com.voicespace.app.Bench',asr,diar,listing,cache/(batch+'.out')],check=True)
(base/'runtime.json').write_text(json.dumps(digests,indent=2)+'\n','utf8')
