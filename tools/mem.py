"""read live process on phone (read only). M(pid).u32(addr), .words(addr,n), .where(addr)"""
import subprocess, struct
import os, tempfile
def sh(c):
    """run c as root with output in file, then pull it (KitKat adb has no exec-out)"""
    r='/data/local/tmp/memchunk'; f=os.path.join(tempfile.gettempdir(),'memchunk')
    subprocess.run(['adb','shell',f"su -c '{c} > {r} 2>/dev/null; chmod 644 {r}'"],capture_output=True)
    subprocess.run(['adb','pull',r,f],capture_output=True); return open(f,'rb').read()
class M:
    def __init__(s,pid):
        s.pid=pid; s.p={}; s.maps=[]
        for l in sh(f'cat /proc/{pid}/maps').decode().splitlines():
            f=l.split(); a,b=[int(x,16) for x in f[0].split('-')]; s.maps.append((a,b,f[1],int(f[2],16),' '.join(f[5:])))
    def page(s,a):
        n=a>>20
        if n not in s.p: s.p[n]=sh(f'/system/xbin/busybox dd if=/proc/{s.pid}/mem bs=4096 skip={n*256} count=256')
        return s.p[n]
    def u32(s,a):
        d=s.page(a); o=a&0xfffff
        return struct.unpack_from('<I',d,o)[0] if len(d)>=o+4 else None
    def words(s,a,n): return [s.u32(a+4*i) for i in range(n)]
    def where(s,a):
        for x,y,p,o,n in s.maps:
            if x<=a<y: return f'{n or "anon"}+{a-x+o:x} {p}'
    def show(s,t,a,n):
        print(t,hex(a),s.where(a))
        for i in range(0,n,8): print('  +%03x '%(i*4),' '.join('%08x'%w if w is not None else '?' for w in s.words(a+4*i,8)))
