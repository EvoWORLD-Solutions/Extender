# How to build Extender

This is made for ONE firmware. Check yours first:

| What | Must be |
|---|---|
| Phone | Zopo ZP999, MediaTek MT6595M |
| Firmware | stock ALPS KitKat 4.4.2, build KOT49H, `ro.mediatek.version.release` = `ALPS.KK1.MP11.V1.36` |
| Kernel | 3.10.35, 32-bit, binder protocol 7 |
| GPU | PowerVR Rogue Han (G6200, driver say "PowerVR Rogue G6200"), DDK 1.3@3304414 |

Other firmware = other call numbers, other data format, other driver address. It will not work without changing them, see last part.

**Honest note:** all of this was built and used on our own server and phone, step by step over some days. Nobody did this list from zero yet.
If a step is wrong, please tell us.

## 1. What you need
- **Server:** Ubuntu 22.04, 32 GB memory, about 150 GB free disk. Source is 47 GB, build output 23 GB or more. First builds took about 10 minutes each on 16 threads
- **PC:** Windows with Git Bash. Scripts in `tools/` use `cygpath`, on Linux you must change that. Also `adb` and Python 3
- **SSH key** `~/.ssh/id_ed25519` that can log in to server
- **Phone:** root with SuperSU, Xposed, busybox in `/system/xbin/busybox`, TWRP for emergency, about 1 GB free on `/data`
- **Debian chroot** on phone in `/data/local/debian`. Only for small helper programs (step 7), can skip

Read `phone/UNDO.md` before you touch the phone.

All commands below are for Git Bash in the main folder of this repository, if not said other. Do this once per window:

```bash
export MSYS_NO_PATHCONV=1
```

## 2. Prepare server
Copy `vps/server.conf.example` to `vps/server.conf` and write your server in it. Then unlock the key and send the files:

```bash
bash vps/login.sh
bash vps/go.sh "mkdir -p kk" vps/*.sh vps/*.py vps/*.txt vps/trim.xml vps/SurfaceView_kitkat.java patches/*/*.patch \
  phone/compat10.prop phone/ld.config.txt phone/media_codecs.xml phone/media_profiles_V1_0.xml audit/transactions_mtk_kk.tsv tools/kktables.py
bash vps/go.sh "mv transactions_mtk_kk.tsv kktables.py kk/"
```

`vps/setup.sh` install packages, but it also make the disk of OUR server bigger. Open it and delete the two lines with `lvs` and `lvextend`
(and the `LV=` line) before you run it on yours. Then send it again:

```bash
bash vps/go.sh "bash setup.sh" vps/setup.sh
```

## 3. Get Android 10 source
`android-10.0.0_r47`, without projects that we do not need (`vps/removal_list.tsv`). It run in tmux, Ctrl-C stop only the viewing.
Wait for `SYNC_DONE`.

```bash
bash vps/go.sh "bash start_sync.sh"
```

## 4. First check and two patches
`check.sh` put in the first patch (Cortex-A15, 32-bit binder) and let the build system read whole tree. Wait for `CHECK_OK`.
Without 32-bit binder nothing can talk to KitKat kernel.

```bash
bash vps/go.sh "bash start_check.sh"
```

Second patch is for log: Android 10 program write to KitKat log.

```bash
bash vps/go.sh "cd aosp10/system/core && git apply ~/0001-liblog-kitkat-writer.patch && echo PATCH_OK"
```

Then make Java code of Android 10 binder interfaces. Script need it for the call number tables:

```bash
bash vps/go.sh "bash b.sh aidl && bash gen_aidl.sh"
```

Make list of fonts. Log in to server with ssh and run there:

```bash
cd ~/aosp10 && export PATH=~/bin:$PATH && source build/envsetup.sh && lunch aosp_arm-eng
get_build_var PRODUCT_PACKAGES | tr " " "\n" | grep -E "\.(ttf|ttc|otf)$|^(Roboto|Noto|hyph-|AndroidClock|DroidSans|Carrois|ComingSoon|Cutive|Dancing|SourceSans)" | sort -u > ~/fonts.txt
```

## 5. Build
```bash
mkdir -p phone/apps/new phone/apps/old
bash tools/ship.sh build
```

