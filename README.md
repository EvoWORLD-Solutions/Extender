# Extender: Android 10 apps on KitKat phone

Run Android 10 apps on phone that stay on its stock Android 4.4.2. Android 10 runtime and framework are in own folder (`/data/compat10`).
Second zygote start the apps there, and calls between them and KitKat system are translated.

In code the name is `compat10` (folders, packages, services, logs). It is same project, only older name.

Nothing is flashed. KitKat keep its kernel, drivers, launcher and system apps.

**Tailored for one firmware:** stock ALPS 4.4.2 (KOT49H) with kernel 3.10.35, for MediaTek MT6595M with PowerVR Rogue Han (G6200). Phone is
Zopo ZP999, rooted, with Xposed. Call numbers, data formats and driver addresses are from this firmware. On other phone it will not work without
changing them.

**How to build: [docs/BUILD.md](docs/BUILD.md)**

## What works
Seen on phone in December 2026, mostly short tests:
- Install newer apps with KitKat's own installer, split app too (`.apkm`, `.apks`)
- Graphics on GPU. 58.9 fps in widget test, screen is 59.44 Hz
- Hardware video: decode H.264 and HEVC, encode H.264
- Sound, microphone, both cameras (old camera API), sensors, notifications, push messages
- Bluetooth (classic profiles), read NFC card, software keystore, Widevine L3
- WebView 159, Kiwi Browser, WhatsApp, Instagram, Facebook Lite, TikTok, Discord, YouTube

## What does not work
- Bluetooth LE, picture in picture, Vulkan, OpenGL ES 3.1
- Hardware keys: phone has none. Keystore say "software", and Play Integrity fail
- Browser sandbox: KitKat kernel has no seccomp, so app is less isolated than on real Android 10
- Security patches: Android 10 side is from 2019-09-05

## What is where
| Folder | What it is |
|---|---|
| `src/frameworks_base` | Java translators (`Kk*.java`): activity, window, package, notification, account, network, Bluetooth, NFC... |
| `src/frameworks_native` | C++: window buffer, graphics memory, SurfaceFlinger client, sensors |
| `src/frameworks_av` | C++: codecs, DRM, camera |
| `src/compat10/router` | Xposed module in KitKat: send app start to our zygote, installer, split apps, splash screen |
| `src/compat10/config` | "Config" app: settings of each Android 10 app (permissions, background, root) |
| `src/compat10/zygote`, `kkshim` | start of second zygote, and stand-in libraries for KitKat GPU driver |
| `src/compat10/startread`, `filecache` | faster app start: file read helper and small kernel module |
| `src/compat10/hello`, `tests`, `*test` | test app and test programs |
| `vps/patch_*.py` | our changes to Android 10 own files. `grep "compat10:"` find them in patched tree |
| `phone/`, `tools/`, `vps/` | scripts for phone, PC and build server |
| `docs/AUDIT.md` | how the firmware of this phone look inside |

## Root and Google services
- Config app has root switch for each app. "Clean" (default) hide root, Xposed and debugging from this app, and say bootloader is locked. "su allowed"
  give it `su` of SuperSU. It does not pass hardware attestation
- Google services are the ones of KitKat. Router open Google sign-in page in a form that old KitKat WebView can still use. Number check
  ("tap 75 on your other phone") did not work at last try

## Before you try
- Read `phone/UNDO.md` and `phone/BOOT_PLAN.md` first. Router run inside KitKat system process, mistake there can stop phone from starting. Have TWRP ready
- `filecache` change two instructions of one exact kernel in memory. It check them first and refuse any other kernel
- You use it at your own risk
- Some comments name result files or notes that are not in this repository

## Credits
- **EvoWORLD.RO**: author of this project
- **kfh83**: first concept, Android 10 apps beside KitKat system. No code here is from kfh83

## Licence
Apache 2.0, only `src/compat10/filecache` is GPL-2.0. See `NOTICE`.
