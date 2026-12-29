// compat10: call phone's KitKat gralloc module (API 0.2) direct, no HIDL
#pragma once

#include <ui/Gralloc.h>

struct gralloc_module_t;
struct alloc_device_t;

namespace android {

class KkGrallocMapper : public GrallocMapper {
public:
    KkGrallocMapper();
    static bool wanted();  // true = no hwbinder, so no HIDL mapper too
    const gralloc_module_t* module() const { return mModule; }

    bool isLoaded() const override { return mModule != nullptr; }
    status_t createDescriptor(void*, void*) const override;
    status_t importBuffer(const hardware::hidl_handle& rawHandle, buffer_handle_t* outBufferHandle) const override;
    void freeBuffer(buffer_handle_t bufferHandle) const override;
    status_t validateBufferSize(buffer_handle_t, uint32_t, uint32_t, android::PixelFormat, uint32_t, uint64_t,
                                uint32_t) const override;
    void getTransportSize(buffer_handle_t bufferHandle, uint32_t* outNumFds, uint32_t* outNumInts) const override;
    status_t lock(buffer_handle_t bufferHandle, uint64_t usage, const Rect& bounds, int acquireFence, void** outData,
                  int32_t* outBytesPerPixel, int32_t* outBytesPerStride) const override;
    status_t lock(buffer_handle_t bufferHandle, uint64_t usage, const Rect& bounds, int acquireFence,
                  android_ycbcr* ycbcr) const override;
    int unlock(buffer_handle_t bufferHandle) const override;
    status_t isSupported(uint32_t, uint32_t, android::PixelFormat, uint32_t, uint64_t, bool*) const override;

private:
    const gralloc_module_t* mModule = nullptr;
};

class KkGrallocAllocator : public GrallocAllocator {
public:
    explicit KkGrallocAllocator(const KkGrallocMapper& mapper);
    ~KkGrallocAllocator() override;
    bool isLoaded() const override { return mDevice != nullptr; }
    std::string dumpDebugInfo() const override;
    status_t allocate(uint32_t width, uint32_t height, PixelFormat format, uint32_t layerCount, uint64_t usage,
                      uint32_t bufferCount, uint32_t* outStride, buffer_handle_t* outBufferHandles) const override;

private:
    const KkGrallocMapper& mMapper;
    alloc_device_t* mDevice = nullptr;
};

}  // namespace android
