#!/usr/bin/env python3
"""guess kernel config of phone from kallsyms, diff it with X2 user build config
for each `obj-$(CONFIG_X) += foo.o` in X2 kernel, look up non-static functions of foo.c in phone's kallsyms"""
import re,os,sys
X='x2_source/X2_ROW_OpenSource/'; K=X+'android/kernel/'; C=X+'bsp/mediatek/config/'
cfg={}
for f in ('mt6595/autoconfig/kconfig/platform','lenovo95_lwt_x2_kk/autoconfig/kconfig/project','common/autoconfig/kconfig/USER'):
    for l in open(C+f,errors='replace'):
        m=re.match(r'(CONFIG_\w+)=(.*)',l)
        if m: cfg[m[1]]=m[2].strip()
        m=re.match(r'# (CONFIG_\w+) is not set',l)
        if m: cfg[m[1]]='n'
sy=set()
for l in open('audit/raw/02b_kallsyms.txt'):
    p=l.split()
    if len(p)==3: sy.add(p[2])
fn=re.compile(r'^(?!static|typedef|extern|#)(?:[A-Za-z_][\w\s\*]*?[\s\*])(\w+)\s*\([^;{]*\)\s*(?:__\w+\s*)?\{',re.M)
st=re.compile(r'^static\s[\w\s\*]*?[\s\*](\w+)\s*\([^;{]*\)\s*\{',re.M)
res={}
for base in (K,X+'bsp/mediatek/platform/mt6595/kernel/',X+'bsp/mediatek/kernel/'):
  for r,_,fs in os.walk(base):
    if '/arch/' in r.replace('\\','/') and '/arch/arm' not in r.replace('\\','/'): continue
    if 'Makefile' not in fs: continue
    t=open(os.path.join(r,'Makefile'),errors='replace').read().replace('\\\n',' ')
    for m in re.finditer(r'obj-\$\((CONFIG_\w+)\)\s*[+:]?=\s*(.*)',t):
        for o in m[2].split():
            if not o.endswith('.o'): continue
            srcs=[o]; mm=re.findall(re.escape(o[:-2])+r'-(?:y|objs)\s*[+:]?=\s*(.*)',t)
            for q in mm: srcs+=q.split()
            for s in srcs:
                p=os.path.join(r,s[:-2]+'.c')
                if not os.path.isfile(p): continue
                c=open(p,errors='replace').read()
                g=set(fn.findall(c))-{'if','for','while','switch','module_init'}; big=set(st.findall(c))
                d=res.setdefault(m[1],[0,0]); d[0]+=len((g|big)&sy); d[1]+=len(g|big)
phone={}
for k,(a,b) in res.items():
    if b<3: continue
    x=a/b
    phone[k]='y' if x>0.45 else ('n' if x<0.12 else '?')
same=[k for k in phone if phone[k]!='?' and (cfg.get(k,'n')!='n')==(phone[k]=='y')]
diff=[k for k in phone if phone[k]!='?' and k not in same]
print('config symbols testable: %d, agree: %d, differ: %d, unclear: %d'%(len(phone),len(same),len(diff),sum(v=='?' for v in phone.values())))
print('\nX2 on, phone off:'); [print('  ',k,res[k]) for k in sorted(diff) if phone[k]=='n']
print('\nX2 off, phone on:'); [print('  ',k,res[k]) for k in sorted(diff) if phone[k]=='y']
print('\nunclear:',' '.join(sorted(k for k in phone if phone[k]=='?')))
