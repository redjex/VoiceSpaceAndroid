from prepare import cache
import html,re,subprocess,sys
import imageio_ffmpeg

video='GO9oUI4UIFo'
media=cache/'standup.webm'; vtt=cache/'standup.ru.vtt'
if not (media.exists() and vtt.exists()):
    subprocess.run([sys.executable,'-m','yt_dlp','--no-cache-dir','-f','251-1/251','--write-subs','--sub-langs','ru','-o',str(cache/'standup.%(ext)s'),'https://www.youtube.com/watch?v='+video],check=True)
def sec(t):
    h,m,s=t.split(':'); return int(h)*3600+int(m)*60+float(s)
clip=cache/'standup'; clip.mkdir(exist_ok=True)
parts=[]; start=None
for block in vtt.read_text('utf-8-sig').split('\n\n'):
    lines=block.strip().splitlines()
    if not lines or ' --> ' not in lines[0]: continue
    a,b=map(sec,lines[0].split(' --> ')); start=a if start is None else start
    parts.append(html.unescape(' '.join(lines[1:])))
    if b-start>=180: break
assert b-start>=180
subprocess.run([imageio_ffmpeg.get_ffmpeg_exe(),'-loglevel','error','-y','-i',media,'-ss',str(start),'-t',str(b-start),'-ac','1','-ar','16000',clip/(video+'.wav')],check=True)
(clip/(video+'.txt')).write_text(' '.join(parts),'utf8')
