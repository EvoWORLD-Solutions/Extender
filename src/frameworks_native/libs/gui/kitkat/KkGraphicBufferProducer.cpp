// compat10: see header. format is KitKat 4.4.2 (MTK), frameworks/native/libs/gui/IGraphicBufferProducer.cpp
#define LOG_TAG "KkGraphicBufferProducer"

#include "KkGraphicBufferProducer.h"

#include <inttypes.h>
#include <string.h>
#include <unistd.h>

#include <atomic>
#include <map>
#include <mutex>
#include <vector>

#include <binder/Parcel.h>
#include <gui/FrameTimestamps.h>
#include <gui/IProducerListener.h>
#include <hardware/gralloc.h>
#include <log/log.h>
#include <system/window.h>
#include <ui/Fence.h>
#include <ui/GraphicBuffer.h>

namespace android {
namespace kitkat {

namespace {

enum {
    REQUEST_BUFFER = IBinder::FIRST_CALL_TRANSACTION,
    SET_BUFFER_COUNT,
    DEQUEUE_BUFFER,
    QUEUE_BUFFER,
    CANCEL_BUFFER,
    QUERY,
    CONNECT,
    DISCONNECT,
};

constexpr int kSlots = 32;                      // KitKat NUM_BUFFER_SLOTS
constexpr int32_t kGraphicBufferMagic = 0x47424652;  // 'GBFR'
// usage bits that KitKat has (Android 10 added some between bit 21 and 27)
constexpr uint64_t kUsageMask = 0xf01fffffu;

struct KkOutput {
    uint32_t width, height, transformHint, numPendingBuffers;
};

// KitKat fence say 1 byte, but write 4 byte fd count
struct __attribute__((packed)) KkInput {
    int64_t timestamp;
    int32_t isAutoTimestamp;
    int32_t crop[4];
    int32_t scalingMode;
    uint32_t transform;
    int32_t async;
    uint32_t fenceFdCount;
};
static_assert(sizeof(KkInput) == 44, "KitKat QueueBufferInput");
constexpr int32_t kInputLength = 41;

int dupFence(const sp<Fence>& fence) {
    return fence != nullptr && fence->isValid() ? fence->dup() : -1;
}

status_t writeFence(Parcel* p, const sp<Fence>& fence) {
    const int fd = dupFence(fence);
    p->writeInt32(1);
    p->writeInt32(fd >= 0 ? 1 : 0);
    p->writeInt32(fd >= 0 ? 1 : 0);
    return fd >= 0 ? p->writeFileDescriptor(fd, true /* takeOwnership */) : NO_ERROR;
}

status_t readFence(const Parcel& p, sp<Fence>* fence) {
    const int32_t length = p.readInt32();
    const int32_t fds = p.readInt32();
    if (length != 1 || fds < 0 || fds > 1) return BAD_VALUE;
    p.readInt32();
    if (fds == 1) {
        const int fd = fcntl(p.readFileDescriptor(), F_DUPFD_CLOEXEC, 0);
        if (fd < 0) return BAD_VALUE;
        *fence = new Fence(fd);
    }
    return NO_ERROR;
}

status_t readGraphicBuffer(const Parcel& p, sp<GraphicBuffer>* out) {
    const int32_t length = p.readInt32();
    const int32_t fdCount = p.readInt32();
    if (length < 32 || fdCount < 0 || fdCount > 1024) return BAD_VALUE;
    const auto* b = static_cast<const int32_t*>(p.readInplace(static_cast<size_t>(length)));
    if (b == nullptr || b[0] != kGraphicBufferMagic) return BAD_TYPE;
    const int32_t numFds = b[6], numInts = b[7];
    if (numFds != fdCount || numInts < 0 || numInts > 1024 || length != (8 + numInts) * 4) return BAD_VALUE;

    native_handle_t* h = native_handle_create(numFds, numInts);
    if (h == nullptr) return NO_MEMORY;
    status_t err = NO_ERROR;
    for (int i = 0; i < numFds; i++) {  // borrowed from parcel, CLONE_HANDLE duplicate them
        h->data[i] = p.readFileDescriptor();
        if (h->data[i] < 0) err = BAD_VALUE;
    }
    memcpy(&h->data[numFds], &b[8], static_cast<size_t>(numInts) * 4);
    if (err == NO_ERROR) {
        sp<GraphicBuffer> buffer = new GraphicBuffer(h, GraphicBuffer::CLONE_HANDLE,
                static_cast<uint32_t>(b[1]), static_cast<uint32_t>(b[2]), b[4], 1 /* layers */,
                static_cast<uint64_t>(static_cast<uint32_t>(b[5])), static_cast<uint32_t>(b[3]));
        err = buffer->initCheck();
        if (err == NO_ERROR && buffer->handle == nullptr) err = NO_MEMORY;
        if (err == NO_ERROR) *out = buffer;
    }
    native_handle_delete(h);
    return err;
}

class KkGraphicBufferProducer : public BpInterface<IGraphicBufferProducer> {
public:
    explicit KkGraphicBufferProducer(const sp<IBinder>& impl)
          : BpInterface<IGraphicBufferProducer>(impl), mToken(new BBinder()) {}

