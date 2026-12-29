# The phone inside: Zopo ZP999 (MT6595M, KitKat 4.4.2)
Read on 2026-12-19, before any code here. "Measured" = read from phone or its files. "Guess" = we think so from other facts. What we learned later is marked "later".

## 1. Short
| Question | Answer |
|---|---|
| Binder | **protocol 7** (32-bit). Measured with `tools/binderver.c`, again with perl |
| Is PowerVR kernel driver in Lenovo X2 source same as ours? | **No.** Same branch (DDK 1.3), other build: phone 3304414, X2 2876724 |
| libgui and libui same as X2? | **Yes for what we need.** Same call numbers, X2 has two more at the end, only for Lenovo |
| Driver need symbols that Android 10 does not have? | **Short list** (part 3). Nothing from libgui or libui |
| Can load kernel module? | **Yes.** No MODVERSIONS, no signature check. Later: `filecache` is loaded at every boot |
| CPU and GPU settings at run time | **many**: hps, hmp, cpufreq, gpufreq, low memory killer (part 5) |
| Something that block the project | **nothing found** |

Lenovo Vibe X2 has same chip and MediaTek branch, and Lenovo published its KitKat source. We used it to read, nothing from it is here.

## 2. Binder
Measured: `/dev/binder` say protocol 7. No hwbinder, no vndbinder.

For Android 10 build it mean:
- libbinder need `BINDER_IPC_32BIT=1` (struct sizes and ioctl numbers are different). Android 10 normal is protocol 8, and it refuse to start with other one.
  Later: patch in `patches/build_make` do this
- KitKat driver has no `BC_TRANSACTION_SG`. Only hwbinder need it, so HAL inside the process is ok
- `BINDER_GET_NODE_DEBUG_INFO` is missing too, only for debug

## 3. GPU
Measured:
- PowerVR Rogue Han (G6200). Driver: `Rogue_DDK_Android_RSCompute 1.3@3304414 (release) mt6595`, core 1.75.2.20
- EGL 1.4, OpenGL ES 3.0. No ES 3.1, no Vulkan
- It has `EGL_ANDROID_native_fence_sync`, `EGL_KHR_image_base`, `EGL_KHR_wait_sync`, `GL_OES_EGL_image`, `GL_OES_EGL_image_external`
- gralloc module API 0.2, HWC 1.3
- No text relocation in driver files. `/dev/pvrsrvkm` and `/dev/pvr_sync` are mode 666

Kernel driver refuse client with other DDK build number (read in X2 source, `srvcore.c`). So always keep phone's kernel driver and phone's driver files together.
Only change the number is not safe, calls can be different.

### What driver files need
All libc and libm symbols are still in r47, old `__sF`, `_ctype_` and `__popcount_tab` too.

| Who need it | Symbol | What we do |
|---|---|---|
| all files | `libui.so`, `libgui.so` by name | **empty libraries**, no symbol is used |
| libsrv_um | `android_atomic_acquire_load` | small stand-in (only inline in Android 10) |
| libsrv_um | `CallStack::update(int,int,int)`, `CallStack(char const*,int,int)` | stand-in that do nothing (debug only) |
| libsrv_um | `atrace_setup`, `atrace_is_ready`, `atrace_marker_fd`, `atrace_enabled_tags` | own copy. `atrace_is_ready` was 4 bytes, now 1 |
| gralloc | `mt_ion_open`, `ion_alloc_mm`, `ion_custom_ioctl`, `ion_share_close`, normal ion calls | phone's own `libion.so` |
| gralloc | `get_backtrace_symbols`, `format_backtrace_line`, `unwind_backtrace` | stand-in that do nothing (libcorkscrew is gone) |
| GLESv1, GLESv2 | 9 `GuiExtAux*` functions (libgui_ext) | own code, it convert video pictures too (`kkshim/guiext.cpp`) |
| WSEGL | `ged_swd_create`, `ged_swd_destroy`, `ged_swd_push_fence` (libged) | stand-in |
| only OpenCL | 29 libstlport symbols | OpenCL is left out |

Driver files are linked `NOW`: every symbol must be found at load, even if nobody call it.

