"""Desktop-JVM stage timing for the offline pipeline around the two models.
From repository root:
  python tests/pipeline-speed/run.py MODE AUDIO.wav [--warmups N] [--rounds N] [--variants base,new] [-D key=value]
MODE: pipeline | decode | chunks | frontend.  AUDIO is any PCM16 WAV; it is served to the production AudioDecoder
through a zero-cost stand-in for MediaExtractor/MediaCodec (tests/pipeline-speed/stubs), so codec time is excluded.
Variant "new" compiles the working tree; "base" compiles build/pipeline-speed/src-base (snapshot taken before the change).
Files owned by other agents are always taken from the snapshot so both variants run the same model code."""
import argparse, os, shutil, subprocess, sys
from pathlib import Path
root = Path(__file__).resolve().parents[2]; here = Path(__file__).resolve().parent
work = root/'build/pipeline-speed'; jar = root/'build/research/onnxruntime-desktop-1.24.3.jar'
prod = root/'app/src/main/java/com/voicespace/app'
MINE = ['TranscriptionPipeline','LiveTranscriber','AudioDecoder','PcmChunks','AsrBoundary','GigaAmFrontend']
THEIRS = ['GigaAmRecognizer','NemotronDiarizer','NemotronFrontend','SpeakerAlignment']
def build(name):
    out = work/('classes-'+name)
    if out.exists(): shutil.rmtree(out)
    out.mkdir(parents=True)
    src = [(work/'src-base' if name == 'base' else prod)/(n+'.java') for n in MINE] + [work/'src-base'/(n+'.java') for n in THEIRS]
    src += [p for p in (here/'stubs').rglob('*.java')] + [here/'PipeBench.java']
    subprocess.run(['javac','--release','17','-encoding','UTF-8','-nowarn','-cp',str(jar),'-d',str(out)] + [str(s) for s in src], check=True)
    return out
if __name__ == '__main__':
    p = argparse.ArgumentParser(); p.add_argument('mode'); p.add_argument('audio')
    p.add_argument('--warmups', default='1'); p.add_argument('--rounds', default='4'); p.add_argument('--variants', default='base,new')
    p.add_argument('--models', default=str(work/'models')); p.add_argument('-D', action='append', default=[])
    a = p.parse_args()
    variants = [v+'='+str(build(v)) for v in a.variants.split(',')]
    driver = work/'classes-driver'; driver.mkdir(exist_ok=True)
    subprocess.run(['javac','--release','17','-d',str(driver),str(here/'Pair.java')], check=True)
    dump = work/('out-'+Path(a.audio).stem+'-')
    sys.exit(subprocess.run(['java','-Xmx3g'] + ['-D'+d for d in a.D] + ['-cp', str(driver)+os.pathsep+str(jar), 'Pair', a.mode, a.models,
        str(Path(a.audio).resolve()), str(work/'cache'), a.warmups, a.rounds, str(dump)] + variants, cwd=root).returncode)