    status_t requestBuffer(int slot, sp<GraphicBuffer>* buf) override {
        Parcel data, reply;
        data.writeInterfaceToken(descriptor);
        data.writeInt32(slot);
        status_t err = remote()->transact(REQUEST_BUFFER, data, &reply);
        if (err != NO_ERROR) return err;
        if (reply.readInt32() != 0) {
            err = readGraphicBuffer(reply, buf);
            if (err != NO_ERROR) {
                ALOGE("requestBuffer(%d): cannot use KitKat's buffer: %d", slot, err);
                return err;
            }
            (*buf)->setGenerationNumber(mGeneration);
        }
        return reply.readInt32();
    }

    // KitKat count all buffers, and free them on every call. so send only real change. Android 10 keep count over
    // reconnect, KitKat disconnect drop it. so connect() send wanted count again (ACodec set it, then reconnect. YouTube video
    // was black: "can't dequeue multiple buffers without setting the buffer count")
    status_t setMaxDequeuedBufferCount(int count) override {
        if (count < 1) return BAD_VALUE;
        std::lock_guard<std::mutex> lock(mMutex);
        mWanted = count;
        return sendCountLocked();
    }

    // KitKat default (count 0) allow only ONE dequeued buffer, second is refused ("can't dequeue multiple buffers without setting
    // the buffer count"). decoder with 2 pictures, 1 kept by window, ask for 1 dequeued but take both at start (ACodec
    // dequeue all, then cancel window's part). so media producer always get explicit count
    status_t sendCountLocked() {
        const bool explicitCount = mWanted > 1 || mApi == NATIVE_WINDOW_API_MEDIA;
        const int want = explicitCount ? mWanted : 0;  // 0 = KitKat default
        if (want == mSent) return NO_ERROR;
        int32_t total = 0;
        if (want > 0) {
            int minUndequeued = 0;
            const status_t err = remoteQuery(NATIVE_WINDOW_MIN_UNDEQUEUED_BUFFERS, &minUndequeued);
            if (err != NO_ERROR) return err;
            total = want + minUndequeued;
        }
        Parcel data, reply;
        data.writeInterfaceToken(descriptor);
        data.writeInt32(total);
        status_t err = remote()->transact(SET_BUFFER_COUNT, data, &reply);
        if (err == NO_ERROR) err = reply.readInt32();
        if (err == NO_ERROR) mSent = want;
        else ALOGW("compat10: buffer count %d (KitKat %d) refused: %d", mWanted, total, err);
        return err;
    }

    status_t setAsyncMode(bool async) override {
        mAsync = async;
        return NO_ERROR;
    }

    status_t dequeueBuffer(int* slot, sp<Fence>* fence, uint32_t w, uint32_t h, PixelFormat format,
                           uint64_t usage, uint64_t* outBufferAge, FrameEventHistoryDelta*) override {
        Parcel data, reply;
        data.writeInterfaceToken(descriptor);
        data.writeInt32(mAsync);
        data.writeUint32(w);
        data.writeUint32(h);
        data.writeInt32(format);
        data.writeUint32(static_cast<uint32_t>(usage & kUsageMask));
        status_t err = remote()->transact(DEQUEUE_BUFFER, data, &reply);
        if (err != NO_ERROR) return err;
        *slot = reply.readInt32();
        *fence = Fence::NO_FENCE;
        if (reply.readInt32() != 0) {
            err = readFence(reply, fence);
            if (err != NO_ERROR) return err;
        }
        const status_t result = reply.readInt32();
        if (result >= 0) {
            if (*slot < 0 || *slot >= kSlots) return BAD_INDEX;
            std::lock_guard<std::mutex> lock(mMutex);
            if (result & RELEASE_ALL_BUFFERS) memset(mSlotFrame, 0, sizeof(mSlotFrame));
            if (result & BUFFER_NEEDS_REALLOCATION) mSlotFrame[*slot] = 0;
            if (outBufferAge != nullptr) {
                *outBufferAge = mSlotFrame[*slot] != 0 ? mFrame + 1 - mSlotFrame[*slot] : 0;
            }
        }
        return result;
    }

