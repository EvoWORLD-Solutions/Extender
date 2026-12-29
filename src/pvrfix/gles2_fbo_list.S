@ fix for use after free in libGLESv2_mtk.so (Rogue DDK 1.3@3304414), see tools/patch_gles.py
@ DestroyFBORenderSurface (0x21594) call this instead of FlushRenderSurface (0x214EC)
@ r0 = context, r1 = render surface, r2 = flags. caller keep context in r5, surface in r4
    .syntax unified
    .arch armv7-a
    .text
@ section is whole driver file from address 0, so assembler calculate the branches
    .arm
    .org 0x5fa8
    .type LockMutex, %function
LockMutex: nop
    .org 0x5fb4
    .type UnlockMutex, %function
UnlockMutex: nop
    .org 0x6050
    .type Free, %function
Free: nop
    .thumb
    .org 0x214ec
    .thumb_func
FlushRenderSurface: nop
    .org 0x215a4
    bl    fix                    @ the replaced call
    .org 0x28af4
    .thumb_func
GetContext: nop
    .org 0x30724
    bl    queuedWaits            @ instead of movw r3, #0x3394; ldr r3, [r6, r3]
    nop
    .org 0x88fa0
    .thumb_func
fix:
    push  {r6, r7, r8, lr}
    bl    FlushRenderSurface
    movw  r6, #0x3318            @ context -> shared data
    ldr   r6, [r5, r6]
    ldr.w r0, [r6, #0x184]
    blx   LockMutex
    add.w r7, r6, #0x17c         @ list of surfaces that read a texture
    bl    purge
    add.w r7, r6, #0x180         @ list of surfaces drawn into a texture
    bl    purge
    ldr.w r0, [r6, #0x184]
    blx   UnlockMutex
    pop   {r6, r7, r8, pc}
    .thumb_func
purge:                           @ r7 = address of link, r4 = surface to remove
    push  {r3, lr}
1:  ldr   r0, [r7]
    cbz   r0, 3f
    ldr   r1, [r0]
    cmp   r1, r4
    beq   2f
    add.w r7, r0, #16
    b     1b
2:  ldr   r1, [r0, #16]
    str   r1, [r7]
    blx   Free
    b     1b
3:  pop   {r3, pc}

@ second part: how many waits eglWaitSync queued for next submit. our libEGL find it by marker (0x88ff0) and keep
@ the number low. driver copy the queue without check into table of 32, other entries are there too
    .org 0x88ff0
    .ascii "KKW1"
    .thumb_func
pendingWaits:
    push  {r3, lr}
    bl    GetContext
    cbz   r0, 4f
    movw  r3, #0x3394
    ldr   r0, [r0, r3]
4:  pop   {r3, pc}

@ third part: DoKickTA (0x30054) copy the queued eglWaitSync waits to list of the surface it submit, also when it is only
@ partial submit (geometry, no 3D). waits stay queued then, next full submit take them, maybe for other surface
@ after that sync object can be freed, but list of first surface still has it. full submits of one context run in order,
@ so partial one does not need the waits. r6 = context, sp+0x38 = submit flags (bit 0: full), return count in r3
    .org 0x89004
    .thumb_func
queuedWaits:
    ldr   r3, [sp, #0x38]
    lsls  r3, r3, #31
    beq   5f
    movw  r3, #0x3394
    ldr   r3, [r6, r3]
    bx    lr
5:  movs  r3, #0
    bx    lr
