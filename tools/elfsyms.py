#!/usr/bin/env python3
"""from readelf dumps in audit/raw: which non-GPU symbols do PowerVR blobs import, and who has them on phone?"""
import re,sys,collections
def load(*fs):
    L={};cur=None
    for f in fs:
        for l in open(f,encoding='utf-8',errors='replace'):
            if l.startswith('#### '): cur=l[5:].strip().split('/')[-1]; L[cur]=dict(need=[],und=set(),defs=set(),weak=set()); continue
            m=re.search(r'NEEDED.*\[(.*)\]',l)
            if m: L[cur]['need'].append(m[1]); continue
            p=l.split()
            if len(p)>=8 and p[0].endswith(':') and p[0][:-1].isdigit():
                n=p[7].split('@')[0]
                if p[6]=='UND':
                    L[cur]['und'].add(n)
                    if p[4]=='WEAK': L[cur]['weak'].add(n)
                else: L[cur]['defs'].add(n)
    return L
if __name__=='__main__':
    r='audit/raw/'
    G=load(r+'04_elf_gpu.txt'); S=load(r+'04_elf_system.txt',r+'04_elf_system2.txt')
    gdef=set().union(*(v['defs'] for v in G.values()))
    by=collections.defaultdict(lambda: collections.defaultdict(set))
    core=[k for k in G if k not in('hwcomposer.mt6595.so','pvrsrvctl')]
    for b in core:
        for s in G[b]['und']-gdef:
            prov=next((x for x in ['libc.so','libm.so','libdl.so','libstdc++.so','liblog.so','libcutils.so','libutils.so','libui.so','libgui.so','libgui_ext.so','libged.so','libion.so','libsync.so','libhardware.so','libcorkscrew.so','libcrypto.so','libstlport.so'] if x in S and s in S[x]['defs']),None)
            prov=prov or ('WEAK-none' if s in G[b]['weak'] else 'NONE')
            by[prov][s].add(b)
    for p in by:
        print(f'\n== {p} ({len(by[p])})')
        for s in sorted(by[p]): print('  ',s,'<-',','.join(sorted(x[:-3] for x in by[p][s])))