    status_t queueBuffer(int slot, const QueueBufferInput& input, QueueBufferOutput* output) override {
        if (slot < 0 || slot >= kSlots) return BAD_VALUE;
        KkInput in;
        in.timestamp = input.timestamp;
        in.isAutoTimestamp = input.isAutoTimestamp;
        const bool cropped = !input.crop.isEmpty();
        in.crop[0] = cropped ? input.crop.left : 0;
        in.crop[1] = cropped ? input.crop.top : 0;
        in.crop[2] = cropped ? input.crop.right : 0;
        in.crop[3] = cropped ? input.crop.bottom : 0;
        in.scalingMode = input.scalingMode;
        in.transform = input.transform;
        in.async = mAsync;
        const int fd = dupFence(input.fence);
        in.fenceFdCount = fd >= 0 ? 1 : 0;

        Parcel data, reply;
        data.writeInterfaceToken(descriptor);
        data.writeInt32(slot);
        data.writeInt32(kInputLength);
        data.writeInt32(fd >= 0 ? 1 : 0);
        data.write(&in, sizeof(in));
        if (fd >= 0) data.writeFileDescriptor(fd, true /* takeOwnership */);
        status_t err = remote()->transact(QUEUE_BUFFER, data, &reply);
        if (err != NO_ERROR) return err;
        KkOutput out;
        if ((err = reply.read(&out, sizeof(out))) != NO_ERROR) return err;
        err = reply.readInt32();
        std::lock_guard<std::mutex> lock(mMutex);
        if (err == NO_ERROR) mSlotFrame[slot] = ++mFrame;
        convert(out, output);
        return err;
    }

    status_t cancelBuffer(int slot, const sp<Fence>& fence) override {
        Parcel data, reply;
        data.writeInterfaceToken(descriptor);
        data.writeInt32(slot);
        const status_t err = writeFence(&data, fence);
        return err != NO_ERROR ? err : remote()->transact(CANCEL_BUFFER, data, &reply);
    }

    int query(int what, int* value) override {
        switch (what) {
            case NATIVE_WINDOW_WIDTH:
            case NATIVE_WINDOW_HEIGHT:
            case NATIVE_WINDOW_FORMAT:
            case NATIVE_WINDOW_MIN_UNDEQUEUED_BUFFERS:
            case NATIVE_WINDOW_CONSUMER_RUNNING_BEHIND:
            case NATIVE_WINDOW_CONSUMER_USAGE_BITS:
                return remoteQuery(what, value);
            case NATIVE_WINDOW_STICKY_TRANSFORM:
            case NATIVE_WINDOW_DEFAULT_DATASPACE:
            case NATIVE_WINDOW_BUFFER_AGE:
                *value = 0;
                return NO_ERROR;
            case NATIVE_WINDOW_LAYER_COUNT:
                *value = 1;
                return NO_ERROR;
            default:
                ALOGW("query %d is unknown to KitKat", what);
                return BAD_VALUE;
        }
    }

    // KitKat only watch if token die, so give it one of ours. it has no "buffer released" callback
    status_t connect(const sp<IProducerListener>&, int api, bool producerControlledByApp,
                     QueueBufferOutput* output) override {
        Parcel data, reply;
        data.writeInterfaceToken(descriptor);
        data.writeStrongBinder(mToken);
        data.writeInt32(api);
        data.writeInt32(producerControlledByApp);
        status_t err = remote()->transact(CONNECT, data, &reply);
        if (err != NO_ERROR) return err;
        KkOutput out;
        if ((err = reply.read(&out, sizeof(out))) != NO_ERROR) return err;
        err = reply.readInt32();
        std::lock_guard<std::mutex> lock(mMutex);
        convert(out, output);
        mSent = 0;  // KitKat start every connection at default count
        mApi = err == NO_ERROR ? api : 0;
        if (err == NO_ERROR) sendCountLocked();
        return err;
    }

