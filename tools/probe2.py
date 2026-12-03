import re, ssl, urllib.request, urllib.parse, urllib.error
CTX=ssl._create_unverified_context(); UA={'User-Agent':'Mozilla/5.0'}; OUT=[]
def get(u,n=200000):
    try: r=urllib.request.urlopen(urllib.request.Request(u,headers=UA),timeout=12)
    except urllib.error.URLError as e:
        if 'CERTIFICATE' not in str(e): raise
        r=urllib.request.urlopen(urllib.request.Request(u,headers=UA),timeout=12,context=CTX)
    return r.geturl(), r.read(n).decode('utf-8','replace')
def probe(name,url):
    try:
        f,t=get(url); L=t.splitlines(); audio='#EXT-X-MEDIA:TYPE=AUDIO' in t
        vs=[]
        for k,l in enumerate(L):
            if l.startswith('#EXT-X-STREAM-INF'):
                bw=int(re.search(r'BANDWIDTH=(\d+)',l).group(1)); res=re.search(r'RESOLUTION=\d+x(\d+)',l)
                vs.append((bw,int(res.group(1)) if res else 0,urllib.parse.urljoin(f,L[k+1].strip())))
        vs.sort(); pl=vs[0][2] if vs else f; pt=t
        if vs: pf,pt=get(pl)
        else: pf=f
        seg=[x for x in pt.splitlines() if x and not x.startswith('#')]
        if not seg: return 'NOSEG'
        get(urllib.parse.urljoin(pf,seg[-1]),30000)
        low=next((v for v in vs if v[1]>=360),vs[0]) if vs else None
        return 'OK audio=%s maxres=%s low=%s'%(audio, max([v[1] for v in vs] or [0]), (str(low[0]//1000)+'k '+low[2]) if low else '-')
    except Exception as e: return 'DEAD '+str(e)[:50]
for fn in ['playlists/emirats.m3u','tools/cand.m3u']:
    L=open(fn,encoding='utf-8').read().splitlines()
    name=None
    for l in L:
        if l.startswith('#EXTINF'): name=l.split(',',1)[1]
        elif l.startswith('http') and name: OUT.append(f'{name} || {probe(name,l)} || {l}'); name=None
for j in range(0,len(OUT),9): print('::notice title=r%02d::'%j+'%0A'.join(OUT[j:j+9]))
