from prepare import cache, base
import subprocess
from pathlib import Path

out=cache/'frontend-pair'; out.mkdir(exist_ok=True)
prior=out/'PriorFrontend.java'
prior.write_bytes(subprocess.check_output(['git','cat-file','blob','890ea346f9db66c53a5b419e1d030dd83853e0f3']).replace(b'GigaAmFrontend',b'PriorFrontend'))
subprocess.run(['javac','--release','17','-encoding','UTF-8','-d',out,prior,Path('app/src/main/java/com/voicespace/app/GigaAmFrontend.java'),base/'FrontendPair.java'],check=True)
subprocess.run(['java','-cp',out,'com.voicespace.app.FrontendPair',cache/'round2-final/899.wav'],check=True)
