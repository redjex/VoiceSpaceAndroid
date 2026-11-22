# Experiment only: sequential vs overlapped recognition+diarization on a restricted set of desktop cores.
# From repository root (after run.py has built classes-new): python tests/pipeline-speed/overlap.py AUDIO.wav MASK [ROUNDS]
# MASK is a Windows affinity mask, e.g. 0x55 = four physical cores, 0x5555 = eight. Prints wall time and peak working set.
import os, subprocess, sys
from pathlib import Path
root = Path(__file__).resolve().parents[2]; here = Path(__file__).resolve().parent
work = root/'build/pipeline-speed'; jar = root/'build/research/onnxruntime-desktop-1.24.3.jar'
cp = str(work/'classes-new') + os.pathsep + str(jar)
subprocess.run(['javac','--release','17','-encoding','UTF-8','-nowarn','-cp',cp,'-d',str(work/'classes-new'),str(here/'OverlapBench.java')], check=True)
audio, mask = sys.argv[1], sys.argv[2]; rounds = sys.argv[3] if len(sys.argv) > 3 else '3'
for mode in ['seq', 'overlap', 'overlap', 'seq']:
    log = work/('overlap-'+mode+'.txt')
    args = f"-Xmx1g -cp `\"{cp}`\" com.voicespace.app.OverlapBench `\"{work/'models'}`\" `\"{Path(audio).resolve()}`\" `\"{work/'cache'}`\" {mode} {rounds}"
    ps = (f"$p = Start-Process java -ArgumentList \"{args}\" -PassThru -NoNewWindow -RedirectStandardOutput '{log}'; "
          f"$p.ProcessorAffinity = {int(mask, 16)}; $h = $p.Handle; $p.WaitForExit(); 'peak working set MB: ' + [int]($p.PeakWorkingSet64 / 1MB)")
    out = subprocess.run(['powershell','-NoProfile','-Command',ps], capture_output=True, text=True, cwd=root)
    print(log.read_text().strip()); print(mode, 'mask', mask, out.stdout.strip(), out.stderr.strip()[:300])