This send our source, put all other changes in Android tree (`vps/translators.sh`) and build everything. Good end = `BUILD_OK` and `SHIP_BUILT`.
You do not patch by hand. Every script reset the files first, so it is safe to run again.

If it say that some text was not found: your source is not r47, or somebody changed a file.

## 6. Pack
SELinux app list come from your phone. WebView is your choice: put newer one as `webview159.apk` in home of server (we use the one of LineageOS,
version 159). Without it the old WebView 74 of r47 stay, and script say `MISSING`.

```bash
adb shell "su -c 'cat /seapp_contexts'" | tr -d '\r' | grep -E '^(isSystemServer|user)=' > phone/seapp_contexts
bash vps/go.sh "bash pack_gl.sh && bash pack_fw.sh" phone/seapp_contexts
bash vps/get.sh gl.tgz phone/gl.tgz
bash vps/get.sh compat10_fw.tgz phone/compat10_fw.tgz
for a in Router Config Hello; do bash vps/get.sh aosp10/out/target/product/generic/system/app/Compat10$a/Compat10$a.apk phone/apps/Compat10$a.apk; done
```

Look at the output: `PACK_OK`, `PACK_FW_OK`. Line with `MISSING` = something is not built (only the WebView one is ok).

## 7. Put it on phone
Everything goes to `/data/compat10`. `/system` is not touched here.

**Driver.** We take a copy of phone's own driver and fix three bugs in the copy. KitKat keep its own file. `patch_gles.py` refuse any other
driver version. Without fix, web pages hang the GPU.

```bash
adb pull /system/vendor/lib/egl/libGLESv2_mtk.so phone/libGLESv2_mtk.so
python tools/patch_gles.py phone/libGLESv2_mtk.so phone/gles2fix.so
```

**Files.** Good end = `INSTALL_GL_OK`, then `INSTALL_FW_OK`:

```bash
for f in gl.tgz gles2fix.so ld.config.txt install_gl.sh compat10_fw.tgz install_fw.sh; do adb push phone/$f /data/local/tmp/$f; done
adb shell "su -c 'mkdir -p /data/compat10; sh /data/local/tmp/install_gl.sh'"
adb shell "su -c 'sh /data/local/tmp/install_fw.sh $(sha1sum phone/compat10_fw.tgz | cut -c1-40)'"
```

**Property tool** (need the Debian chroot). App that read the property area direct will see Android 10 values. Without it apps still start,
but `tools/ship_all.sh` want the file:

```bash
for f in tools/compat10_propgen.c phone/compat10.prop phone/propgen_test.sh; do adb push $f /data/local/tmp/; done
adb shell "su -c 'sh /data/local/tmp/propgen_test.sh'"
adb pull /data/local/tmp/compat10_propgen phone/compat10_propgen
```

**Start scripts.** Good end = `INSTALL_BOOT_OK`:

```bash
adb shell mkdir -p /data/local/tmp/boot_new
for f in enter.sh test_zygote.sh boot.sh keystore.sh media.sh compile.sh install_boot.sh compat10_propgen; do [ -f phone/$f ] && adb push phone/$f /data/local/tmp/boot_new/; done
adb shell "su -c 'sh /data/local/tmp/boot_new/install_boot.sh /data/local/tmp/boot_new'"
```

## 8. Test, one by one
Go to next one only when the one before is ok. Nothing of this start at boot yet, so restart of phone clean everything.

```bash
for f in test_gl.sh test_fw.sh router.sh killapps.sh; do adb push phone/$f /data/local/tmp/$f; done
adb shell "su -c 'sh /data/local/tmp/test_gl.sh load'"
adb shell "su -c 'sh /data/local/tmp/test_gl.sh init'"
adb shell "su -c 'sh /data/local/tmp/test_gl.sh draw'"
adb shell "su -c 'sh /data/local/tmp/test_fw.sh info'"
adb shell "su -c 'sh /data/local/tmp/test_fw.sh show'"
adb shell "su -c 'sh /data/local/tmp/test_zygote.sh start'"
adb shell "su -c 'sh /data/local/tmp/test_zygote.sh hello'"
```