    status_t disconnect(int api, DisconnectMode) override {
        Parcel data, reply;
        data.writeInterfaceToken(descriptor);
        data.writeInt32(api);
        const status_t err = remote()->transact(DISCONNECT, data, &reply);
        std::lock_guard<std::mutex> lock(mMutex);
        memset(mSlotFrame, 0, sizeof(mSlotFrame));
        mSent = 0;  // KitKat disconnect drop our buffer count
        mApi = 0;
        return err != NO_ERROR ? err : reply.readInt32();
    }

    // KitKat buffer queue can not do this
    status_t detachBuffer(int) override { return unsupported("detachBuffer"); }
    status_t detachNextBuffer(sp<GraphicBuffer>*, sp<Fence>*) override { return unsupported("detachNextBuffer"); }
    status_t attachBuffer(int*, const sp<GraphicBuffer>&) override { return unsupported("attachBuffer"); }
    status_t setSidebandStream(const sp<NativeHandle>&) override { return unsupported("setSidebandStream"); }
    status_t setSharedBufferMode(bool on) override { return on ? unsupported("setSharedBufferMode") : NO_ERROR; }
    status_t setAutoRefresh(bool on) override { return on ? unsupported("setAutoRefresh") : NO_ERROR; }

    // optional, ignore is ok
    void allocateBuffers(uint32_t, uint32_t, PixelFormat, uint64_t) override {}
    status_t allowAllocation(bool) override { return NO_ERROR; }
    status_t setDequeueTimeout(nsecs_t) override { return NO_ERROR; }
    status_t setLegacyBufferDrop(bool) override { return NO_ERROR; }
    status_t setGenerationNumber(uint32_t generation) override {
        mGeneration = generation;
        return NO_ERROR;
    }
    String8 getConsumerName() const override { return String8("KitKat"); }
    status_t getLastQueuedBuffer(sp<GraphicBuffer>* outBuffer, sp<Fence>* outFence, float[16]) override {
        *outBuffer = nullptr;
        *outFence = Fence::NO_FENCE;
        return unsupported("getLastQueuedBuffer");
    }
    status_t getUniqueId(uint64_t* outId) const override {
        static std::atomic<uint32_t> next{1};
        std::lock_guard<std::mutex> lock(mMutex);
        if (mUniqueId == 0) mUniqueId = static_cast<uint64_t>(getpid()) << 32 | next++;
        *outId = mUniqueId;
        return NO_ERROR;
    }
    status_t getConsumerUsage(uint64_t* outUsage) const override {
        int bits = 0;
        const status_t err = remoteQuery(NATIVE_WINDOW_CONSUMER_USAGE_BITS, &bits);
        *outUsage = err == NO_ERROR ? static_cast<uint32_t>(bits) : 0;
        return err;
    }

private:
    static status_t unsupported(const char* what) {
        ALOGW("%s: not available in KitKat", what);
        return INVALID_OPERATION;
    }

    status_t remoteQuery(int what, int* value) const {
        Parcel data, reply;
        data.writeInterfaceToken(descriptor);
        data.writeInt32(what);
        const status_t err = remote()->transact(QUERY, data, &reply);
        if (err != NO_ERROR) return err;
        *value = reply.readInt32();
        return reply.readInt32();
    }

    void convert(const KkOutput& in, QueueBufferOutput* out) const {  // mMutex must be held
        out->width = in.width;
        out->height = in.height;
        out->transformHint = in.transformHint;
        out->numPendingBuffers = in.numPendingBuffers;
        out->nextFrameNumber = mFrame + 1;
        out->bufferReplaced = false;
    }

