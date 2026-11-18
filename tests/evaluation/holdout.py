"""Prepare two previously unscored shows. No ASR output used to choose intervals."""
from prepare import cache, download
import html, json, subprocess, sys
import imageio_ffmpeg

confirm = '--confirm' in sys.argv
p = cache/('confirmation' if confirm else 'holdout'); p.mkdir(exist_ok=True)
def clip(name, source, start, end, text):
    subprocess.run([imageio_ffmpeg.get_ffmpeg_exe(), '-loglevel','error','-y','-i',source,
                    '-ss',str(start),'-t',str(end-start),'-ac','1','-ar','16000',p/(name+'.wav')],check=True)
    (p/(name+'.txt')).write_text(' '.join(text),'utf8')

video = 'UyjYUQVDVlI' if confirm else 'MChJmJ1jLo0'
if not all((cache/(video+ext)).exists() for ext in ('.ru.vtt','.webm')):
    subprocess.run([sys.executable,'-m','yt_dlp','-f','251-1/251','--write-subs','--sub-langs','ru',
                    '-o',str(cache/'%(id)s.%(ext)s'),'https://www.youtube.com/watch?v='+video],check=True)
def sec(t):
    h,m,s=t.split(':'); return int(h)*3600+int(m)*60+float(s)
text=[]; start=None
for block in (cache/(video+'.ru.vtt')).read_text('utf-8-sig').split('\n\n'):
    lines=block.strip().splitlines()
    if not lines or ' --> ' not in lines[0]: continue
    a,b=map(sec,lines[0].split(' --> ')); start=a if start is None else start
    text.append(html.unescape(' '.join(lines[1:])))
    if b-start>=180: break
assert b-start>=180
clip(video,cache/(video+'.webm'),start,b,text)

ep='898' if confirm else '899'
download(f'https://raw.githubusercontent.com/ufian/radio-t-data/f9ac16cb15039ff167b0d40dda8b86ed68928b8f/data_clean/{ep}/{ep}_cc.json',cache/(ep+'.json'))
subs=json.loads((cache/(ep+'.json')).read_text('utf8'))['subs']
end=next(s['etime'] for s in subs if s['etime']>=180)
if not (cache/(ep+'.mp3')).exists():
    subprocess.run(['curl','-fsSL','-r','0-8388607',f'https://cdn.radio-t.com/rt_podcast{ep}.mp3','-o',cache/(ep+'.mp3')],check=True)
clip(ep,cache/(ep+'.mp3'),0,end,[s['text'] for s in subs if s['stime']<end])