- `test_gl.sh`: driver load, OpenGL start, then draw and check pixels
- `test_fw.sh show`: you must see buttons and text on screen for about 6 seconds
- `test_zygote.sh start`: must say `ZYGOTE_READY`, then `hello` must show a `HELLO_PROCESS` line

## 9. Router and first app
Router is Xposed module that run inside KitKat system process. **Mistake here can stop phone from starting.** Know `phone/UNDO.md` and have TWRP.

```bash
for a in Router Config Hello; do adb install -r phone/apps/Compat10$a.apk; done
adb shell "su -c 'sh /data/local/tmp/router.sh on'"
```

1. Tick "Compat10 router" in Xposed Installer
2. Restart phone
3. Start our zygote again and open the test app:

```bash
adb shell "su -c 'sh /data/local/tmp/test_zygote.sh start'"
adb shell am start -n com.compat10.hello/.MainActivity
```

It must show SDK 29. Now install a newer app with KitKat's normal installer. For split app (`.apkm`, `.apks`, `.xapk`) open the file with Config app.

`router.sh on` must be done before restart. If list `/data/compat10/route.txt` is not there at boot, module does nothing.

## 10. Start at boot (optional)
Only after everything above is ok for some days. This is the only file on `/system`. SuperSU run it at boot. How it protect itself: `phone/BOOT_PLAN.md`.

```bash
adb push phone/install-recovery-2.sh /data/local/tmp/
adb shell "su -c 'mount -o remount,rw /system && cp /data/local/tmp/install-recovery-2.sh /system/etc/ && chmod 755 /system/etc/install-recovery-2.sh; mount -o remount,ro /system'"
```

If `/system/etc/install-recovery-2.sh` is there already, it is from other mod. Do not overwrite it.

## 11. Faster start (optional)
- `tools/build_startread.sh`: helper that read files of app early. Copy result `/data/local/tmp/startread` to `/data/compat10/data/compat10_boot/`
- `tools/build_filecache.sh`: small kernel module, for this one kernel only. Push both `.ko` and `phone/filecache.sh` to `/data/local/tmp`, run
  `filecache.sh dry` first (it only compare). If dry is ok, run `on`. `boot.sh` load it at boot when `filecache.ko` is in `compat10_boot`

## After you change something
| Changed | Run |
|---|---|
| translator, C++ or patch script | `bash tools/ship.sh` (build, send only changed files, start zygote again) |
| start script in `phone/` too | `bash tools/ship_all.sh` |
| router | `bash tools/build_router.sh`, install APK from `phone/apps/new`, restart phone |
| Config app | `bash tools/ship_config.sh` |
| patched driver | copy by hand to `/data/compat10/system/vendor/lib/egl`, zygote stopped. `ship.sh` does not send it |

## If it does not work
- See if server and phone files are ok: `bash tools/ship.sh` end with `SHIP_END`, `build.log` on server say `BUILD_OK` with time of now
- App start and close: `adb logcat`, look for `AndroidRuntime` and `compat10`. KitKat log is short, record it live
- App does something strange: write `compat10.trace=1` in `/data/compat10/system/etc/compat10.prop` and start zygote again. Then log show
  every call that has no translation. It is slow, remove it after
- Drawing is wrong: same with `compat10.glcheck=1`, log show every call that driver refused
- GPU stop: `phone/gpuwatch.sh` save the driver dump, `tools/fwtrace.py` read it

## Other phone?
Not supported, but this is what you must make again:
1. `audit/transactions_mtk_kk.tsv`: `tools/dex_transactions.py` make it from deodexed framework jars of your phone
2. Data formats in `vps/patch_wire.py` and `Kk*.java`: compare with smali of your phone (`tools/kkfmt.py`)
3. Window and buffer code in `src/frameworks_native`: compare with your `libgui.so` and `libui.so`
4. GPU: list in `phone/install_gl.sh`, stand-in libraries in `src/compat10/kkshim` (`tools/checklink.py` tell what is missing). `patch_gles.py` is only for our driver
5. Codecs, camera, sound: `src/frameworks_av`, `phone/media_codecs.xml`
6. Binder protocol: `tools/binderver.c`. Phone with 64-bit binder need no 32-bit switch
7. `src/compat10/filecache`: leave it out
