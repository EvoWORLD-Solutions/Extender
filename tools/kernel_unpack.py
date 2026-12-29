"""kernel_unpack.py <boot.img> <out>: write unpacked kernel of Android boot image (loaded at 0xc0008000)"""
import re, struct, sys, zlib

d = open(sys.argv[1], 'rb').read()
assert d[:8] == b'ANDROID!'
size, page = struct.unpack_from('<I', d, 8)[0], struct.unpack_from('<I', d, 36)[0]
k = d[page:page + size]
for m in re.finditer(b'\x1f\x8b\x08', k):
    try:
        out = zlib.decompressobj(31).decompress(k[m.start():])
    except zlib.error:
        continue
    if len(out) > 4000000:
        open(sys.argv[2], 'wb').write(out)
        print(len(out), re.findall(rb'Linux version [^\n]{10,150}', out)[:1])
        break
