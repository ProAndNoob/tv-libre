import re, sys, ssl, urllib.request, urllib.parse
OUT=[]
CTX=ssl._create_unverified_context()
UA={'User-Agent':'Mozilla/5.0'}
def get(u, n=200000):
    try:
        r=urllib.request.urlopen(urllib.request.Request(u,headers=UA),timeout=15)
    except urllib.error.URLError as e:
        if 'CERTIFICATE' not in str(e): raise
        OUT.append('  (cert invalide: '+u[:60]+')')
        r=urllib.request.urlopen(urllib.request.Request(u,headers=UA),timeout=15,context=CTX)
    return r.geturl(), r.read(n)
lines=open('playlists/emirats.m3u',encoding='utf-8').read().splitlines()
i=1
while i < len(lines):
    name=lines[i].split(',',1)[1]; url=lines[i+1]; i+=2
    try:
        final, body = get(url); t=body.decode('utf-8','replace')
        vs=[]
        L=t.splitlines()
        for k,l in enumerate(L):
            if l.startswith('#EXT-X-STREAM-INF'):
                bw=int(re.search(r'BANDWIDTH=(\d+)',l).group(1)); res=re.search(r'RESOLUTION=(\d+x\d+)',l)
                vs.append((bw, res.group(1) if res else '-', urllib.parse.urljoin(final, L[k+1].strip())))
        vs.sort()
        if vs:
            pick=next((v for v in vs if v[1]=='-' or int(v[1].split('x')[1])>=360), vs[0])
            ok='ok'
            try:
                f2,b2=get(pick[2]); seg=[x for x in b2.decode('utf-8','replace').splitlines() if x and not x.startswith('#')]
                if seg: get(urllib.parse.urljoin(f2,seg[-1]),50000)
            except Exception as e: ok='segfail '+str(e)[:40]
            allv=' '.join(f'{b//1000}k/{r}' for b,r,_ in vs)
            OUT.append(f'{name}::{ok}|{pick[0]//1000}k|{pick[1]}|{pick[2]}|ALL {allv}')
        else:
            seg=[x for x in L if x and not x.startswith('#')]
            if seg: get(urllib.parse.urljoin(final,seg[-1]),50000)
            OUT.append(f'{name}::single|{url}')
    except Exception as e:
        OUT.append(f'{name}::DEAD {str(e)[:80]}')

for j in range(0,len(OUT),8):
    print('::notice title=r%d::'%j + '%0A'.join(OUT[j:j+8]))
