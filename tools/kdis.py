"""kdis.py <function|function:bytes> [...]: disassemble functions of phone's kernel, with symbol names
need backup/boot_2026-12-29/kernel.bin (tools/kernel_unpack.py) and addresses from crash report"""
import bisect, sys
from capstone import Cs, CS_ARCH_ARM, CS_MODE_ARM

BASE = 0xc0008000
syms = sorted((int(p[0], 16), p[2], p[1]) for p in (l.split() for l in open('results/reboot_1226/open/SYS_KALLSYMS', errors='replace')) if len(p) == 3 and int(p[0], 16) >= BASE)
adr = [s[0] for s in syms]
name = {}
for a, n, _ in syms:
    name.setdefault(n, a)
k = open('backup/boot_2026-12-29/kernel.bin', 'rb').read()
md = Cs(CS_ARCH_ARM, CS_MODE_ARM)
md.skipdata = True

def where(a):
    i = bisect.bisect_right(adr, a) - 1
    return syms[i][1] + ('+%x' % (a - adr[i]) if a != adr[i] else '') if i >= 0 else ''

for f in sys.argv[1:]:
    f, _, n = f.partition(':')
    a = name[f]
    e = a + int(n) if n else adr[bisect.bisect_right(adr, a)]
    print('==', f, hex(a), e - a)
    hi = {}
    for i in md.disasm(k[a - BASE:e - BASE], a):
        t = i.op_str
        if i.mnemonic.startswith('b') and t.startswith('#0x'):
            t += ' ' + where(int(t[1:], 16))
        p = t.split(', #')
        if i.mnemonic == 'movw': hi[p[0]] = int(p[1], 0)
        if i.mnemonic == 'movt' and p[0] in hi:
            v = int(p[1], 0) << 16 | hi[p[0]]
            t += '   ; %x %s' % (v, where(v) if v >= BASE else '')
        print('%x %s %s' % (i.address, i.mnemonic, t))
