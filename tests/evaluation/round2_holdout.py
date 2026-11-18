"""Freeze later, disjoint excerpts from the four previously evaluated recordings.

Run holdout.py (also --confirm) first. No network, ASR hypotheses or manual cue edits.
"""
from prepare import cache
import html, json, subprocess, wave
import imageio_ffmpeg

out = cache/'round2-final'; out.mkdir(exist_ok=True)
def stamp(s):
    h,m,s=s.split(':'); return 3600*int(h)+60*int(m)+float(s)

for name in ('898','899','MChJmJ1jLo0','UyjYUQVDVlI'):
    if name.isdigit():
        audio=cache/(name+'.mp3')
        subs=json.loads((cache/(name+'.json')).read_text('utf8'))['subs']
        cues=[(s['stime'],s['etime'],s['text']) for s in subs]
    else:
        audio=cache/(name+'.webm'); cues=[]
        for block in (cache/(name+'.ru.vtt')).read_text('utf-8-sig').split('\n\n'):
            lines=block.strip().splitlines()
            if lines and ' --> ' in lines[0]:
                a,b=map(stamp,lines[0].split(' --> ')); cues.append((a,b,html.unescape(' '.join(lines[1:]))))
    # Start well past the opening excerpt and keep whole cues through 60 seconds.
    cues=[c for c in cues if c[0]>=210]; start=cues[0][0]
    last=next((i for i,c in enumerate(cues) if c[1]>=start+60),len(cues)-1); end=cues[last][1]
    assert end-start>=30
    wav=out/(name+'.wav')
    subprocess.run([imageio_ffmpeg.get_ffmpeg_exe(),'-loglevel','error','-y','-i',audio,'-ss',str(start),'-t',str(end-start),'-ar','16000','-ac','1',wav],check=True)
    with wave.open(str(wav)) as w: assert abs(w.getnframes()/16000-(end-start))<.02, name
    (out/(name+'.txt')).write_text(' '.join(c[2] for c in cues[:last+1]),'utf8')
