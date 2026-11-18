"""Fetch only allowlisted Radio-T captions; export a dense quantized character trigram."""
from pathlib import Path
import hashlib, json, math, re, struct, urllib.request
from collections import Counter

ROOT = Path(__file__).resolve().parents[2]
OUT = ROOT/'build/ctc-fusion'
REV = 'f9ac16cb15039ff167b0d40dda8b86ed68928b8f'
A = ' абвгдежзийклмнопрстуфхцчшщъыьэюя'

def main():
    cache = OUT/'captions'; cache.mkdir(parents=True, exist_ok=True)
    uni, bi, tri = Counter(), Counter(), Counter()
    manifest = []
    for ep in range(880, 890):
        url = f'https://raw.githubusercontent.com/ufian/radio-t-data/{REV}/data_clean/{ep}/{ep}_cc.json'
        file = cache/f'{ep}.json'
        if not file.exists(): file.write_bytes(urllib.request.urlopen(url, timeout=40).read())
        data = file.read_bytes(); words = chars = 0
        for row in json.loads(data)['subs']:
            ws = re.findall('[а-я]+', row['text'].lower().replace('ё','е')); words += len(ws)
            h = j = ' '
            for k in ' '.join(ws):
                uni[k] += 1; bi[j+k] += 1; tri[h+j+k] += 1; h,j=j,k; chars+=1
        manifest.append(dict(url=url, sha256=hashlib.sha256(data).hexdigest(), bytes=len(data), words=words, chars=chars))
    total=sum(uni.values()); output=bytearray(b'RCT1')
    for h in A:
        for j in A:
            b=sum(bi[j+c] for c in A); t=sum(tri[h+j+c] for c in A)
            for c in A:
                p1=(uni[c]+1)/(total+len(A)); p2=(bi[j+c]+16*p1)/(b+16)
                p=(tri[h+j+c]+16*p2)/(t+16)
                output.extend(struct.pack('>h', round(math.log(p)*1024)))
    (OUT/'ru-ctc.lm').write_bytes(output)
    (OUT/'training.json').write_text(json.dumps(manifest, indent=2)+'\n','utf8')
    print(sum(x['words'] for x in manifest), len(output), hashlib.sha256(output).hexdigest())

if __name__=='__main__': main()
