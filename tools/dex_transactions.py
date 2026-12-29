#!/usr/bin/env python3
"""get binder transaction codes (TRANSACTION_x and x_TRANSACTION static ints) from dex in jars,
with matching interface method signature. usage: dex_transactions.py out.tsv a.jar b.jar ..."""
import sys, struct, zipfile, os

class Dex:
    def __init__(s, d):
        s.d = d
        h = struct.unpack_from('<20I', d, 32)
        # file_size header_size endian link_size link_off map_off str_n str_off type_n type_off proto_n proto_off
        # field_n field_off meth_n meth_off class_n class_off data_n data_off
        _,_,_,_,_,_, s.sn,s.so, s.tn,s.to, s.pn,s.po, s.fn,s.fo, s.mn,s.mo, s.cn,s.co, _,_ = h
    def u(s, o):
        r = sh = 0
        while True:
            b = s.d[o]; o += 1
            r |= (b & 0x7f) << sh; sh += 7
            if not b & 0x80: return r, o
    def string(s, i):
        o = struct.unpack_from('<I', s.d, s.so + 4*i)[0]
        _, o = s.u(o)
        return s.d[o:s.d.index(b'\0', o)].decode('utf-8', 'replace')
    def type(s, i): return s.string(struct.unpack_from('<I', s.d, s.to + 4*i)[0])
    def field(s, i):
        c,t,n = struct.unpack_from('<HHI', s.d, s.fo + 8*i); return s.type(t), s.string(n)
    def method(s, i):
        c,p,n = struct.unpack_from('<HHI', s.d, s.mo + 8*i)
        _,r,po = struct.unpack_from('<III', s.d, s.po + 12*p)
        a = []
        if po:
            k = struct.unpack_from('<I', s.d, po)[0]
            a = [s.type(x) for x in struct.unpack_from('<%dH' % k, s.d, po+4)]
        return s.string(n), '(' + ''.join(a) + ')' + s.type(r)
    def value(s, o):
        b = s.d[o]; o += 1
        t, a = b & 0x1f, b >> 5
        if t in (0x1e, 0x1f): return (None if t == 0x1e else bool(a)), o
        if t == 0x1c:
            n, o = s.u(o); l = []
            for _ in range(n): v, o = s.value(o); l.append(v)
            return l, o
        if t == 0x1d:
            _, o = s.u(o); n, o = s.u(o)
            for _ in range(n): _, o = s.u(o); _, o = s.value(o)
            return None, o
        raw = s.d[o:o+a+1]; o += a+1
        if t == 0x17: return s.string(int.from_bytes(raw, 'little')), o
        return int.from_bytes(raw, 'little', signed=t in (0, 2, 4, 6)), o
    def classes(s):
        for i in range(s.cn):
            c,_,_,_,_,_,data,sv = struct.unpack_from('<8I', s.d, s.co + 32*i)
            name = s.type(c)[1:-1]; stat = []; meth = []
            if data:
                o = data
                ns,o = s.u(o); ni,o = s.u(o); nd,o = s.u(o); nv,o = s.u(o)
                x = 0
                for _ in range(ns):
                    dlt,o = s.u(o); _,o = s.u(o); x += dlt; stat.append(s.field(x))
                for _ in range(ni): _,o = s.u(o); _,o = s.u(o)
                for k in (nd, nv):
                    x = 0
                    for _ in range(k):
                        dlt,o = s.u(o); _,o = s.u(o); _,o = s.u(o); x += dlt; meth.append(s.method(x))
            vals = []
            if sv:
                n, o = s.u(sv)
                for _ in range(n): v, o = s.value(o); vals.append(v)
            vals += [0] * (len(stat) - len(vals))
            yield name, list(zip(stat, vals)), meth

def main():
    out, jars = sys.argv[1], sys.argv[2:]
    rows = []; ifs = {}
    for j in jars:
        z = zipfile.ZipFile(j)
        for n in z.namelist():
            if not n.endswith('.dex'): continue
            for name, st, me in Dex(z.read(n)).classes():
                ifs.setdefault(name, me)
                for (t, f), v in st:
                    if t == 'I' and (f.startswith('TRANSACTION_') or f.endswith('_TRANSACTION')):
                        rows.append((os.path.basename(j), name, f, v))
    def camel(f):
        p = f[:-12].lower().split('_'); return p[0] + ''.join(x.title() for x in p[1:])
    with open(out, 'w', newline='\n') as fo:
        fo.write('jar\tinterface\tcode\tconstant\tsignatures\n')
        for j, c, f, v in sorted(rows, key=lambda r: (r[1], r[3])):
            itf = c.replace('/', '.'); itf = itf[:-5] if itf.endswith('$Stub') else itf
            m = f[12:] if f.startswith('TRANSACTION_') else camel(f)
            # KK AIDL add nothing for overload (duplicate is illegal), so name match is enough
            sig = [x[0] + x[1] for x in ifs.get(itf.replace('.', '/'), []) if x[0].lower() == m.lower()]
            fo.write('\t'.join((j, itf, str(v), f, ' | '.join(sig))) + '\n')
    print(len(rows), 'codes,', len({r[1] for r in rows}), 'interfaces')
main()
