#!/usr/bin/env python3
"""ext4get.py <image> ls [text] | get <folder> <path>...: list or copy files out of raw ext4 image. read only"""
import os, struct, sys


class Ext4:
    def __init__(self, path):
        self.f = open(path, 'rb')
        s = self.at(1024, 1024)
        self.bs = 1024 << struct.unpack_from('<I', s, 24)[0]
        self.first = struct.unpack_from('<I', s, 20)[0]
        self.ipg = struct.unpack_from('<I', s, 40)[0]
        self.isz = struct.unpack_from('<H', s, 88)[0]
        wide = struct.unpack_from('<I', s, 96)[0] & 0x80
        self.gsz = struct.unpack_from('<H', s, 254)[0] if wide else 32

    def at(self, o, n):
        self.f.seek(o)
        return self.f.read(n)

    def inode(self, n):
        g, i = divmod(n - 1, self.ipg)
        t = struct.unpack('<I', self.at((self.first + 1) * self.bs + g * self.gsz + 8, 4))[0]
        return self.at(t * self.bs + i * self.isz, self.isz)

    def extents(self, b):
        _, n, _, depth = struct.unpack_from('<HHHH', b)
        for k in range(n):
            e = b[12 + 12 * k:24 + 12 * k]
            if depth:
                yield from self.extents(self.at(struct.unpack_from('<I', e, 4)[0] * self.bs, self.bs))
            else:
                lb, ln, hi, lo = struct.unpack('<IHHI', e)
                yield lb, ln & 0x7fff, hi << 32 | lo

    def old(self, block, depth):
        if not block:
            return [0] * (self.bs // 4) ** depth
        if not depth:
            return [block]
        return [x for p in struct.unpack('<%dI' % (self.bs // 4), self.at(block * self.bs, self.bs)) for x in self.old(p, depth - 1)]

    def data(self, i):
        size = struct.unpack_from('<I', i, 4)[0]
        if i[0x21 + 1] & 8 or struct.unpack_from('<I', i, 32)[0] & 0x80000:
            out = bytearray(size)
            for lb, n, p in self.extents(i[40:100]):
                o = lb * self.bs
                d = self.at(p * self.bs, n * self.bs)[:max(0, size - o)]
                out[o:o + len(d)] = d
            return bytes(out)
        if size < 60 and i[1] >> 4 == 10:
            return i[40:40 + size]
        p = struct.unpack_from('<15I', i, 40)
        blocks = list(p[:12])
        for d in (1, 2, 3):
            if len(blocks) * self.bs < size:
                blocks += self.old(p[11 + d], d)
        return b''.join(self.at(b * self.bs, self.bs) if b else bytes(self.bs) for b in blocks[:-(-size // self.bs)])[:size]

    def walk(self, n=2, path=''):
        d, o = self.data(self.inode(n)), 0
        while o + 8 <= len(d):
            i, ln, nl, _ = struct.unpack_from('<IHBB', d, o)
            name = d[o + 8:o + 8 + nl].decode('utf8', 'replace')
            if ln < 8:
                break
            o += ln
            if not i or name in ('.', '..', 'lost+found'):
                continue
            node = self.inode(i)
            kind = node[1] >> 4
            yield path + '/' + name, kind, struct.unpack_from('<I', node, 4)[0], i
            if kind == 4:
                yield from self.walk(i, path + '/' + name)


def main():
    e = Ext4(sys.argv[1])
    if sys.argv[2] == 'ls':
        for p, k, s, _ in e.walk():
            if len(sys.argv) < 4 or sys.argv[3].lower() in p.lower():
                print('%10d %s%s' % (s, p, '/' if k == 4 else ''))
        return
    want = set(sys.argv[4:])
    for p, k, s, i in e.walk():
        if p in want:
            t = os.path.join(sys.argv[3], os.path.basename(p))
            os.makedirs(sys.argv[3], exist_ok=True)
            with open(t, 'wb') as f:
                f.write(e.data(e.inode(i)))
            print(p, s)


main()
