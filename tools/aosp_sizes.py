#!/usr/bin/env python3
"""checkout size of every project in r47 manifest, from gitiles metadata (no source download)
usage: aosp_sizes.py <cache_dir> <out.tsv>"""
import sys,os,json,base64,time,urllib.request,urllib.error,xml.etree.ElementTree as ET
from concurrent.futures import ThreadPoolExecutor
H='https://android.googlesource.com/'; T='android-10.0.0_r47'; cache,out=sys.argv[1:3]
def get(u):
    for i in range(6):
        try: return urllib.request.urlopen(urllib.request.Request(u,headers={'User-Agent':'python-urllib'}),timeout=180).read()
        except urllib.error.HTTPError as e:
            if e.code==404: raise
            time.sleep(5*(i+1) if e.code!=429 else 20*(i+1))
        except Exception: time.sleep(4*(i+1))
    raise RuntimeError('failed '+u)
m=os.path.join(cache,'default.xml')
if not os.path.exists(m): open(m,'wb').write(base64.b64decode(get(H+f'platform/manifest/+/refs/tags/{T}/default.xml?format=TEXT')))
P=[(p.get('name'),p.get('path') or p.get('name'),p.get('groups') or '') for p in ET.parse(m).getroot().iter('project')]
def size(x):
    n,p,g=x; f=os.path.join(cache,n.replace('/','_')+'.sz')
    if os.path.exists(f): return open(f).read().split()
    try:
        d=json.loads(get(H+n+f'/+/refs/tags/{T}/?format=JSON&recursive=1&long=1').split(b'\n',1)[1])
        r=[str(sum(e.get('size',0) for e in d['entries'])),str(len(d['entries']))]
    except Exception as e: return ['-1',type(e).__name__+str(getattr(e,'code',''))]
    open(f,'w').write(' '.join(r)); return r
with ThreadPoolExecutor(4) as ex: R=list(ex.map(size,P))
with open(out,'w',newline='\n') as o:
    o.write('path\tname\tgroups\tMB\tfiles\n')
    for (n,p,g),(s,c) in sorted(zip(P,R),key=lambda t:-int(t[1][0])): o.write(f'{p}\t{n}\t{g}\t{int(s)/1e6:.1f}\t{c}\n')
print(len(P),'projects, failed',sum(r[0]=='-1' for r in R),'total GB',sum(max(0,int(r[0])) for r in R)/1e9)
