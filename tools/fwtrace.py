"""fwtrace.py <debug_dump.txt>: decode PowerVR firmware trace, oldest event first
event number from rgx_fwif_sf.h (android.googlesource.com kernel/x86_64 606832966f45), argument count fit phone's driver"""
import re, sys
G = ['NULL','MAIN','CLEAN','CSW','PM','RTD','SPM','MTS','BIF','DATA','POW','HWR','HWP']
N = {}
for l in '''MAIN 1 Kick 3D ctx %x @%d RTD %x partial %d resume %d prio %d
MAIN 2 3D finished state0 %d state1 %d
MAIN 3 Kick 3D-TQ ctx %x @%d resume %d prio %d
MAIN 4 3D-TQ finished
MAIN 7 Kick TA ctx %x @%d RTD %x first %d last %d resume %d prio %d
MAIN 8 TA finished
MAIN 9 Restart TA after partial render
MAIN 10 Resume TA without partial render
MAIN 11 OUT OF MEMORY ctx %x HWRTData %x
MAIN 12 Kick TLA ctx %x @%d prio %d
MAIN 13 TLA finished
MAIN 14 cCCB woff %d DM %d ctx %x
MAIN 16 UFO checks ctx %x @%d
MAIN 17 UFO check [%x] is %x requires %x
MAIN 18 UFO checks ok
MAIN 19 UFO PR-check [%x] is %x requires >= %x
MAIN 20 UFO SPM PR-checks ctx %x
MAIN 21 UFO SPM special PR-check [%x] is %x requires >=, [%x] requires %x
MAIN 22 UFO updates ctx %x @%d
MAIN 23 UFO update [%x] = %x
MAIN 24 ASSERT line %d
MAIN 25 HWR lockup DM%d ctx %x
MAIN 63 UFO CHECKS FAILED
PM 1 ALIST%d SP %d MLIST%d SP %d vce %x%08x te %x%08x alist %x%08x
PM 2 isTA %d finished %d hw %d RTD %x mem %x FLdiff g %d l %d m %d
PM 3 3D bases U %x%08x sp %d %d %d F %x%08x sp %d %d %d M %x%08x sp %d %d
PM 4 TA bases U %x%08x sp %d %d %d F %x%08x sp %d %d %d M %x%08x sp %d %d
PM 5 Freelist grow done %x +%x total %x addr %x%08x
PM 6 Freelist grow DENIED %x
RTD 1 3D RTD %x finished hw %d
RTD 2 3D RTD %x ready hw %d
RTD 3 PB_BASE %x diff l %d g %d m %d
RTD 7 VHEAP store
RTD 8 RTD %x match hw %d, no load/store
RTD 9 RTD %x null hw %d, load
RTD 10 RTD %x 3D finished (%x) hw %d load+store
RTD 11 RTD %x TA finished (%x) hw %d load+store
RTD 12 load SP (1:3D) %d ctx %d MLIST %x ALIST %x%08x
RTD 14 TA RTD %x finished hw %d
RTD 15 TA RTD %x loaded hw %d
RTD 16 Store FL %x type %d DM%d total %d max %d grow %d addr %x%08x top %x%08x alloc %d mmu %d
RTD 17 Load FL %x type %d DM%d total %d max %d grow %d addr %x%08x top %x%08x alloc %d mmu %d
RTD 18 FREELIST RESET %x
SPM 1 force Z-load for partial render
SPM 2 force Z-store for partial render
SPM 3 3D memfree local FL %x
SPM 4 3D memfree MMU FL %x
SPM 5 3D memfree global FL %x
SPM 6 OOM PR check [%x] is %x requires %x, hw fence [%x] is %x requires %x
SPM 7 OOM TA_cmd %x U-FL %x N-FL %x
SPM 8 OOM TA_cmd %x OOM-MMU %d U-FL %x N-FL %x MMU-FL %x
SPM 9 partial render avoided
SPM 10 partial render discarded
SPM 11 partial render finished
SPM 21 no deferred ZS buffer provided
SPM 22 ZS buffer populated %x
SPM 23 no need to populate ZS buffer %x
SPM 24 ZS buffer unpopulated %x
SPM 25 no need to unpopulate ZS buffer %x
SPM 26 ask host to back ZS buffer %x
SPM 27 ask host to unback ZS buffer %x
SPM 28 ZS back request already pending %x
SPM 30 PARTIAL RENDER WAITS FOR Z BUFFER %x
SPM 31 PARTIAL RENDER WAITS FOR S BUFFER %x
SPM 32 state none
SPM 33 state PR blocked
SPM 34 state wait for grow
SPM 35 state wait for HW
SPM 36 state PR running
SPM 37 state PR avoided
SPM 38 state PR executed
HWR 17 FL snapshot RTD %x local %x: %d global %x: %d
HWR 18 FL check RTD %x discard %d local %x: s%d c%d global %x: s%d c%d'''.split('\n'):
    g, k, f = l.split(' ', 2); N[g, int(k)] = f
W = {}; ptr = 0
for l in open(sys.argv[1], errors='replace'):
    if 'trace END' in l: break
    m = re.match(r'FWT\[traceptr\]: (\w+)', l)
    if m: ptr = int(m[1], 16); continue
    m = re.match(r'FWT\[(\w+)\]: (.*)', l)
    if m:
        for j, x in enumerate(m[2].split()): W[int(m[1], 16) // 4 + j] = int(x, 16)
n = max(W) + 1; w = [W.get(i, 0) for i in range(n)]; buf = w[ptr:] + w[:ptr]
print('# %d words, pointer %#x' % (n, ptr))
ok = lambda i: i + 1 < n and buf[i] >> 28 == 7 and (buf[i] >> 12 & 15) < 13 and (buf[i] >> 16 & 0xfff) <= 14 and buf[i + 1] < 0x100
i = 0
while i < n and not ok(i): i += 1
while i < n:
    if not ok(i):
        print('   ?? %08x' % buf[i]); i += 1; continue
    x = buf[i]; c = x >> 16 & 0xfff; a = buf[i + 3:i + 3 + c]
    if len(a) < c: break
    g, k = G[x >> 12 & 15], x & 0xfff; f = N.get((g, k))
    try: s = f % tuple(a)
    except TypeError: s = '#%d ' % k + ' '.join('%x' % y for y in a)
    print('%10d %-5s %s' % (buf[i + 1] << 32 | buf[i + 2], g, s)); i += 3 + c
