// KitKat libgui_ext for PowerVR driver. MediaTek decoder picture is tiled format, GPU can not read it
// driver ask here for YV12 copy, MDP hardware make it through phone's libdpframework.so
// same as phone's libgui_ext.so (GuiExtAux*), but no pool shared with SurfaceFlinger
#define LOG_TAG "kkguiext"
#include <dlfcn.h>
#include <errno.h>
#include <hardware/gralloc.h>
#include <log/log.h>
#include <pthread.h>
#include <stdarg.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/system_properties.h>
#include <time.h>

namespace {

constexpr int kYv12 = 0x32315659;
constexpr int kPrivate = 0x103;  // "ask the buffer": real format is in its status word
enum { Q_ION_FD = 1, Q_WIDTH = 10, Q_HEIGHT = 11, Q_STRIDE = 12, Q_FORMAT = 15, Q_USAGE = 16, Q_INFO = 100 };
constexpr int kStatus = 9;  // word in info record
constexpr uint32_t kRangeMask = 0xE0000000, kRange601Full = 0x40000000, kRange709 = 0x60000000, kRange601 = 0x20000000;

struct Base { int magic; int version; void* reserved[4]; void (*incRef)(Base*); void (*decRef)(Base*); };
struct Buffer {  // KitKat's ANativeWindowBuffer
    Base common;
    int width, height, stride, format, usage;
    void* reserved[2];
    buffer_handle_t handle;
    void* reservedProc[7];
    void* picture;  // picture number, our Surface::queueBuffer write it. 0 = not known
    // our own part
    int32_t refs;
};
static_assert(offsetof(Buffer, handle) == 60 && offsetof(Buffer, refs) == 96, "KitKat's ANativeWindowBuffer");
constexpr int kMagic = '_' << 24 | 'b' << 16 | 'f' << 8 | 'r';

struct Extra {  // gralloc device "extra"
    uint8_t head[88];
    int (*query)(Extra*, buffer_handle_t, int, void*);
    int (*perform)(Extra*, buffer_handle_t, int, void*);
};

struct Blit {  // DpBlitStream in libdpframework.so
    void* (*construct)(void*);
    void* (*destruct)(void*);
    int (*setSrcBuffer)(void*, int fd, uint32_t* sizes, uint32_t planes);
    int (*setSrcConfig)(void*, int w, int h, int color, int interlace, int* rect);
    int (*setSrcConfigPitch)(void*, int w, int h, int yPitch, int uvPitch, int color, int profile, int interlace,
            int* rect, int secure, bool flush);
    int (*setDstBuffer)(void*, int fd, uint32_t* sizes, uint32_t planes);
    int (*setDstConfigPitch)(void*, int w, int h, int yPitch, int uvPitch, int color, int profile, int interlace,
            int* rect, int secure, bool flush);
    int (*setUser)(void*, uint32_t);
    int (*invalidate)(void*);
};

struct Globals { bool ok; alloc_device_t* alloc; Extra* extra; Blit blit; };
Globals g;
pthread_once_t gOnce = PTHREAD_ONCE_INIT;

void load() {
    const hw_module_t* module = nullptr;
    if (hw_get_module(GRALLOC_HARDWARE_MODULE_ID, &module) != 0) { ALOGE("no gralloc"); return; }
    if (module->methods->open(module, "extra", reinterpret_cast<hw_device_t**>(&g.extra)) != 0 || g.extra == nullptr ||
            module->methods->open(module, GRALLOC_HARDWARE_GPU0, reinterpret_cast<hw_device_t**>(&g.alloc)) != 0) {
        ALOGE("gralloc has no 'extra' or 'gpu0' device");
        return;
    }
    void* lib = dlopen("libdpframework.so", RTLD_NOW);
    if (lib == nullptr) { ALOGE("%s", dlerror()); return; }
    struct { void* target; const char* name; } symbols[] = {
        {&g.blit.construct, "_ZN12DpBlitStreamC1Ev"},
        {&g.blit.destruct, "_ZN12DpBlitStreamD1Ev"},
        {&g.blit.setSrcBuffer, "_ZN12DpBlitStream12setSrcBufferEiPjj"},
        {&g.blit.setSrcConfig, "_ZN12DpBlitStream12setSrcConfigEii13DP_COLOR_ENUM17DpInterlaceFormatP6DpRect"},
        {&g.blit.setSrcConfigPitch, "_ZN12DpBlitStream12setSrcConfigEiiii13DP_COLOR_ENUM15DP_PROFILE_ENUM17DpInterlaceFormatP6DpRect8DpSecureb"},
        {&g.blit.setDstBuffer, "_ZN12DpBlitStream12setDstBufferEiPjj"},
        {&g.blit.setDstConfigPitch, "_ZN12DpBlitStream12setDstConfigEiiii13DP_COLOR_ENUM15DP_PROFILE_ENUM17DpInterlaceFormatP6DpRect8DpSecureb"},
        {&g.blit.setUser, "_ZN12DpBlitStream7setUserEj"},
        {&g.blit.invalidate, "_ZN12DpBlitStream10invalidateEv"},
    };
    for (auto& s : symbols) {
        void* p = dlsym(lib, s.name);
        if (p == nullptr) { ALOGE("missing %s", s.name); return; }
        memcpy(s.target, &p, sizeof(p));
    }
    g.ok = true;
    ALOGI("picture converter loaded");
}
bool ready() { pthread_once(&gOnce, load); return g.ok; }

int query(buffer_handle_t h, int what) {
    int32_t value[12] = {};
    return g.extra->query(g.extra, h, what, value) == 0 ? value[0] : -1;
}
uint32_t status(buffer_handle_t h) {
    uint32_t info[12] = {};
    return g.extra->query(g.extra, h, Q_INFO, info) == 0 ? info[kStatus] : 0;
}

void bufferRef(Base* b) { __atomic_add_fetch(&reinterpret_cast<Buffer*>(b)->refs, 1, __ATOMIC_RELAXED); }
void bufferUnref(Base* base) {
    Buffer* b = reinterpret_cast<Buffer*>(base);
    if (__atomic_sub_fetch(&b->refs, 1, __ATOMIC_ACQ_REL) != 0) return;
    if (b->handle != nullptr) g.alloc->free(g.alloc, b->handle);
    free(b);
}
Buffer* makeBuffer(int width, int height) {
    Buffer* b = static_cast<Buffer*>(calloc(1, sizeof(Buffer)));
    if (b == nullptr) return nullptr;
    b->common = {kMagic, 96, {}, bufferRef, bufferUnref};
    b->refs = 1;
    b->width = width;
    b->height = height;
    b->format = kYv12;
    b->usage = GRALLOC_USAGE_HW_TEXTURE;
    const int err = g.alloc->alloc(g.alloc, width, height, kYv12, b->usage, &b->handle, &b->stride);
    if (err != 0) {
        ALOGE("no memory for a %dx%d picture: %d", width, height, err);
        free(b);
        return nullptr;
    }
    return b;
}

struct Slot { Buffer* buffer; const void* source; void* picture; bool held; };
struct Queue {
    pthread_mutex_t lock;
    int count, next;
    Slot slots[8];
    uint64_t stream[64];  // DpBlitStream: 0xB0 bytes on KitKat
};

}  // namespace

