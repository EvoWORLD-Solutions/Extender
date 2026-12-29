#!/usr/bin/env python3
"""patch a copy of phone's libGLESv2_mtk.so (Rogue DDK 1.3@3304414) for Android 10 tree. KitKat file is not changed

1. overflow (proven on phone: endless loop in PVRSRVLockMutex or crash in RGXKickTA on every web page). eglWaitSync queue 2
   entries (context+0x3398, count +0x3394, up to 31) until next submit. DoKickTA (0x30054) copy them without check into
   table of 32 at context+2172. up to 7 own entries and 2 for each shared texture go there too. what does not fit goes over
   render context and render target pointers right behind it. added pendingWaits() so our libEGL keep queue short
   (vps/patch_native.py, kkWaitDone)
2. use after free (found by reading, not seen happening). glBindFramebuffer (0x223CC) can submit work of old framebuffer and
   then still list its surface (shared+0x180). DestroyFBORenderSurface (0x21594) take only surface with unsubmitted work off the
   lists. added code always do it
3. GPU firmware stop (seen in results/freeze1..3: "UFO update [0] = 1"). DoKickTA copy queued waits into list of surface on
   partial submit too, and that copy can live longer than sync object. now only full submit take them. second half of fix:
   vps/patch_native.py, kkDeleteLater
code: src/pvrfix/gles2_fbo_list.S

usage: patch_gles.py <original> <output>"""
import hashlib, struct, sys
ORIG = '1e2a72fb6486c1dedd4f762aaa3bf90ac6de7415'
CAVE = 0x88fa0  # end of code segment, file has unused bytes from here to 0x896fc
FIX = bytes.fromhex('2de9c04198f7a2fa43f21836ae59d6f884017cf7faef06f5be7700f00af806f5c07700f006f8d6f884017cf7f4efbde8c08108b5386850b10168a14202d000f11007f7e7016939607df732e8f2e708bd4b4b573108b59ff77dfd10b143f29433c05808bd0e9bdb0703d043f29433f35870470023704700bf')
d = bytearray(open(sys.argv[1], 'rb').read())
if hashlib.sha1(d).hexdigest() != ORIG: sys.exit('not the known driver file, nothing written')
seg = struct.unpack_from('<I', d, 28)[0] + 32 * 2
assert struct.unpack_from('<6I', d, seg) == (1, 0, 0, 0, CAVE, CAVE) and not any(d[CAVE:CAVE + len(FIX)])
assert d[0x215a4:0x215a8] == bytes.fromhex('fff7a2ff')  # bl 0x214ec
d[0x215a4:0x215a8] = bytes.fromhex('67f0fcfc')  # bl 0x88fa0
assert d[0x30724:0x3072a] == bytes.fromhex('43f29433f358')  # movw r3, #0x3394; ldr r3, [r6, r3]
d[0x30724:0x3072a] = bytes.fromhex('58f06efc00bf')  # bl 0x89004; nop
d[CAVE:CAVE + len(FIX)] = FIX
struct.pack_into('<2I', d, seg + 16, CAVE + len(FIX), CAVE + len(FIX))
open(sys.argv[2], 'wb').write(d)
print('patched', hashlib.sha1(d).hexdigest())
