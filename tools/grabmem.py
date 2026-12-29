"""grabmem.py <pid> <folder>: copy private writable memory of live process (read only for it). mem.bin + mem.idx
address is calculated here, because phone shell count only to 2^31"""
import subprocess,sys,re,os
pid,out=sys.argv[1:3]; R='/data/local/tmp/grab'
def sh(c): return subprocess.run(['adb','shell',f"su -c '{c}'"],capture_output=True,text=True).stdout.replace('\r','')
maps=sh(f'cat /proc/{pid}/maps'); open(f'{out}/maps_{pid}.txt','w',newline='\n').write(maps)
s=['B=/system/xbin/busybox','cd '+R]; idx=[]
for l in maps.splitlines():
    f=l.split(None,5)
    if len(f)<5: continue
    a,b=[int(x,16)//4096 for x in f[0].split('-')]; n=f[5] if len(f)>5 else ''
    if f[1]!='rw-p' or re.search(r'^/dev/|partition_alloc|/ashmem|dalvik-|jit-cache',n) or b-a>16384: continue
    idx.append((a,b,n))
    # padding keep place of unreadable page
    s.append(f'$B dd if=/proc/{pid}/mem of=mem.bin bs=4096 skip={a} seek={sum(y-x for x,y,_ in idx[:-1])} count={b-a} conv=notrunc 2>/dev/null')
total=sum(y-x for x,y,_ in idx); s.append('$B gzip -c mem.bin > mem.bin.gz; chmod 755 .; chmod 644 *; ls -l')
open(f'{out}/grab.sh','w',newline='\n').write('\n'.join(s)+'\n')
sh(f'mkdir -p {R}; chmod 777 {R}; rm -f {R}/*'); subprocess.run(['adb','push',f'{out}/grab.sh',R+'/grab.sh'],capture_output=True)
print(sh(f'sh {R}/grab.sh')); subprocess.run(['adb','pull',R+'/mem.bin.gz',f'{out}/mem_{pid}.bin.gz'],capture_output=True)
o=0
with open(f'{out}/mem_{pid}.idx','w') as g:
    for a,b,n in idx: g.write(f'{a*4096:x}-{b*4096:x} rw-p {o*4096} {n}\n'); o+=b-a
import gzip; d=gzip.open(f'{out}/mem_{pid}.bin.gz').read(); print('expected',total*4096,'copied',len(d))
z=sum(1 for i in range(0,len(d),4096) if d[i:i+4096].count(0)==len(d[i:i+4096])); print('empty pages',z,'of',len(d)//4096)