## 4. libgui and libui
From phone's `libgui.so` and `libui.so`:

| Interface | Call numbers | Against X2 |
|---|---|---|
| IGraphicBufferProducer | 1-8 (request, setCount, dequeue, queue, cancel, query, connect, disconnect) | same numbers and arguments |
| ISurfaceComposer | 1-15. 15 = MTK `GET_DISPLAY_INFO_EX`, 13 is not used | same, X2 has 16 and 17 more |
| IDisplayEventConnection | 1-3 | same |
| layer_state_t, GraphicBuffer, QueueBufferInput | - | same field order |

- Symbol names are same too. Phone has some more MTK debug classes (BufferQueueDump, GraphicBufferExtra, DumpTunnel)
- KitKat send GraphicBuffer as `'GBFR'` + 8 ints. Android 10 has newer and bigger format, so we must convert

## 5. Kernel 3.10.35
### Module
- Measured: `init_module` and `finit_module` are there, `modules_disabled` = 0, no `__kcrctab`, no signature check, `kallsyms_lookup_name` is exported.
  Stock firmware has no `.ko` file
- Guess: vermagic is `3.10.35 SMP preempt mod_unload ARMv7 `
- Kernel config compared with X2 by symbols (`tools/kconfig_infer.py`): 6658 options can be tested, 6437 are same, 80 different, 141 not clear. Most of the 80 are false. Real
  ones look like: MTK AEE is on, KSM is off
- Wrong struct layout can crash the phone. So test first with module that only compare

### What Android 10 want and kernel does not have
| Missing | Effect |
|---|---|
| seccomp | zygote filter must be off, browser sandbox is weaker |
| cpusets, freezer, memory cgroup (only `cpu` and `cpuacct`) | libprocessgroup need smaller setup |
| `memfd_create`, `getrandom` | use ashmem and `/dev/urandom` |
| BPF | no effect, KitKat netd do the network |
| PID, network, UTS namespace (only mount) | mount namespace is enough for us |

SELinux is **enforcing** with KitKat rules.

Low memory is 481 MB (`vmalloc=496M`), only 7.8 MB was free when measured, some of it is cache. Later: this kernel put all cached files in low memory, `filecache` fix it.

### Speed settings (values are stock)
| What | Where | Value |
|---|---|---|
| core on and off | `/proc/hps/*` | on. up 80, down 70, base cores `1 0`, limit `4 4`, touch boost 2 cores |
| big.LITTLE | `/sys/kernel/hmp/*` | up 1023, down 0, load period 512 ms |
| CPU clock | governor `interactive` | 403-1690 MHz (A7), 403-2002 MHz (A17) |
| CPU limit | `/proc/cpufreq/*` | at maximum |
| GPU clock | `/proc/gpufreq/*` | changes by load, no limit |
| boost service | `mtk-perfservice` (binder) | running |
| low memory killer | `minfree` | 12288-30720 pages (48-120 MB) |

## 6. Codecs, NFC, board
### Codecs (from config file)
- Decode H.264, HEVC, VP8, VP9, MPEG-4, H.263, VC-1. Encode H.264, HEVC, MPEG-4, H.263
- All go by `libMtkOmxVdec.so` and `libMtkOmxVenc.so`
- Later: VP9 of MediaTek is software and stop after 46 frames, so we use Android 10 one. HEVC encoder does not work

### NFC
- Chip MT6605. System has `android.hardware.nfc` and `android.hardware.nfc.hce`
- MTK has two switches. **Card emulation** is only for secure element in SIM or SD, phone has none, stay off. **Tap & pay** (`nfc_hce_on`) is the real
  HCE switch
- NfcService send card emulation to phone only if: HCE feature is there, `nfc_hce_on` = 1, screen is on, and one AID or more is registered for it
- With Tap & pay on, NFC driver took the routing (log, 2026-12-19). Not tested with real card reader

### Parts
Panel NT35596 (Truly, FHD), touch GT9xx, NFC MT6605, accelerometer and gyro LSM6DS0, compass MMC3416x, light and distance TMD2771, power DA9210 and TPS6128x,
lens motor FM50AF. X2 source has driver for all of them, but not Zopo's own settings. Camera sensor model is not known.
