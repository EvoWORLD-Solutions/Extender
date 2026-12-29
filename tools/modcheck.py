"""modcheck.py <module.ko> [...]: check module against phone's real kernel, without loading it"""
import re, struct, sys
from capstone import Cs, CS_ARCH_ARM, CS_MODE_ARM

BASE = 0xc0008000
k = open('backup/boot_2026-12-29/kernel.bin', 'rb').read()
sym = {}
for l in open('results/reboot_1226/open/SYS_KALLSYMS', errors='replace'):
    p = l.split()
    if len(p) == 3: sym.setdefault(p[2], int(p[0], 16))
word = lambda a: struct.unpack_from('<I', k, a - BASE)[0]
text = lambda a: k[a - BASE:k.index(b'\0', a - BASE)].decode()
at = sym['inode_init_always']
ok = True
def check(what, good, more=''):
    global ok
    ok &= bool(good)
    print('ok ' if good else 'BAD', what, more)

check('stock instructions', (word(at + 0xd4), word(at + 0xdc)) == (0xe3a020d8, 0xe3402202), '%08x %08x' % (word(at + 0xd4), word(at + 0xdc)))
for i in Cs(CS_ARCH_ARM, CS_MODE_ARM).disasm(struct.pack('<II', 0xe3a020da, 0xe3402002), at): print('    new:', i.mnemonic, i.op_str)
for n in ('ftrace_modify_code', 'set_kernel_text_rw', 'set_kernel_text_ro'): check('exists: ' + n, n in sym)
for f in sys.argv[1:]:
    d = open(f, 'rb').read()
    print('--', f)
    check('ELF 32-bit ARM relocatable EABI5', d[:6] == b'\x7fELF\x01\x01' and struct.unpack_from('<HH', d, 16) == (1, 40), hex(struct.unpack_from('<I', d, 36)[0]))
    off, (sz, n, si) = struct.unpack_from('<I', d, 32)[0], struct.unpack_from('<HHH', d, 46)
    sh = [struct.unpack_from('<10I', d, off + i * sz) for i in range(n)]
    s = lambda o: d[o:d.index(b'\0', o)].decode()
    names = [s(sh[si][4] + h[0]) for h in sh]
    print('    sections:', ' '.join(x for x in names if x))
    st = next(h for h in sh if h[1] == 2)
    syms = [struct.unpack_from('<IIIBBH', d, st[4] + i * 16) for i in range(st[5] // 16)]
    sn = [s(sh[st[6]][4] + y[0]) if y[0] else (names[y[5]] if y[5] < n else '') for y in syms]
    for y, x in zip(syms, sn):
        if y[5] == 0 and x: check('kernel offers ' + x, '__ksymtab_' + x in sym and text(word(sym['__ksymtab_' + x] + 4)) == x and word(sym['__ksymtab_' + x]) == sym[x], hex(sym.get(x, 0)))
    m = names.index('.gnu.linkonce.this_module')
    check('module block size and name', sh[m][5] == 0x180, s(sh[m][4] + 0xc))
    kinds = set()
    for h, x in zip(sh, names):
        if h[1] != 9: continue
        for i in range(h[5] // 8):
            o, inf = struct.unpack_from('<II', d, h[4] + i * 8)
            kinds.add(inf & 255)
            if h[7] == m: print('    this_module+%x ->' % o, sn[inf >> 8], '(%s+%x)' % (names[syms[inf >> 8][5]], struct.unpack_from('<I', d, sh[m][4] + o)[0]))
    check('only links this kernel knows', kinds <= {0, 1, 2, 28, 29, 40, 42, 43, 44}, str(kinds))
    info = d[sh[names.index('.modinfo')][4]:][:sh[names.index('.modinfo')][5]].split(b'\0')
    v = next(x[9:] for x in info if x.startswith(b'vermagic='))
    check('version text', k.count(v + b'\0') >= 1, repr(v))
    print('    info:', info)
print('MODCHECK_OK' if ok else 'MODCHECK_FAILED')
