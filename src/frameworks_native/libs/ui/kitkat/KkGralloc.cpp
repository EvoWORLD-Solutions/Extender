// compat10: see header
#pragma clang diagnostic ignored "-Weverything"
#define LOG_TAG "KkGralloc"

#include "KkGralloc.h"

#include <errno.h>
#include <unistd.h>

#include <cutils/native_handle.h>
#include <hardware/gralloc.h>
#include <hidl/HidlSupport.h>
#include <log/log.h>
#include <sync/sync.h>
#include <ui/Rect.h>

namespace android {

static int kkUsage(uint64_t usage) {
    return static_cast<int>(static_cast<uint32_t>(usage & 0xf01fffffu));  // drop bits that KitKat does not have
}

static void waitAndClose(int fence) {
    if (fence < 0) return;
    if (sync_wait(fence, 3000) < 0) ALOGE("acquire fence %d: %s", fence, strerror(errno));
    close(fence);
}

bool KkGrallocMapper::wanted() {
    return access("/dev/hwbinder", F_OK) != 0;
}

KkGrallocMapper::KkGrallocMapper() {
    const hw_module_t* m = nullptr;
    const int err = hw_get_module(GRALLOC_HARDWARE_MODULE_ID, &m);
    if (err != 0) ALOGE("no gralloc module: %s", strerror(-err));
    else mModule = reinterpret_cast<const gralloc_module_t*>(m);
}

status_t KkGrallocMapper::createDescriptor(void*, void*) const { return INVALID_OPERATION; }

status_t KkGrallocMapper::importBuffer(const hardware::hidl_handle& rawHandle, buffer_handle_t* out) const {
    const native_handle_t* raw = rawHandle.getNativeHandle();
    if (raw == nullptr) return BAD_VALUE;
    native_handle_t* h = native_handle_clone(raw);
    if (h == nullptr) return NO_MEMORY;
    const int err = mModule->registerBuffer(mModule, h);
    if (err != 0) {
        ALOGE("registerBuffer: %d", err);
        native_handle_close(h);
        native_handle_delete(h);
        return err;
    }
    *out = h;
    return NO_ERROR;
}

void KkGrallocMapper::freeBuffer(buffer_handle_t bufferHandle) const {
    const int err = mModule->unregisterBuffer(mModule, bufferHandle);
    ALOGE_IF(err != 0, "unregisterBuffer(%p): %d", bufferHandle, err);
    native_handle_close(bufferHandle);
    native_handle_delete(const_cast<native_handle_t*>(bufferHandle));
}

status_t KkGrallocMapper::validateBufferSize(buffer_handle_t, uint32_t, uint32_t, android::PixelFormat, uint32_t,
                                             uint64_t, uint32_t) const {
    return NO_ERROR;
}

void KkGrallocMapper::getTransportSize(buffer_handle_t h, uint32_t* outNumFds, uint32_t* outNumInts) const {
    *outNumFds = static_cast<uint32_t>(h->numFds);
    *outNumInts = static_cast<uint32_t>(h->numInts);
}

status_t KkGrallocMapper::lock(buffer_handle_t h, uint64_t usage, const Rect& r, int acquireFence, void** outData,
                               int32_t* outBytesPerPixel, int32_t* outBytesPerStride) const {
    if (outBytesPerPixel) *outBytesPerPixel = -1;
    if (outBytesPerStride) *outBytesPerStride = -1;
    waitAndClose(acquireFence);
    return mModule->lock(mModule, h, kkUsage(usage), r.left, r.top, r.width(), r.height(), outData);
}

status_t KkGrallocMapper::lock(buffer_handle_t h, uint64_t usage, const Rect& r, int acquireFence,
                               android_ycbcr* ycbcr) const {
    waitAndClose(acquireFence);
    if (mModule->common.module_api_version < GRALLOC_MODULE_API_VERSION_0_2 || mModule->lock_ycbcr == nullptr) {
        return -EINVAL;
    }
    return mModule->lock_ycbcr(mModule, h, kkUsage(usage), r.left, r.top, r.width(), r.height(), ycbcr);
}

int KkGrallocMapper::unlock(buffer_handle_t h) const {
    const int err = mModule->unlock(mModule, h);
    ALOGE_IF(err != 0, "unlock(%p): %d", h, err);
    return -1;
}

status_t KkGrallocMapper::isSupported(uint32_t, uint32_t, android::PixelFormat, uint32_t, uint64_t, bool*) const {
    return INVALID_OPERATION;
}

KkGrallocAllocator::KkGrallocAllocator(const KkGrallocMapper& mapper) : mMapper(mapper) {
    if (!mapper.isLoaded()) return;
    const int err = gralloc_open(&mapper.module()->common, &mDevice);
    if (err != 0) {
        ALOGE("gralloc_open: %s", strerror(-err));
        mDevice = nullptr;
    }
}

KkGrallocAllocator::~KkGrallocAllocator() {
    if (mDevice != nullptr) gralloc_close(mDevice);
}

std::string KkGrallocAllocator::dumpDebugInfo() const { return "KitKat gralloc\n"; }

// caller free it by mapper. so give imported copy and release allocator's own handle
status_t KkGrallocAllocator::allocate(uint32_t width, uint32_t height, PixelFormat format, uint32_t layerCount,
                                      uint64_t usage, uint32_t bufferCount, uint32_t* outStride,
                                      buffer_handle_t* outBufferHandles) const {
    if (layerCount != 1) return BAD_VALUE;
    for (uint32_t i = 0; i < bufferCount; i++) {
        buffer_handle_t h = nullptr;
        int stride = 0;
        int err = mDevice->alloc(mDevice, static_cast<int>(width), static_cast<int>(height), format, kkUsage(usage),
                                 &h, &stride);
        if (err == 0) {
            err = mMapper.importBuffer(hardware::hidl_handle(h), &outBufferHandles[i]);
            mDevice->free(mDevice, h);
        }
        if (err != 0) {
            while (i > 0) mMapper.freeBuffer(outBufferHandles[--i]);
            return err;
        }
        *outStride = static_cast<uint32_t>(stride);
    }
    return NO_ERROR;
}

}  // namespace android
