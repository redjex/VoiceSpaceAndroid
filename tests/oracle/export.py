"""From root: python tests/oracle/export.py [fixture-dir]"""
import os, subprocess, sys, wave
from pathlib import Path

fixture = Path(sys.argv[1]) if len(sys.argv)>1 else Path('build/beam-eval')
work = fixture/'oracle'; work.mkdir(exist_ok=True)
src = Path('app/src/main/java/com/voicespace/app')
jar = Path('build/research/onnxruntime-desktop-1.24.3.jar')
subprocess.run(['javac','--release','17','-encoding','UTF-8','-cp',jar,'-d',work,
                *(src/(s+'.java') for s in ['GigaAmRecognizer','GigaAmFrontend','AsrBoundary','PcmChunks']),
                'tests/evaluation/RecordingStore.java','tests/oracle/Export.java'],check=True)
with wave.open(str(fixture/'holdout.wav')) as w:
    assert (w.getnchannels(),w.getframerate(),w.getsampwidth()) == (1,16000,2)
    (work/'input.pcm').write_bytes(w.readframes(w.getnframes()))
subprocess.run(['java','-Xmx2g','-cp',str(work)+os.pathsep+str(jar),'com.voicespace.app.Export',
                'build/research/models',work/'input.pcm',work/'nbest.tmp'],check=True)
(work/'nbest.tmp').replace(work/'nbest.tsv')