    const sp<IBinder> mToken;
    std::atomic<bool> mAsync{false};
    std::atomic<uint32_t> mGeneration{0};
    mutable std::mutex mMutex;
    int mSent = 0;         // dequeued count we sent to KitKat (0 = default, one at a time)
    int mApi = 0;          // kind of connected producer (NATIVE_WINDOW_API_*)
    int mWanted = 1;       // what app asked. kept over reconnect same as Android 10
    uint64_t mFrame = 0;
    uint64_t mSlotFrame[kSlots] = {};
    mutable uint64_t mUniqueId = 0;
};

}  // namespace

status_t writeGraphicBuffer(Parcel* p, const GraphicBuffer& buffer) {
    const native_handle_t* h = buffer.handle;
    if (h == nullptr) return BAD_VALUE;
    const int32_t head[8] = {kGraphicBufferMagic, static_cast<int32_t>(buffer.getWidth()),
            static_cast<int32_t>(buffer.getHeight()), static_cast<int32_t>(buffer.getStride()),
            buffer.getPixelFormat(), static_cast<int32_t>(buffer.getUsage()), h->numFds, h->numInts};
    p->writeInt32(static_cast<int32_t>(sizeof(head)) + h->numInts * 4);
    p->writeInt32(h->numFds);
    p->write(head, sizeof(head));
    p->write(&h->data[h->numFds], static_cast<size_t>(h->numInts) * 4);
    for (int i = 0; i < h->numFds; i++) {
        const status_t err = p->writeDupFileDescriptor(h->data[i]);
        if (err != NO_ERROR) return err;
    }
    return NO_ERROR;
}

namespace {

// Android 10 queue for KitKat process (camera service, media server)
class KkProducerServer : public BBinder, public IBinder::DeathRecipient {
public:
    explicit KkProducerServer(const sp<IGraphicBufferProducer>& queue) : mQueue(queue) {}

    const String16& getInterfaceDescriptor() const override { return IGraphicBufferProducer::descriptor; }

    void binderDied(const wp<IBinder>&) override {
        int api;
        {
            std::lock_guard<std::mutex> lock(mMutex);
            api = mApi;
            mApi = 0;
            mToken = nullptr;
        }
        ALOGW("the KitKat process that filled this queue died");
        if (api != 0) mQueue->disconnect(api);
    }

protected:
    status_t onTransact(uint32_t code, const Parcel& data, Parcel* reply, uint32_t flags) override {
        if (code < REQUEST_BUFFER || code > DISCONNECT) return BBinder::onTransact(code, data, reply, flags);
        if (!data.checkInterface(this)) return PERMISSION_DENIED;
        switch (code) {
            case REQUEST_BUFFER: {
                sp<GraphicBuffer> buffer;
                const int slot = data.readInt32();
                const status_t err = mQueue->requestBuffer(slot, &buffer);
                reply->writeInt32(buffer != nullptr);
                if (buffer != nullptr) {
                    const status_t written = writeGraphicBuffer(reply, *buffer);
                    if (written != NO_ERROR) return written;
                }
                reply->writeInt32(err);
                return NO_ERROR;
            }
            case SET_BUFFER_COUNT: {  // KitKat count all buffers, Android 10 only the ones producer hold
                const int total = data.readInt32();
                int undequeued = 0;
                status_t err = mQueue->query(NATIVE_WINDOW_MIN_UNDEQUEUED_BUFFERS, &undequeued);
                if (err == NO_ERROR) {
                    err = mQueue->setMaxDequeuedBufferCount(total > undequeued ? total - undequeued : 1);
                }
                ALOGI("KitKat wants %d buffers, the reader keeps %d: %d", total, undequeued, err);
                reply->writeInt32(err);
                return NO_ERROR;
            }
            case DEQUEUE_BUFFER: {
                setAsync(data.readInt32() != 0);
                const uint32_t w = data.readUint32(), h = data.readUint32();
                const PixelFormat format = data.readInt32();
                const uint32_t usage = data.readUint32();
                int slot = -1;
                sp<Fence> fence;
                const status_t err = mQueue->dequeueBuffer(&slot, &fence, w, h, format, usage, nullptr, nullptr);
                if (err < 0) ALOGW("dequeueBuffer(%ux%u format %#x usage %#x): %d", w, h, format, usage, err);
                reply->writeInt32(slot);
                reply->writeInt32(1);
                const status_t written = writeFence(reply, fence);
                if (written != NO_ERROR) return written;
                reply->writeInt32(err);
                return NO_ERROR;
            }
            case QUEUE_BUFFER: {
                const int slot = data.readInt32();
                const int32_t length = data.readInt32();
                const int32_t fds = data.readInt32();
                KkInput in;
                if (length != kInputLength || fds < 0 || fds > 1 || data.read(&in, sizeof(in)) != NO_ERROR) {
                    return BAD_VALUE;
                }
                sp<Fence> fence = Fence::NO_FENCE;
                if (fds == 1) {
                    const int fd = fcntl(data.readFileDescriptor(), F_DUPFD_CLOEXEC, 0);
                    if (fd < 0) return BAD_VALUE;
                    fence = new Fence(fd);
                }
                setAsync(in.async != 0);
                const Rect crop(in.crop[0], in.crop[1], in.crop[2], in.crop[3]);
                const IGraphicBufferProducer::QueueBufferInput input(in.timestamp, in.isAutoTimestamp != 0,
                        HAL_DATASPACE_UNKNOWN, crop, in.scalingMode, in.transform, fence);
                IGraphicBufferProducer::QueueBufferOutput output;
                const status_t err = mQueue->queueBuffer(slot, input, &output);
                return answer(reply, output, err);
            }
            case CANCEL_BUFFER: {
                const int slot = data.readInt32();
                sp<Fence> fence = Fence::NO_FENCE;
                const status_t err = readFence(data, &fence);
                return err != NO_ERROR ? err : (mQueue->cancelBuffer(slot, fence), NO_ERROR);
            }
            case QUERY: {
                int value = 0;
                const status_t err = mQueue->query(data.readInt32(), &value);
                reply->writeInt32(value);
                reply->writeInt32(err);
                return NO_ERROR;
            }
            case CONNECT: {
                const sp<IBinder> token = data.readStrongBinder();
                const int api = data.readInt32();
                const bool controlledByApp = data.readInt32() != 0;
                IGraphicBufferProducer::QueueBufferOutput output;
                const status_t err = mQueue->connect(nullptr, api, controlledByApp, &output);
                if (err == NO_ERROR) {
                    std::lock_guard<std::mutex> lock(mMutex);
                    mApi = api;
                    mToken = token;
                    if (token != nullptr) token->linkToDeath(this);
                }
                return answer(reply, output, err);
            }
            default: {  // DISCONNECT
                const int api = data.readInt32();
                {
                    std::lock_guard<std::mutex> lock(mMutex);
                    if (mToken != nullptr) mToken->unlinkToDeath(this);
                    mToken = nullptr;
                    mApi = 0;
                }
                reply->writeInt32(mQueue->disconnect(api));
                return NO_ERROR;
            }
        }
    }

private:
    static status_t answer(Parcel* reply, const IGraphicBufferProducer::QueueBufferOutput& in, status_t err) {
        const KkOutput out = {in.width, in.height, in.transformHint, in.numPendingBuffers};
        reply->write(&out, sizeof(out));
        reply->writeInt32(err);
        return NO_ERROR;
    }

