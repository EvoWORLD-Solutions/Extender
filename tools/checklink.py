#!/usr/bin/env python3
"""checklink.py <tree>: same as Android 10 linker for the driver files, but on PC
find NEEDED files per namespace (sphal, then default, then runtime), look up every imported symbol breadth-first,
do the strict checks of Android 10 for targetSdk 29"""
import sys,struct,os,glob
T=sys.argv[1]
class Elf:
    def __init__(s,p):
        s.path=p; b=s.b=open(p,'rb').read(); s.bad=[]
        ph,sh=struct.unpack_from('<II',b,28); pe,pn,se,sn,sx=struct.unpack_from('<5H',b,42)
        P=[struct.unpack_from('<8I',b,ph+i*pe) for i in range(pn)]
        if se!=40 or sh==0 or sx==0 or sh+sn*se>len(b): s.bad.append('section headers')
        off=lambda v: next(v-x[2]+x[1] for x in P if x[0]==1 and x[2]<=v<x[2]+x[4])
        for x in P:
            if x[0]==1 and x[6]&3==3: s.bad.append('writable+executable segment')
            if x[0]==1 and (x[1]-x[2])%4096: s.bad.append('segment alignment')
        d=next(x for x in P if x[0]==2); D=[]
        if not s.bad:
            secs=[struct.unpack_from('<10I',b,sh+i*se) for i in range(sn)]; dy=[x for x in secs if x[1]==6]
            if len(dy)!=1 or dy[0][4]!=d[1] or dy[0][5]!=d[4]: s.bad.append('.dynamic does not match its segment')
            elif secs[dy[0][6]][1]!=3: s.bad.append('.dynstr')
        for i in range(0,d[4],8):
            t,v=struct.unpack_from('<II',b,d[1]+i)
            if t==0: break
            D.append((t,v))
        g=dict(D); st=off(g[5]); S=lambda o: b[st+o:b.index(b'\0',st+o)].decode()
        s.need=[S(v) for t,v in D if t==1]; s.soname=S(g[14]) if 14 in g else None
        if 22 in g or g.get(30,0)&4: s.bad.append('text relocations')
        if 4 not in g and 0x6ffffef5 not in g: s.bad.append('no hash table')
        if '/' in (s.soname or ''): s.bad.append('path in soname')
        sy=off(g[6]); n=next((x[5]//16 for x in (struct.unpack_from('<10I',b,sh+i*se) for i in range(sn)) if x[1]==11),0)
        if 4 in g: n=struct.unpack_from('<I',b,off(g[4])+4)[0]
        ver=off(g[0x6ffffff0]) if 0x6ffffff0 in g else None
        s.defs={};s.und={};s.weak=set()
        for i in range(1,n):
            nm,val,sz,info,oth,shx=struct.unpack_from('<IIIBBH',b,sy+i*16)
            if info>>4 not in(1,2): continue
            hid=ver is not None and struct.unpack_from('<H',b,ver+2*i)[0]&0x8000
            if shx==0:
                s.und[S(nm)]=info&15
                if info>>4==2: s.weak.add(S(nm))
            elif not hid: s.defs[S(nm)]=(info&15,sz)
NS={'sphal':['system/vendor/lib','system/vendor/lib/egl','system/vendor/lib/hw'],'default':['system/lib'],'runtime':['apex/com.android.runtime/lib/bionic','apex/com.android.runtime/lib']}
PUB={'libc.so','libm.so','libdl.so','liblog.so','libstdc++.so','libsync.so','libhardware.so','libcrypto.so'}
C={}
def find(n,ns):
    if ns=='sphal': order=['sphal']+(['default'] if n in PUB else [])
    else: order=[ns,'runtime' if ns=='default' else 'default']
    for o in order:
        for d in NS[o]:
            p=f'{T}/{d}/{n}'
            if os.path.isfile(p): return (o,p)
        if o=='default' and n in('libc.so','libm.so','libdl.so','ld-android.so'):
            for d in NS['runtime']:
                p=f'{T}/{d}/{n}'
                if os.path.isfile(p): return (o,p)
def get(p): 
    if p not in C: C[p]=Elf(p)
    return C[p]
def check(root,ns):
    err=[]; q=[(ns,root)]; seen=[]
    while q:
        k=q.pop(0)
        if k in seen: continue
        seen.append(k); e=get(k[1])
        for b in e.bad: err.append(f'{os.path.basename(k[1])}: {b}')
        for n in e.need:
            f=find(n,k[0])
            if f: q.append(f)
            else: err.append(f'{os.path.basename(k[1])}: NEEDED {n} not found')
    prov={}
    for k in seen:
        if k[0]!=ns: continue
        e=get(k[1])
        for u in e.und:
            p=next((x for x in seen if u in get(x[1]).defs),None)
            if p: prov.setdefault(os.path.basename(p[1])+' ('+p[0]+')',set()).add(u)
            elif u not in e.weak: err.append(f'{os.path.basename(k[1])}: cannot locate symbol {u}')
            elif u in e.weak: prov.setdefault('weak, missing',set()).add(u)
    return sorted(set(err)),prov
bad=0
roots=[('sphal',p) for d in NS['sphal'] for p in sorted(glob.glob(f'{T}/{d}/*.so'))]+[('default',p) for p in sorted(glob.glob(f'{T}/system/lib/*.so'))+sorted(glob.glob(f'{T}/system/bin/compat10_*'))+[f'{T}/system/bin/app_process32']]
for ns,p in roots:
    e,prov=check(p.replace('\\','/'),ns); bad+=len(e)
    if ns=='sphal' or e: print(('ok   ' if not e else 'FAIL ')+ns+' '+os.path.basename(p))
    for x in e: print('    ',x)
    if ns=='sphal' and '-v' in sys.argv:
        for k in sorted(prov): print('     ',k,len(prov[k]),' '.join(sorted(prov[k])) if len(prov[k])<24 else '')
print('CHECKLINK_OK' if not bad else f'CHECKLINK_FAILED {bad}')
