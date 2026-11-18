"""From repository root: python tests/live-diar/run.py (JDK 17, scipy, imageio-ffmpeg, curl)."""
from pathlib import Path
import hashlib, os, subprocess, sys
import imageio_ffmpeg
import wave

work = Path('build/live-diar'); work.mkdir(parents=True, exist_ok=True)
base = Path('tests/live-diar'); src = Path('app/src/main/java/com/voicespace/app')
def run(*args): subprocess.run(args, check=True)
def check(name, digest):
    assert hashlib.sha256((work/name).read_bytes()).hexdigest() == digest, name

if not (work/'901.json').exists():
    run('curl','-fsSL','https://raw.githubusercontent.com/ufian/radio-t-data/f9ac16cb15039ff167b0d40dda8b86ed68928b8f/data_clean/901/901_cc.json','-o',work/'901.json')
check('901.json','492db7fa3c5d7c0047a4bca2cce0d4b4c98f44048713f29341c1d32b6aef28c8')
if not (work/'901.pcm').exists():
    run('curl','-fsSL','-r','0-4194303','https://cdn.radio-t.com/rt_podcast901.mp3','-o',work/'901.mp3')
    run(imageio_ffmpeg.get_ffmpeg_exe(),'-loglevel','error','-y','-i',work/'901.mp3','-t','180','-ar','16000','-ac','1','-f','s16le',work/'901.pcm')
check('901.pcm','3bde4cbce21727e75aa20bf44127ea89ca92b1d5ad6bf14ba4452064a70f8050')
jar = Path('build/research/onnxruntime-desktop-1.24.3.jar')
run('javac','--release','17','-cp',jar,'-d',work,src/'NemotronDiarizer.java',src/'NemotronFrontend.java',*base.glob('*.java'))
if '--calibrate' in sys.argv:
    def bench(ep):
        run('java','-cp',str(work)+os.pathsep+str(jar),'com.voicespace.app.CalibrationBench',work/ep,'build/nemotron')
    bench('901'); run(sys.executable,base/'calibrate.py','fit')
    if not (work/'800.json').exists():
        run('curl','-fsSL','https://raw.githubusercontent.com/ufian/radio-t-data/f9ac16cb15039ff167b0d40dda8b86ed68928b8f/data_clean/800/800_cc.json','-o',work/'800.json')
    if not (work/'800.pcm').exists():
        run('curl','-fsSL','-r','0-12582911','https://cdn.radio-t.com/rt_podcast800.mp3','-o',work/'800.mp3')
        run(imageio_ffmpeg.get_ffmpeg_exe(),'-loglevel','error','-y','-i',work/'800.mp3','-ss','300','-t','180','-ar','16000','-ac','1','-f','s16le',work/'800.pcm')
    check('800.pcm','2bc8cf8a3a0774ebafa0d5c4dd8275c58211d9f137c9b380c7ec28b69aac2466')
    check('800.json','1b785be869e46b316f4ff6a3604def9e112c72581b91ab5efae3a3f1ce592e1f')
    bench('800')
    root='https://huggingface.co/datasets/ggfox00000/dia-voxconverse-test/resolve/7e3ea2807400b9ed79451e20513f7a50ac4fd846'
    for ep,pcm_hash,rttm_hash in [
            ('aepyx','01931ae30828826be6c0369984da38ba2649e3d8212f96a98bad595e76b9c0ea','fd5bf3e0ecfacaba66d749e75f39574162b8cb472e7910ecadf0fc949d00e9c9'),
            ('aggyz','1a9de2f35b5e6924da78db9723a3c8c88ee78aa53e5c226d62fb9c4b5fc32185','3734574f9a00f5864d7ed5fe69cef5872234f1d444413c8767c34cfcd3e5ca3e')]:
        if not (work/f'{ep}.pcm').exists():
            run('curl','-fsSL',f'{root}/audio/test/{ep}.wav','-o',work/f'{ep}.source.wav')
            with wave.open(str(work/f'{ep}.source.wav')) as w:
                assert (w.getnchannels(),w.getsampwidth(),w.getframerate())==(1,2,16000)
                (work/f'{ep}.pcm').write_bytes(w.readframes(180*16000))
        if not (work/f'{ep}.rttm').exists():
            run('curl','-fsSL',f'{root}/rttm/test/{ep}.rttm','-o',work/f'{ep}.rttm')
        check(f'{ep}.pcm',pcm_hash); check(f'{ep}.rttm',rttm_hash); bench(ep)
    run(sys.executable,base/'calibrate.py','score','800','aepyx','aggyz'); sys.exit()
for cls in ['LiveBench','PacedCheck']:
    run('java','-cp',str(work)+os.pathsep+str(jar),'com.voicespace.app.'+cls,work,'build/nemotron')
run(sys.executable,base/'score.py')