    void setAsync(bool async) {
        std::lock_guard<std::mutex> lock(mMutex);
        if (async != mAsync && mQueue->setAsyncMode(async) == NO_ERROR) mAsync = async;
    }

    const sp<IGraphicBufferProducer> mQueue;
    std::mutex mMutex;
    sp<IBinder> mToken;
    int mApi = 0;
    bool mAsync = false;
};

}  // namespace

sp<IBinder> binderForKitKat(const sp<IGraphicBufferProducer>& queue) {
    const sp<IBinder> binder = IInterface::asBinder(queue);
    if (binder == nullptr || isKitKatProducer(binder)) return binder;
    static std::mutex lock;
    static std::map<IBinder*, wp<KkProducerServer>> servers;  // server keep its queue, so key stay valid
    std::lock_guard<std::mutex> l(lock);
    for (auto i = servers.begin(); i != servers.end();) {
        if (i->second.promote() == nullptr) i = servers.erase(i); else ++i;
    }
    sp<KkProducerServer> server = servers[binder.get()].promote();
    if (server == nullptr) servers[binder.get()] = server = new KkProducerServer(queue);
    return server;
}

bool isKitKatProducer(const sp<IBinder>& binder) {
    Parcel data, reply;
    return binder->transact(kProbeCode, data, &reply) != NO_ERROR ||
            reply.readUint32() != static_cast<uint32_t>(kProbeReply);
}

sp<IGraphicBufferProducer> makeProducer(const sp<IBinder>& binder) {
    return new KkGraphicBufferProducer(binder);
}

}  // namespace kitkat
}  // namespace android
