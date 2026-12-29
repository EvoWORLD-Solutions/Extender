"""applog.py <log on phone, like kiwi2> <package> [max lines]: copy the log, show lines of last start of that app
(all its processes). repeated line is shown once"""
import re,subprocess,sys; sys.stdout.reconfigure(encoding="utf-8")
name,pkg=sys.argv[1:3]; top=int(sys.argv[3]) if len(sys.argv)>3 else 120
out=f'results/log_{name}.txt'
subprocess.run(['adb','shell',f"su -c 'cp /data/local/tmp/log_{name}.txt /data/local/tmp/log_pull.txt; chmod 644 /data/local/tmp/log_pull.txt'"],check=True)
subprocess.run(['adb','pull','/data/local/tmp/log_pull.txt',out],check=True,stdout=subprocess.DEVNULL)
rx=re.compile(r'^\S+ (\S+)\s+(\d+)\s+(\d+) (\w) (.*)$'); L=[m.groups() for m in map(rx.match,open(out,encoding='utf-8',errors='replace')) if m]
starts=[(i,re.search(r'(\S+) started by Android 10, pid (\d+)',x[4])) for i,x in enumerate(L) if 'compat10router' in x[4] and 'started by' in x[4]]
starts=[(i,m[1],m[2]) for i,m in starts if m and m[1].startswith(pkg)]
main=[s for s in starts if s[1]==pkg]
if not main: sys.exit('no start of '+pkg)
first=main[-1][0]; pids={p:n for i,n,p in starts if i>=first}; print(pids); seen=set(); n=0
for t,p,th,lv,txt in L[first:]:
    if p in pids or (pkg in txt and re.match(r'(ActivityManager|compat10router|DEBUG|libc|PackageManager)',txt)) or re.match(r'DEBUG|Zygote',txt):
        k=re.sub(r'[0-9a-fx]{3,}|\d+','#',txt)
        if k in seen or re.search(r'#\d+ pc.*libart',txt): continue
        seen.add(k); print(t[6:],p,th,lv,txt[:330]); n+=1
        if n>=top: print('...'); break
