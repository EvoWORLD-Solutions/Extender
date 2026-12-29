#!/usr/bin/env python3
"""kkfmt.py <smali root> <class> [method regex]: print, in code order, every Parcel operation, parcelable call, constant
call code and branch of KitKat method, from phone's own smali"""
import sys,re,glob,os
root,cls=sys.argv[1],sys.argv[2]; rx=re.compile(sys.argv[3] if len(sys.argv)>3 else '.')
f=next((p for d in sorted(glob.glob(root+'/*')) for p in [f'{d}/{cls}.smali'] if os.path.isfile(p)),None)
if not f: sys.exit('no class '+cls)
short=lambda s: re.sub(r'L[\w/$]*/([\w$]+);',r'\1',s)
out=None; regs={}
for l in open(f,encoding='utf-8',errors='replace'):
    l=l.strip()
    if l.startswith('.method'):
        name=l.split()[-1]; out=[] if rx.search(name.split('(')[0]) else None; regs={}; head=short(l[8:]); continue
    if out is None: continue
    if l.startswith('.end method'): print('##',head); print('  ',' '.join(out)); out=None; continue
    m=re.match(r'const(?:/\w+)? (\w+), (-?0x[0-9a-f]+)',l)
    if m: regs[m[1]]=int(m[2],16); continue
    m=re.match(r'const-string(?:/jumbo)? (\w+), (".*")',l)
    if m: regs[m[1]]=m[2]; continue
    m=re.match(r'(iget|iput|sget)[\w-]* [^L]*(L[\w/$]+;)->(\w+):',l)
    if m: out.append(('.' if m[1]=='iget' else '=' if m[1]=='iput' else '@')+m[3]); continue
    m=re.match(r'invoke-[\w/]+ \{([^}]*)\}, (\S+)->([\w$<>]+)(\(.*)',l)
    if m:
        a=[x.strip() for x in m[1].split(',')]; c=m[2]; n=m[3]
        if c=='Landroid/os/Parcel;' and n in('obtain','recycle'): continue
        if c=='Landroid/os/Parcel;': out.append(n+('('+str(regs[a[1]])+')' if len(a)>1 and n=='writeInt' and isinstance(regs.get(a[1]),int) else ''))
        elif n=='transact': out.append('**TRANSACT code=%s flags=%s**'%(regs.get(a[1]),regs.get(a[4]) if len(a)>4 else '?'))
        elif 'Parcel;' in m[4] or n in('createFromParcel','asInterface','asBinder'): out.append(short(c)+'.'+n)
        else: out.append('['+n+']')
        continue
    if re.match(r'if-|goto|:(goto|cond|pswitch|sswitch)',l): out.append(l.split()[0] if l[0]!=':' else l)
    elif l.startswith('return'): out.append('ret')
