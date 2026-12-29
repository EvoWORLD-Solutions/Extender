# Android 10 zygote at boot
Work on our phone since 2026-12-21.

## Who start it
- KitKat init run `/system/etc/install-recovery.sh` at every boot. SuperSU made this file: it start `daemonsu`, then run `/system/etc/install-recovery-2.sh`
  if there is one, and wait for it
- `install-recovery-2.sh` is ours, only file on `/system`. It start `boot.sh` in background and return at once. SuperSU is running already at this point
- It run as `u:r:init:s0`, same as daemonsu. SELinux stay enforcing, no new rule

## What happen
1. `boot.sh` wait only for `/storage/sdcard0`, max 2 minutes
2. File `/data/compat10/noboot` is there = stop. Three boots failed = stop. Else counter + 1
3. Load memory fix (`filecache.ko`) if it is there. It has own mark: one bad boot keep it off
4. Start keystore, media service and zygote, same as by hand (`test_zygote.sh start`)
5. After 2 minutes, if our zygote and KitKat system_server live: counter is deleted, `boot.log` say "fine"

Scripts, pid files, `boot.log` and `boot_tries` are in `/data/compat10/data/compat10_boot`. Folder is 0700, app can not read it. `enter.sh` and
`test_zygote.sh` in `/data/local/tmp` only call the ones there.

Times on 2026-12-21, after power on: `boot.sh` 9.8 s, our zygote preload 11.6 to 13.4 s, KitKat zygote 13.3 s, KitKat screen 34.8 s. Without early start
screen was 35.0 s, so KitKat boot is not slower.

## What can go wrong
| Case | What happen | Protection |
|---|---|---|
| `install-recovery-2.sh` is broken or missing | only this one service fail, SuperSU is running | file is very short |
| `boot.sh` hang | nothing, it is in background | |
| our zygote crash | Android 10 apps do not open, KitKat is ok (other process) | log, and off after 3 such boots |
| our zygote live but does not answer | router wait 5 s per app start, many in a row could restart KitKat system | after one failed try, router skip our zygote for 60 s |
| app start before zygote is ready | start fail, Android try again at next event | router never give such app to KitKat, it would crash there |
| memory | about 28 MB more with no Android 10 app open | |
| real boot loop, phone never live 2 minutes | after 3 boots nothing of ours start | automatic |
| anything else | | TWRP: `touch /data/compat10/noboot`, or delete `install-recovery-2.sh`. More in `UNDO.md` |

## Tested on phone
- `noboot` file: nothing started, KitKat normal
- counter on 3: "off after 3 boots that failed" in log, only KitKat zygote was running
- normal boot: ready, "fine" after 2 minutes
