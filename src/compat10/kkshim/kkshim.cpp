// symbols that KitKat PowerVR files (MT6595, DDK 1.3@3304414) import, but Android 10 does not have any more,
// or has with other size or layout. nothing here run per frame, only android_atomic_acquire_load
#define LOG_TAG "kkshim"
#include <errno.h>
#include <log/log.h>
#include <stddef.h>
#include <stdint.h>
#include <stdlib.h>
#include <unistd.h>

extern "C" {

// libcutils
int32_t android_atomic_acquire_load(volatile const int32_t* addr) {
    return __atomic_load_n(addr, __ATOMIC_ACQUIRE);
}

// KitKat type (atrace_is_ready is 4 bytes there). "ready" but no tags = tracing is off
volatile int32_t atrace_is_ready = 1;
int atrace_marker_fd = -1;
uint64_t atrace_enabled_tags = 0;
void atrace_setup() {}

struct kk_native_handle { int version; int numFds; int numInts; int data[0]; };

kk_native_handle* native_handle_create(int numFds, int numInts) {
    if (numFds < 0 || numInts < 0 || numFds > 1024 || numInts > 1024) return nullptr;
    auto* h = static_cast<kk_native_handle*>(malloc(sizeof(kk_native_handle) + sizeof(int) * (numFds + numInts)));
    if (h != nullptr) { h->version = sizeof(kk_native_handle); h->numFds = numFds; h->numInts = numInts; }
    return h;
}
int native_handle_delete(kk_native_handle* h) {
    if (h == nullptr) return 0;
    if (h->version != static_cast<int>(sizeof(kk_native_handle))) return -EINVAL;
    free(h);
    return 0;
}
int native_handle_close(const kk_native_handle* h) {
    if (h == nullptr) return 0;
    if (h->version != static_cast<int>(sizeof(kk_native_handle))) return -EINVAL;
    for (int i = 0; i < h->numFds; i++) close(h->data[i]);
    return 0;
}

// libutils: CallStack and String8, only debug output. driver own the object (KitKat size), do not
// touch it. ARM constructor and destructor return "this"
void* _ZN7android9CallStackC1Ev(void* self) { return self; }
void* _ZN7android9CallStackC1EPKcii(void* self, const char*, int, int) { return self; }
void* _ZN7android9CallStackD1Ev(void* self) { return self; }
void _ZN7android9CallStack6updateEiii(void*, int, int, int) {}
// return String8 (one char pointer) by hidden first argument
void _ZNK7android9CallStack8toStringEPKc(const char** result, const void*, const char*) { *result = ""; }
void* _ZN7android7String8D1Ev(void* self) { return self; }

// libcorkscrew: only leak report in gralloc
ssize_t unwind_backtrace(void*, size_t, size_t) { return 0; }
void get_backtrace_symbols(const void*, size_t, void*) {}
void format_backtrace_line(unsigned, const void*, const void*, char* buffer, size_t size) {
    if (buffer != nullptr && size > 0) buffer[0] = 0;
}

// libged: not done yet (libgui_ext is in guiext.cpp). each call log once, so test show when it is needed
#define NOT_YET(name, result) \
    intptr_t name() { \
        static bool logged; \
        if (!logged) { logged = true; ALOGW(#name " called, not implemented yet"); } \
        return result; \
    }
NOT_YET(ged_swd_create, 0)
NOT_YET(ged_swd_destroy, 0)
NOT_YET(ged_swd_push_fence, 0)

}  // extern "C"