extern "C" {

int gralloc_extra_query(buffer_handle_t h, int what, void* out) {
    return ready() ? g.extra->query(g.extra, h, what, out) : -ENOSYS;
}
int gralloc_extra_perform(buffer_handle_t h, int what, void* in) {
    return ready() ? g.extra->perform(g.extra, h, what, in) : -ENOSYS;
}
int gralloc_extra_sf_set_status(uint32_t* info, uint32_t mask, uint32_t value) {
    info[kStatus] = (info[kStatus] & ~mask) | (value & mask);
    return 0;
}

int GuiExtAuxIsSupportFormat(Buffer* b) {
    if (b == nullptr || b->common.magic != kMagic || b->handle == nullptr || !ready()) return 0;
    const int format = query(b->handle, Q_FORMAT);
    return (format >= 0x100 && format <= 0x103) || format == 0x108;
}

Queue* GuiExtAuxCreateBufferQueue(int, int, int format, int count) {
    if (!ready() || format != kYv12) return nullptr;
    Queue* q = static_cast<Queue*>(calloc(1, sizeof(Queue)));
    if (q == nullptr) return nullptr;
    pthread_mutex_init(&q->lock, nullptr);
    q->count = count < 2 ? 2 : count > 8 ? 8 : count;
    g.blit.construct(q->stream);
    return q;
}

void GuiExtAuxDestroyBufferQueue(Queue* q) {
    if (q == nullptr) return;
    g.blit.destruct(q->stream);
    for (Slot& s : q->slots) if (s.buffer != nullptr) bufferUnref(&s.buffer->common);
    pthread_mutex_destroy(&q->lock);
    free(q);
}

int GuiExtAuxSetName(Queue*, const char*) { return 0; }

// new picture, choose next copy
int GuiExtAuxKickConversion(Queue* q, Buffer* source) {
    const int width = query(source->handle, Q_WIDTH), height = query(source->handle, Q_HEIGHT);
    pthread_mutex_lock(&q->lock);
    for (int i = 0; i < q->count && q->slots[q->next].held; i++) q->next = (q->next + 1) % q->count;
    Slot& s = q->slots[q->next];
    if (s.buffer == nullptr || s.buffer->width != width || s.buffer->height != height) {
        if (s.buffer != nullptr) bufferUnref(&s.buffer->common);
        s.buffer = width > 0 && height > 0 ? makeBuffer(width, height) : nullptr;
    }
    s.source = nullptr;
    pthread_mutex_unlock(&q->lock);
    return 0;
}

int GuiExtAuxAcquireBuffer(Queue* q, int* slot, int* fence) {
    pthread_mutex_lock(&q->lock);
    *slot = q->next;
    *fence = -1;
    q->slots[q->next].held = true;
    q->next = (q->next + 1) % q->count;
    pthread_mutex_unlock(&q->lock);
    return 0;
}

Buffer* GuiExtAuxRequestBuffer(Queue* q, int slot) {
    return slot >= 0 && slot < q->count ? q->slots[slot].buffer : nullptr;
}

int GuiExtAuxReleaseBuffer(Queue* q, int slot, int) {
    if (slot < 0 || slot >= q->count) return -EINVAL;
    pthread_mutex_lock(&q->lock);
    q->slots[slot].held = false;
    pthread_mutex_unlock(&q->lock);
    return 0;
}

// called before draw. convert only once for each picture. Chromium keep one texture per decoder buffer and draw again
// only when buffer has new content, so buffer alone does not say if picture is new
int GuiExtAuxDoConversionIfNeed(Queue* q, Buffer* target, Buffer* source) {
    pthread_mutex_lock(&q->lock);
    Slot* slot = nullptr;
    for (int i = 0; i < q->count; i++) if (q->slots[i].buffer == target) slot = &q->slots[i];
    if (slot == nullptr || (slot->source == source && source->picture != nullptr && slot->picture == source->picture)) {
        pthread_mutex_unlock(&q->lock);
        return 0;
    }
    slot->source = source;
    slot->picture = source->picture;

    const buffer_handle_t h = source->handle, out = target->handle;
    const int fd = query(h, Q_ION_FD), width = query(h, Q_WIDTH), height = query(h, Q_HEIGHT);
    const int format = query(h, Q_FORMAT), stride = query(h, Q_STRIDE);
    const uint32_t bits = status(h);
    int kind = format;
    if (format == kPrivate) {
        switch (bits & 0x70) {
            case 0x00: kind = kYv12; break;
            case 0x10: kind = 0x101; break;
            case 0x20: kind = 0x102; break;
            case 0x30: kind = 0x14; break;
            default: kind = 0; break;
        }
    }
    int w = width, hh = height, yPitch = stride, uvPitch = 0, color = 0;
    uint32_t sizes[3] = {}, planes = 0;
    switch (kind) {
        case kYv12: case 0x100:  // three planes, YV12 or I420
            uvPitch = ((stride >> 1) + 15) & ~15;
            sizes[0] = height * stride;
            sizes[1] = sizes[2] = (uvPitch * height) >> 1;
            planes = 3;
            color = kind == 0x100 ? 51644488 : 51644520;
            break;
        case 0x101: case 0x102:  // NV12 in 16x32 block. 0x102 = one field after other
            w = (width + 15) & ~15;
            hh = (height + 31) & ~31;
            yPitch = 32 * w;
            uvPitch = yPitch / 2;
            sizes[0] = w * hh;
            sizes[1] = sizes[0] / 2;
            planes = 2;
            color = kind == 0x101 ? 173342796 : 441778252;
            break;
        case 0x108: {  // compressed block
            const int c = bits & 0xC, aw = c == 4 ? 16 : c == 8 ? 32 : 64, ah = c == 4 || c == 8 ? 32 : 64;
            w = (width + aw - 1) & -aw;
            hh = (height + ah - 1) & -ah;
            sizes[0] = sizes[1] = (w * hh + 511) & ~511;
            planes = 2;
            color = 710213708;
            break;
        }
        case 0x14:  // YUYV
            yPitch = 2 * width;
            sizes[0] = 2 * width * height;
            planes = 1;
            color = 17829957;
            break;
    }
    const int outFd = query(out, Q_ION_FD), outW = query(out, Q_WIDTH) & ~1, outH = query(out, Q_HEIGHT);
    const int outStride = query(out, Q_STRIDE);
    static int logged;
    if (logged < 6) {
        logged++;
        ALOGI("%dx%d format %#x status %#x stride %d -> YV12 stride %d", width, height, format, bits, stride, outStride);
    }
    int err = -1;
    if (planes != 0 && fd >= 0 && outFd >= 0 && width > 0 && height > 0) {
        void* s = q->stream;
        if (*reinterpret_cast<int*>(static_cast<uint8_t*>(s) + 136) != 1) {  // same as libgui_ext: set 1, changed
            *reinterpret_cast<int*>(static_cast<uint8_t*>(s) + 136) = 1;
            static_cast<uint8_t*>(s)[120] = 1;
        }
        const uint32_t range = bits & kRangeMask;
        const int profile = range == kRange601Full ? 2 : range == kRange709 ? 1 : 0;
        int rect[6] = {0, 0, 0, 0, width, height};
        g.blit.setSrcBuffer(s, fd, sizes, planes);
        if (kind == 0x108) g.blit.setSrcConfig(s, w, hh, color, 0, rect);
        else g.blit.setSrcConfigPitch(s, w, hh, yPitch, uvPitch, color, profile, 0, rect, 0, true);

        const int outUv = (outStride / 2 + 15) & ~15;
        uint32_t outSizes[3] = {static_cast<uint32_t>(outH * outStride), static_cast<uint32_t>(outH / 2 * outUv),
                static_cast<uint32_t>(outH / 2 * outUv)};
        int outRect[6] = {0, 0, 0, 0, outW, outH & ~1};
        g.blit.setDstBuffer(s, outFd, outSizes, 3);
        uint32_t info[12] = {};
        g.extra->query(g.extra, out, Q_INFO, info);
        gralloc_extra_sf_set_status(info, kRangeMask, range == kRange601Full || range == kRange709 ? range : kRange601);
        g.extra->perform(g.extra, out, Q_INFO, info);
        g.blit.setDstConfigPitch(s, outW, outH & ~1, outStride, outUv, 51644520, profile, 0, outRect, 0, false);
        g.blit.setUser(s, 1);
        err = g.blit.invalidate(s);
    }
    static int failures;
    if (err != 0 && failures++ < 10) ALOGE("conversion failed: %d (fd %d -> %d, format %#x, status %#x)", err, fd, outFd, format, bits);
    pthread_mutex_unlock(&q->lock);
    return err == 0 ? 0 : -1;
}

// other things that libdpframework.so and libpq_prot.so import
struct XlogRecord { const char* tag; const char* format; int priority; };
int __xlog_buf_printf(int, const XlogRecord* r, ...) {
    if (r == nullptr || r->priority < ANDROID_LOG_WARN) return 0;
    va_list args;
    va_start(args, r);
    const int n = __android_log_vprint(r->priority, r->tag, r->format, args);
    va_end(args);
    return n;
}
int property_get(const char* key, char* value, const char* fallback) {
    int n = __system_property_get(key, value);
    if (n <= 0 && fallback != nullptr) { strlcpy(value, fallback, PROP_VALUE_MAX); n = strlen(value); }
    return n;
}
int property_set(const char*, const char*) { return -1; }
// encoder and old memory function. only for recording, that is done in KitKat media server
#define UNUSED_CALL(name, result) intptr_t name() { ALOGW(#name " called"); return result; }
UNUSED_CALL(eVEncDrvCreate, 1)
UNUSED_CALL(eVEncDrvDeInit, 1)
UNUSED_CALL(eVEncDrvInit, 1)
UNUSED_CALL(eVEncDrvQueryCapability, 1)
UNUSED_CALL(eVEncDrvRelease, 1)
UNUSED_CALL(eVEncDrvSetParam, 1)
UNUSED_CALL(pmem_alloc_sync, 0)
UNUSED_CALL(pmem_free, 0)
UNUSED_CALL(pmem_get_phys, 0)

}  // extern "C"
