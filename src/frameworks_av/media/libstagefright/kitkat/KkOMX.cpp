// compat10: Android 10 codec client (ACodec) on OMX codec of KitKat media server, MediaTek hardware too
// call number and format: AOSP 4.4.2, compared with phone's libmedia.so and libstagefright*.so
#define LOG_TAG "KkOMX"
#include <android/hardware/media/omx/1.0/IOmxStore.h>
#include <android/BnGraphicBufferSource.h>
#include <binder/IMemory.h>
#include <gui/IGraphicBufferProducer.h>
#include <binder/IServiceManager.h>
#include <binder/Parcel.h>
#include <binder/ProcessState.h>
#include <log/log.h>
#include <media/IOMX.h>
#include <media/hardware/OMXPluginBase.h>
#include <media/OMXBuffer.h>
#include <media/openmax/OMX_Component.h>
#include <media/openmax/OMX_Video.h>
#include <media/openmax/OMX_VideoExt.h>
#include <media/openmax/OMX_IndexExt.h>
#include <media/stagefright/MediaErrors.h>
#include <media/stagefright/xmlparser/MediaCodecsXmlParser.h>
#include <ui/Fence.h>
#include <ui/GraphicBuffer.h>

#include <dlfcn.h>
#include <unistd.h>

#include <atomic>
#include <list>
#include <mutex>
#include <map>
#include <string.h>
#include <string>
#include <vector>

namespace android {
namespace kitkat {

status_t writeGraphicBuffer(Parcel* p, const GraphicBuffer& buffer);  // libgui/kitkat

namespace {

enum : uint32_t {
    GET_OMX = 6,  // IMediaPlayerService
    LIST_NODES = 3, ALLOCATE_NODE, FREE_NODE, SEND_COMMAND, GET_PARAMETER, SET_PARAMETER, GET_CONFIG, SET_CONFIG,
    ENABLE_GRAPHIC_BUFFERS = 12, USE_BUFFER, USE_GRAPHIC_BUFFER, CREATE_INPUT_SURFACE, SIGNAL_END_OF_INPUT_STREAM, PREPARE_FOR_ADAPTIVE_PLAYBACK = 18,
    FREE_BUFFER = 21, FILL_BUFFER, EMPTY_BUFFER, GET_EXTENSION_INDEX, OBSERVER_ON_MSG,
    GET_GRAPHIC_BUFFER_USAGE, SET_INTERNAL_OPTION,
};

const String16 kOmx("android.hardware.IOMX");
const String16 kObserver("android.hardware.IOMXObserver");

// service guard in libbinder hide media.player from others, because its other calls are not translated
sp<IBinder> mediaPlayerService() {
    Parcel data, reply;
    data.writeInterfaceToken(String16("android.os.IServiceManager"));
    data.writeString16(String16("media.player"));
    const sp<IBinder> manager = ProcessState::self()->getContextObject(nullptr);
    if (manager == nullptr || manager->transact(2 /* checkService */, data, &reply) != NO_ERROR) return nullptr;
    return reply.readStrongBinder();
}

// KitKat message to ACodec
class KkObserver : public BBinder, public IBinder::DeathRecipient {
public:
    explicit KkObserver(const sp<IOMXObserver>& target) : mTarget(target) {}
    const String16& getInterfaceDescriptor() const override { return kObserver; }

    status_t onTransact(uint32_t code, const Parcel& data, Parcel* reply, uint32_t flags) override {
        if (code != OBSERVER_ON_MSG) return BBinder::onTransact(code, data, reply, flags);
        if (!data.checkInterface(this)) return PERMISSION_DENIED;
        // KitKat omx_message: type, node, then at 8 event or buffer part (its time at 24)
        const uint8_t* raw = static_cast<const uint8_t*>(data.readInplace(40));
        if (raw == nullptr) return BAD_VALUE;
        auto word = [raw](size_t offset) { uint32_t v; memcpy(&v, raw + offset, 4); return v; };
        omx_message out = {};
        out.fenceFd = -1;
        switch (word(0)) {
            case 0:
                out.type = omx_message::EVENT;
                out.u.event_data.event = static_cast<OMX_EVENTTYPE>(word(8));
                out.u.event_data.data1 = word(12);
                out.u.event_data.data2 = word(16);
                break;
            case 1:
                out.type = omx_message::EMPTY_BUFFER_DONE;
                out.u.buffer_data.buffer = word(8);
                break;
            case 2: {
                out.type = omx_message::FILL_BUFFER_DONE;
                out.u.extended_buffer_data.buffer = word(8);
                out.u.extended_buffer_data.range_offset = word(12);
                out.u.extended_buffer_data.range_length = word(16);
                out.u.extended_buffer_data.flags = word(20);
                int64_t time;
                memcpy(&time, raw + 24, 8);
                out.u.extended_buffer_data.timestamp = time;
                break;
            }
            default:
                ALOGW("message type %u ignored", word(0));
                return NO_ERROR;
        }
        mTarget->onMessages({out});
        return NO_ERROR;
    }

    void binderDied(const wp<IBinder>&) override {
        ALOGE("KitKat's media server died");
        omx_message out = {};
        out.type = omx_message::EVENT;
        out.fenceFd = -1;
        out.u.event_data.event = OMX_EventError;
        out.u.event_data.data1 = OMX_ErrorResourcesLost;
        mTarget->onMessages({out});
    }

private:
    const sp<IOMXObserver> mTarget;
};

}  // namespace

class KkOMXNode : public BnOMXNode {
public:
    KkOMXNode(const sp<IBinder>& omx, uint32_t node, const sp<KkObserver>& observer, const char* name)
        : mOmx(omx), mNode(node), mObserver(observer), mHevc(strcmp(name, "OMX.MTK.VIDEO.DECODER.HEVC") == 0),
          mHevcCodec(strstr(name, ".HEVC") != nullptr), mDecoder(strstr(name, "DECODER") != nullptr || strstr(name, ".decoder") != nullptr),
          mGoogle(strncmp(name, "OMX.google.", 11) == 0) {
        mOmx->linkToDeath(mObserver);
    }
    ~KkOMXNode() override {
        if (mNode != 0) freeNode();
    }

    status_t freeNode() override {
        if (mNode == 0) return NO_ERROR;
        mOmx->unlinkToDeath(mObserver);
        Parcel data, reply;
        begin(&data);
        mNode = 0;
        return call(FREE_NODE, data, &reply);
    }

    status_t sendCommand(OMX_COMMANDTYPE cmd, OMX_S32 param) override {
        Parcel data, reply;
        begin(&data);
        data.writeInt32(cmd);
        data.writeInt32(param);
        return call(SEND_COMMAND, data, &reply);
    }

    status_t getParameter(OMX_INDEXTYPE index, void* params, size_t size) override {
        return get(GET_PARAMETER, index, params, size);
    }
    status_t setParameter(OMX_INDEXTYPE index, const void* params, size_t size) override {
        return set(SET_PARAMETER, index, params, size);
    }
    status_t getConfig(OMX_INDEXTYPE index, void* params, size_t size) override {
        // newer than KitKat. MediaTek sound encoder say OK to every question, and ACodec ask next extension until refused
        if (index == static_cast<OMX_INDEXTYPE>(OMX_IndexConfigAndroidVendorExtension)) return ERROR_UNSUPPORTED;
        return get(GET_CONFIG, index, params, size);
    }
    status_t setConfig(OMX_INDEXTYPE index, const void* params, size_t size) override {
        if (index == static_cast<OMX_INDEXTYPE>(OMX_IndexConfigAndroidVendorExtension)) return ERROR_UNSUPPORTED;
        return set(SET_CONFIG, index, params, size);
    }

    // KitKat has only plain shared memory, or graphic buffers that stay same while codec run
    // refuse dynamic mode, then ACodec use the second
    status_t setPortMode(OMX_U32 port, IOMX::PortMode mode) override {
        if (port > 1) return BAD_VALUE;
        const bool graphic = mode == IOMX::kPortModePresetANWBuffer;
        if (!graphic && mode != IOMX::kPortModePresetByteBuffer) return INVALID_OPERATION;
        if (graphic == mGraphic[port]) return NO_ERROR;
        Parcel data, reply;
        begin(&data);
        data.writeInt32(port);
        data.writeInt32(graphic ? 1 : 0);
        const status_t err = call(ENABLE_GRAPHIC_BUFFERS, data, &reply);
        if (err == NO_ERROR) mGraphic[port] = graphic;
        return err;
    }

    status_t prepareForAdaptivePlayback(OMX_U32 port, OMX_BOOL enable, OMX_U32 width, OMX_U32 height) override {
        Parcel data, reply;
        begin(&data);
        data.writeInt32(port);
        data.writeInt32(enable);
        data.writeInt32(width);
        data.writeInt32(height);
        return call(PREPARE_FOR_ADAPTIVE_PLAYBACK, data, &reply);
    }

    status_t configureVideoTunnelMode(OMX_U32, OMX_BOOL, OMX_U32, native_handle_t**) override {
        return INVALID_OPERATION;
    }

    status_t getGraphicBufferUsage(OMX_U32 port, OMX_U32* usage) override {
        Parcel data, reply;
        begin(&data);
        data.writeInt32(port);
        const status_t err = call(GET_GRAPHIC_BUFFER_USAGE, data, &reply);
        *usage = err == NO_ERROR ? reply.readInt32() : 0;
        return err;
    }

    status_t setInputSurface(const sp<IOMXBufferSource>&) override { return INVALID_OPERATION; }

    status_t allocateSecureBuffer(OMX_U32, size_t, buffer_id*, void**, sp<NativeHandle>*) override {
        return INVALID_OPERATION;
    }

    status_t useBuffer(OMX_U32 port, const OMXBuffer& buffer, buffer_id* id) override {
        *id = 0;
        Parcel data, reply;
        begin(&data);
        data.writeInt32(port);
        uint32_t code;
        if (buffer.mBufferType == OMXBuffer::kBufferTypeSharedMem) {
            data.writeStrongBinder(IInterface::asBinder(buffer.mMem));
            // do not use ALLOC_BUFFER_WITH_BACKUP. decoder get memory not on 64 byte limit and refuse it
            code = USE_BUFFER;
        } else if (buffer.mBufferType == OMXBuffer::kBufferTypeANWBuffer) {
            const status_t err = writeGraphicBuffer(&data, *buffer.mGraphicBuffer);
            if (err != NO_ERROR) return err;
            code = USE_GRAPHIC_BUFFER;
        } else {
            return BAD_TYPE;
        }
        const status_t err = call(code, data, &reply);
        if (err == NO_ERROR) {
            *id = reply.readUint32();
            std::lock_guard<std::mutex> l(mLock);
            mBuffers[*id] = buffer.mBufferType == OMXBuffer::kBufferTypeSharedMem ? buffer.mMem : nullptr;
        }
        return err;
    }

    status_t freeBuffer(OMX_U32 port, buffer_id buffer) override {
        {
            std::lock_guard<std::mutex> l(mLock);
            if (mBuffers.erase(buffer) == 0) return BAD_VALUE;
        }
        Parcel data, reply;
        begin(&data);
        data.writeInt32(port);
        data.writeUint32(buffer);
        return call(FREE_BUFFER, data, &reply);
    }

    status_t fillBuffer(buffer_id buffer, const OMXBuffer&, int fenceFd) override {
        wait(fenceFd);
        if (!known(buffer)) return BAD_VALUE;
        Parcel data, reply;
        begin(&data);
        data.writeUint32(buffer);
        return call(FILL_BUFFER, data, &reply);
    }

    status_t emptyBuffer(buffer_id buffer, const OMXBuffer& range, OMX_U32 flags, OMX_TICKS timestamp,
            int fenceFd) override {
        wait(fenceFd);
        if (!known(buffer)) return BAD_VALUE;
        const uint32_t length = mHevc ? dropVps(buffer, range.mRangeOffset, range.mRangeLength) : range.mRangeLength;
        if (mNv12 && length > 0 && !(flags & OMX_BUFFERFLAG_CODECCONFIG)) toI420(buffer, range.mRangeOffset, length);
        Parcel data, reply;
        begin(&data);
        data.writeUint32(buffer);
        data.writeInt32(range.mRangeOffset);
        data.writeInt32(length);
        data.writeInt32(flags);
        data.writeInt64(timestamp);
        return call(EMPTY_BUFFER, data, &reply);
    }

    status_t getExtensionIndex(const char* name, OMX_INDEXTYPE* index) override {
        Parcel data, reply;
        begin(&data);
        data.writeCString(name);
        const status_t err = call(GET_EXTENSION_INDEX, data, &reply);
        *index = err == NO_ERROR ? static_cast<OMX_INDEXTYPE>(reply.readInt32()) : OMX_IndexComponentStartUnused;
        return err;
    }

    // KitKat make surface when codec is set up already, and feed codec from it inside media server
    status_t createInputSurface(sp<IGraphicBufferProducer>* producer) {
        Parcel data, reply;
        begin(&data);
        data.writeInt32(0);
        const status_t err = call(CREATE_INPUT_SURFACE, data, &reply);
        if (err != NO_ERROR) return err;
        *producer = IGraphicBufferProducer::asInterface(reply.readStrongBinder());
        return *producer != nullptr ? NO_ERROR : BAD_VALUE;
    }
    status_t signalEndOfInputStream() {
        Parcel data, reply;
        begin(&data);
        return call(SIGNAL_END_OF_INPUT_STREAM, data, &reply);
    }
    status_t setInternalOption(int32_t type, const void* option, size_t size) {
        Parcel data, reply;
        begin(&data);
        data.writeInt32(0);
        data.writeInt32(size);
        data.write(option, size);
        data.writeInt32(type);
        return call(SET_INTERNAL_OPTION, data, &reply);
    }

    status_t dispatchMessage(const omx_message&) override { return INVALID_OPERATION; }

    // for SoftNode. OMXBuffer allow only this class to look inside
    static sp<IMemory> memoryOf(const OMXBuffer& b) { return b.mBufferType == OMXBuffer::kBufferTypeSharedMem ? b.mMem : nullptr; }
    static void rangeOf(const OMXBuffer& b, OMX_U32* offset, OMX_U32* length) {
        *offset = b.mRangeOffset;
        *length = b.mRangeLength;
    }

private:
    void begin(Parcel* data) const {
        data->writeInterfaceToken(kOmx);
        data->writeUint32(mNode);
    }
    // every answer start with result code
    status_t call(uint32_t code, const Parcel& data, Parcel* reply) const {
        const status_t err = mOmx->transact(code, data, reply);
        return err != NO_ERROR ? err : reply->readInt32();
    }
    // MediaTek OMX_Index.h has OMX_IndexParamVideoVp8 before profile query, so video number after it is one
    // higher (checked in libMtkOmxVenc.so). without this, key frame request would set frame rate
    static OMX_INDEXTYPE kkIndex(OMX_INDEXTYPE index) {
        if (index >= OMX_IndexParamVideoProfileLevelQuerySupported && index <= OMX_IndexConfigVideoNalSize) {
            return static_cast<OMX_INDEXTYPE>(index + 1);
        }
        return index;
    }
    enum : uint32_t { kKkHevc = 0x0600001C, kKkHevcSize = 108 };
    // MediaTek HEVC setting is same as its H.264 one (nPFrames at word 4, profile 14, level 15, picture types 16), profile and
    // level number too. at start it is not set. KitKat ACodec fill it same as setHevc()
    static uint32_t hevcLevel(uint32_t v, bool toKitKat) {
        static const uint32_t kPairs[][2] = {{0x1, 0x1}, {0x20, 0x4}, {0x40, 0x10}, {0x100, 0x40}, {0x200, 0x100},
                {0x800, 0x400}, {0x1000, 0x1000}, {0x4000, 0x4000}, {0x8000, 0x10000}};
        uint32_t best = toKitKat ? 0x1 : OMX_VIDEO_HEVCMainTierLevel1;
        for (const auto& p : kPairs) {
            if ((toKitKat ? p[1] : p[0]) <= v) best = toKitKat ? p[0] : p[1];
        }
        return best;
    }
    status_t getHevc(OMX_VIDEO_PARAM_HEVCTYPE* hevc) const {
        uint32_t kk[kKkHevcSize / 4] = {};
        kk[0] = kKkHevcSize; kk[1] = hevc->nVersion.nVersion; kk[2] = hevc->nPortIndex;
        const status_t err = get(GET_PARAMETER, static_cast<OMX_INDEXTYPE>(kKkHevc), kk, sizeof(kk));
        if (err != NO_ERROR) return err;
        // keep MediaTek profile and level if app does not ask. ACodec write back what it read here
        hevc->eProfile = OMX_VIDEO_HEVCProfileUnknown;
        hevc->eLevel = OMX_VIDEO_HEVCLevelUnknown;
        ALOGI("HEVC encoder: profile %u level 0x%x key frames every %u", kk[14], kk[15], kk[4]);
        hevc->nKeyFrameInterval = kk[4] < 0xffff ? kk[4] + 1 : 0;  // MediaTek start value ~0 = not set
        return NO_ERROR;
    }
    status_t setHevc(const OMX_VIDEO_PARAM_HEVCTYPE* hevc) const {  // same as KitKat ACodec::setupHEVCEncoderParameters
        uint32_t kk[kKkHevcSize / 4] = {};
        kk[0] = kKkHevcSize; kk[1] = hevc->nVersion.nVersion; kk[2] = hevc->nPortIndex;
        status_t err = get(GET_PARAMETER, static_cast<OMX_INDEXTYPE>(kKkHevc), kk, sizeof(kk));
        if (err != NO_ERROR) return err;
        if (hevc->eProfile != OMX_VIDEO_HEVCProfileUnknown) kk[14] = 2;  // Main
        if (hevc->eLevel != OMX_VIDEO_HEVCLevelUnknown) kk[15] = hevcLevel(hevc->eLevel, true);
        kk[10] = kk[11] = kk[12] = kk[13] = 0;  // no UEP, FMO, ASO, redundant slice
        kk[16] = 3;                             // I and P picture
        kk[17] = 1; kk[18] = 0; kk[26] = 0;     // frame only, no MBAFF, loop filter on
        err = set(SET_PARAMETER, static_cast<OMX_INDEXTYPE>(kKkHevc), kk, sizeof(kk));
        if (err != NO_ERROR || hevc->nKeyFrameInterval == 0) return err;
        // key frame distance is sent alone, in seconds
        OMX_INDEXTYPE index;
        int32_t seconds = (hevc->nKeyFrameInterval + mFps - 1) / mFps;
        Parcel data, reply;
        begin(&data);
        data.writeCString("OMX.MTK.index.param.video.EncSetIFrameRate");
        if (call(GET_EXTENSION_INDEX, data, &reply) != NO_ERROR) return NO_ERROR;
        index = static_cast<OMX_INDEXTYPE>(reply.readInt32());
        if (set(SET_CONFIG, index, &seconds, sizeof(seconds)) != NO_ERROR) ALOGW("HEVC: key frame distance not set");
        return NO_ERROR;
    }
    status_t get(uint32_t code, OMX_INDEXTYPE index, void* params, size_t size) const {
        if (code == GET_PARAMETER && index == (OMX_INDEXTYPE)OMX_IndexParamVideoHevc && size >= sizeof(OMX_VIDEO_PARAM_HEVCTYPE)) {
            return getHevc(static_cast<OMX_VIDEO_PARAM_HEVCTYPE*>(params));
        }
        // their HEVC profile number mean other thing, and decoder list is short. ACodec has own table for this
        if (index == OMX_IndexParamVideoProfileLevelQuerySupported && (mHevcCodec || mDecoder)) return INVALID_OPERATION;
        Parcel data, reply;
        begin(&data);
        data.writeInt32(kkIndex(index));
        data.writeInt32(size);
        data.write(params, size);
        const status_t err = call(code, data, &reply);
        if (code == GET_PARAMETER && !mDecoder && index == OMX_IndexParamVideoPortFormat && size >= sizeof(OMX_VIDEO_PARAM_PORTFORMATTYPE)) {
            // MediaTek encoder read only I420. we offer NV12 too (Chromium want it), emptyBuffer() convert it
            OMX_VIDEO_PARAM_PORTFORMATTYPE* f = static_cast<OMX_VIDEO_PARAM_PORTFORMATTYPE*>(params);
            if (f->nPortIndex == 0 && (err != NO_ERROR || f->nIndex == mNv12Index)) {
                if (mNv12Index == ~0u && f->nIndex > 0) mNv12Index = f->nIndex;
                if (f->nIndex != mNv12Index) return err;
                f->eCompressionFormat = OMX_VIDEO_CodingUnused;
                f->eColorFormat = OMX_COLOR_FormatYUV420SemiPlanar;
                return NO_ERROR;
            }
        }
        if (err != NO_ERROR) return err;
        reply.read(params, size);
        renumber(index, params, size, kHevcKitKat, OMX_VIDEO_CodingHEVC);
        if (!mDecoder && index == OMX_IndexParamPortDefinition && size >= sizeof(OMX_PARAM_PORTDEFINITIONTYPE)) {
            OMX_PARAM_PORTDEFINITIONTYPE* def = static_cast<OMX_PARAM_PORTDEFINITIONTYPE*>(params);
            if (def->nPortIndex == 0 && def->eDomain == OMX_PortDomainVideo) {
                mStride = def->format.video.nStride;
                mSlice = def->format.video.nSliceHeight;
                mHeight = def->format.video.nFrameHeight;
                if (mNv12 && def->format.video.eColorFormat == OMX_COLOR_FormatYUV420Planar) {
                    def->format.video.eColorFormat = OMX_COLOR_FormatYUV420SemiPlanar;
                }
            }
        }
        return NO_ERROR;
    }
    status_t set(uint32_t code, OMX_INDEXTYPE index, const void* params, size_t size) const {
        if (code == SET_PARAMETER && index == OMX_IndexParamPortDefinition && size >= sizeof(OMX_PARAM_PORTDEFINITIONTYPE)) {
            const OMX_PARAM_PORTDEFINITIONTYPE* def = static_cast<const OMX_PARAM_PORTDEFINITIONTYPE*>(params);
            if (def->nPortIndex == 0 && def->eDomain == OMX_PortDomainVideo && def->format.video.xFramerate >= 0x10000) {
                mFps = def->format.video.xFramerate >> 16;
            }
            // KitKat's own codec kill whole media server when asked for less or smaller buffers than it need (CHECK in
            // SimpleSoftOMXComponent). Android 10 ask for one buffer when it make video preview, newer codec just say no
            if (mGoogle) {
                OMX_PARAM_PORTDEFINITIONTYPE now = *def;
                if (get(GET_PARAMETER, index, &now, sizeof(now)) != NO_ERROR) return BAD_VALUE;
                if (def->nBufferCountActual < now.nBufferCountMin || def->nBufferSize < now.nBufferSize) {
                    ALOGI("port %u: %u buffers of %u refused, needs %u of %u", (unsigned)def->nPortIndex, (unsigned)def->nBufferCountActual,
                            (unsigned)def->nBufferSize, (unsigned)now.nBufferCountMin, (unsigned)now.nBufferSize);
                    return BAD_VALUE;
                }
            }
        }
        if (code == SET_PARAMETER && index == (OMX_INDEXTYPE)OMX_IndexParamVideoHevc && size >= sizeof(OMX_VIDEO_PARAM_HEVCTYPE)) {
            return setHevc(static_cast<const OMX_VIDEO_PARAM_HEVCTYPE*>(params));
        }
        Parcel data, reply;
        begin(&data);
        data.writeInt32(kkIndex(index));
        data.writeInt32(size);
        std::vector<uint8_t> copy(static_cast<const uint8_t*>(params), static_cast<const uint8_t*>(params) + size);
        renumber(index, copy.data(), size, OMX_VIDEO_CodingHEVC, kHevcKitKat);
        if (code == SET_PARAMETER && !mDecoder) {
            OMX_COLOR_FORMATTYPE* color = nullptr;
            if (index == OMX_IndexParamVideoPortFormat && size >= sizeof(OMX_VIDEO_PARAM_PORTFORMATTYPE)) {
                OMX_VIDEO_PARAM_PORTFORMATTYPE* f = reinterpret_cast<OMX_VIDEO_PARAM_PORTFORMATTYPE*>(copy.data());
                if (f->nPortIndex == 0) color = &f->eColorFormat;
            } else if (index == OMX_IndexParamPortDefinition && size >= sizeof(OMX_PARAM_PORTDEFINITIONTYPE)) {
                OMX_PARAM_PORTDEFINITIONTYPE* def = reinterpret_cast<OMX_PARAM_PORTDEFINITIONTYPE*>(copy.data());
                if (def->nPortIndex == 0 && def->eDomain == OMX_PortDomainVideo) color = &def->format.video.eColorFormat;
            }
            if (color != nullptr) {
                mNv12 = *color == OMX_COLOR_FormatYUV420SemiPlanar;
                ALOGI("encoder input colour 0x%x (index 0x%x)", *color, index);
                if (mNv12) *color = OMX_COLOR_FormatYUV420Planar;
            }
        }
        data.write(copy.data(), size);
        return call(code, data, &reply);
    }
    // HEVC came after KitKat. MediaTek use 15, Android 11
    enum { kHevcKitKat = 15 };
    static void renumber(OMX_INDEXTYPE index, void* params, size_t size, int from, int to) {
        OMX_VIDEO_CODINGTYPE* coding = nullptr;
        if (index == OMX_IndexParamVideoPortFormat && size >= sizeof(OMX_VIDEO_PARAM_PORTFORMATTYPE)) {
            coding = &static_cast<OMX_VIDEO_PARAM_PORTFORMATTYPE*>(params)->eCompressionFormat;
        } else if (index == OMX_IndexParamPortDefinition && size >= sizeof(OMX_PARAM_PORTDEFINITIONTYPE)) {
            OMX_PARAM_PORTDEFINITIONTYPE* def = static_cast<OMX_PARAM_PORTDEFINITIONTYPE*>(params);
            if (def->eDomain == OMX_PortDomainVideo) coding = &def->format.video.eCompressionFormat;
        }
        if (coding != nullptr && *coding == from) *coding = static_cast<OMX_VIDEO_CODINGTYPE>(to);
    }
    bool known(buffer_id buffer) {
        std::lock_guard<std::mutex> l(mLock);
        return mBuffers.count(buffer) != 0;
    }
    // MediaTek HEVC decoder start only when sequence header (SPS) is first. it does not need video header (VPS) or
    // access unit delimiter before it. move the rest to front, return new length
    uint32_t dropVps(buffer_id buffer, uint32_t offset, uint32_t length) {
        sp<IMemory> memory;
        {
            std::lock_guard<std::mutex> l(mLock);
            memory = mBuffers[buffer];
        }
        if (memory == nullptr || memory->pointer() == nullptr || offset > memory->size() || length > memory->size() - offset) {
            return length;
        }
        uint8_t* const start = static_cast<uint8_t*>(memory->pointer()) + offset;
        uint32_t skip = 0;
        for (;;) {
            const uint8_t* p = start + skip;
            const uint32_t left = length - skip;
            if (left < 6 || p[0] != 0 || p[1] != 0) break;
            const uint32_t header = p[2] == 1 ? 3 : (p[2] == 0 && p[3] == 1) ? 4 : 0;
            if (header == 0) break;
            const int type = (p[header] >> 1) & 0x3f;
            if (type != 32 && type != 35) break;
            uint32_t next = header;
            while (next + 3 <= left && !(p[next] == 0 && p[next + 1] == 0 && p[next + 2] == 1)) next++;
            if (next + 3 > left) break;  // nothing after it
            if (p[next - 1] == 0) next--;
            skip += next;
        }
        if (skip == 0) return length;
        memmove(start, start + skip, length - skip);
        return length - skip;
    }
    // NV12 -> I420 in place. NV12 has U and V in turn, MediaTek want all U, then all V
    // in place: app that rewrite only part of reused buffer would find old chroma mixed (no real app seen)
    void toI420(buffer_id buffer, uint32_t offset, uint32_t length) {
        sp<IMemory> memory;
        {
            std::lock_guard<std::mutex> l(mLock);
            memory = mBuffers[buffer];
        }
        const uint32_t stride = mStride, slice = mSlice ? mSlice : mHeight, rows = (slice + 1) / 2;  // plane size is by slice height
        const size_t luma = size_t(stride) * slice, chroma = size_t(stride) * rows;
        if (memory == nullptr || memory->pointer() == nullptr || stride == 0 || offset > memory->size() ||
                length > memory->size() - offset || length < luma + chroma) {
            ALOGW("NV12: not converted (stride %u slice %u height %u, offset %u length %u, memory %zu)", stride, slice, mHeight,
                    offset, length, memory == nullptr ? 0 : memory->size());
            return;
        }
        if (!mNv12Logged) { mNv12Logged = true; ALOGI("NV12 -> I420: stride %u slice %u length %u", stride, slice, length); }
        uint8_t* const uv = static_cast<uint8_t*>(memory->pointer()) + offset + luma;
        mChroma.resize(chroma);
        uint8_t* u = mChroma.data();
        uint8_t* v = u + chroma / 2;
        const uint32_t half = stride / 2;
        for (uint32_t y = 0; y < rows; y++) {
            const uint8_t* src = uv + size_t(y) * stride;
            for (uint32_t x = 0; x < half; x++) { u[x] = src[2 * x]; v[x] = src[2 * x + 1]; }
            u += half; v += half;
        }
        memcpy(uv, mChroma.data(), chroma);
    }
    static void wait(int fenceFd) {  // KitKat codec does not know fence
        if (fenceFd >= 0) sp<Fence>(new Fence(fenceFd))->wait(IOMX::kFenceTimeoutMs);
    }

    const sp<IBinder> mOmx;
    uint32_t mNode;
    const sp<KkObserver> mObserver;
    bool mGraphic[2] = {false, false};
    // KitKat media server use this number as address without check. wrong one kill it for whole phone
    std::mutex mLock;
    std::map<buffer_id, sp<IMemory>> mBuffers;  // with shared memory of input buffer
    const bool mHevc;       // MediaTek HEVC decoder: drop VPS
    const bool mHevcCodec;  // any HEVC codec
    const bool mDecoder;
    const bool mGoogle;  // KitKat's own codec on CPU
    mutable uint32_t mFps = 30;  // of input. need it for key frame distance in seconds
    // NV12 input for encoder (see toI420). layout of input port, last read
    mutable bool mNv12 = false, mNv12Logged = false;
    mutable uint32_t mNv12Index = ~0u, mStride = 0, mSlice = 0, mHeight = 0;
    std::vector<uint8_t> mChroma;
};

namespace {

// what ACodec can ask from running input surface. KitKat know pause, repeat still picture, and end
class KkBufferSource : public BnGraphicBufferSource {
public:
    explicit KkBufferSource(const sp<KkOMXNode>& node) : mNode(node) {}
    binder::Status configure(const sp<IOMXNode>&, int32_t) override { return binder::Status::ok(); }
    binder::Status setSuspend(bool suspend, int64_t) override { return option(0, &suspend, sizeof(suspend)); }
    binder::Status setRepeatPreviousFrameDelayUs(int64_t us) override { return option(1, &us, sizeof(us)); }
    binder::Status setMaxFps(float) override { return ignored("setMaxFps"); }
    binder::Status setTimeLapseConfig(double, double) override { return ignored("setTimeLapseConfig"); }
    binder::Status setStartTimeUs(int64_t) override { return ignored("setStartTimeUs"); }
    binder::Status setStopTimeUs(int64_t) override { return ignored("setStopTimeUs"); }
    binder::Status getStopTimeOffsetUs(int64_t* us) override { *us = 0; return binder::Status::fromStatusT(INVALID_OPERATION); }
    binder::Status setColorAspects(int32_t) override { return binder::Status::ok(); }
    binder::Status setTimeOffsetUs(int64_t) override { return ignored("setTimeOffsetUs"); }
    binder::Status signalEndOfInputStream() override { return binder::Status::fromStatusT(mNode->signalEndOfInputStream()); }

private:
    binder::Status option(int32_t type, const void* data, size_t size) {
        const status_t err = mNode->setInternalOption(type, data, size);
        if (err != NO_ERROR) ALOGW("input surface option %d: error %d", type, err);
        return binder::Status::ok();
    }
    binder::Status ignored(const char* what) { ALOGW("input surface: %s is not possible on KitKat", what); return binder::Status::ok(); }
    const sp<KkOMXNode> mNode;
};

// codec that KitKat does not have, or too old one. Android 10's own, run in process that use it
// only to memory, no graphic buffer. for video, SoftwareRenderer of MediaCodec copy picture to surface
struct { const char* name; const char* role; } const kSoft[] = {
    {"OMX.google.aac.decoder", "audio_decoder.aac"},    // KitKat one does not know xHE-AAC, Instagram reels use it
    {"OMX.google.vp9.decoder", "video_decoder.vp9"},    // reels too. MediaTek one stop after some pictures
    {"OMX.google.opus.decoder", "audio_decoder.opus"},  // voice message of WhatsApp and others
};

bool isSoft(const char* name) {
    for (const auto& s : kSoft) {
        if (strcmp(s.name, name) == 0) return true;
    }
    return false;
}

OMXPluginBase* softPlugin() {
    static OMXPluginBase* const plugin = []() -> OMXPluginBase* {
        void* const lib = dlopen("libstagefright_softomx_plugin.so", RTLD_NOW);
        const auto create = lib != nullptr ? reinterpret_cast<OMXPluginBase* (*)()>(dlsym(lib, "createOMXPlugin")) : nullptr;
        ALOGE_IF(create == nullptr, "Android 10's codecs: %s", dlerror());
        return create != nullptr ? create() : nullptr;
    }();
    return plugin;
}

status_t fromOmx(OMX_ERRORTYPE err) {
    switch (err) {
        case OMX_ErrorNone: return OK;
        case OMX_ErrorUnsupportedSetting:
        case OMX_ErrorUnsupportedIndex: return ERROR_UNSUPPORTED;
        case OMX_ErrorInsufficientResources: return NO_MEMORY;
        case OMX_ErrorInvalidComponentName:
        case OMX_ErrorComponentNotFound: return NAME_NOT_FOUND;
        default: return UNKNOWN_ERROR;
    }
}

class SoftNode : public BnOMXNode {
public:
    explicit SoftNode(const sp<IOMXObserver>& observer) : mObserver(observer) {}
    ~SoftNode() override { freeNode(); }

    status_t init(const char* name) {
        static const OMX_CALLBACKTYPE callbacks = {onEvent, onEmptied, onFilled};
        OMXPluginBase* const plugin = softPlugin();
        if (plugin == nullptr) return NAME_NOT_FOUND;
        const OMX_ERRORTYPE err = plugin->makeComponentInstance(name, &callbacks, this, &mHandle);
        if (err != OMX_ErrorNone) mHandle = nullptr;
        return fromOmx(err);
    }

    // codec must be back in first state, without buffer, before free
    status_t freeNode() override {
        if (mHandle == nullptr || mDying.exchange(true)) return OK;
        OMX_STATETYPE state = OMX_StateInvalid;
        OMX_GetState(mHandle, &state);
        if (state == OMX_StateExecuting || state == OMX_StatePause) {
            OMX_SendCommand(mHandle, OMX_CommandStateSet, OMX_StateIdle, nullptr);
            state = waitFor(OMX_StateIdle);
        }
        if (state == OMX_StateIdle) {
            OMX_SendCommand(mHandle, OMX_CommandStateSet, OMX_StateLoaded, nullptr);
            freeBuffers();
            state = waitFor(OMX_StateLoaded);
        }
        freeBuffers();
        ALOGW_IF(state != OMX_StateLoaded, "software codec ends in state %d", state);
        const OMX_ERRORTYPE err = softPlugin()->destroyComponentInstance(mHandle);
        mHandle = nullptr;
        return fromOmx(err);
    }

    status_t sendCommand(OMX_COMMANDTYPE cmd, OMX_S32 param) override {
        if (mDying) return DEAD_OBJECT;
        return fromOmx(OMX_SendCommand(mHandle, cmd, param, nullptr));
    }
    status_t getParameter(OMX_INDEXTYPE index, void* params, size_t) override {
        if (mDying) return DEAD_OBJECT;
        return fromOmx(OMX_GetParameter(mHandle, index, params));
    }
    status_t setParameter(OMX_INDEXTYPE index, const void* params, size_t) override {
        if (mDying) return DEAD_OBJECT;
        return fromOmx(OMX_SetParameter(mHandle, index, const_cast<void*>(params)));
    }
    status_t getConfig(OMX_INDEXTYPE index, void* params, size_t) override {
        if (mDying || index == static_cast<OMX_INDEXTYPE>(OMX_IndexConfigAndroidVendorExtension)) return ERROR_UNSUPPORTED;
        return fromOmx(OMX_GetConfig(mHandle, index, params));
    }
    status_t setConfig(OMX_INDEXTYPE index, const void* params, size_t) override {
        if (mDying || index == static_cast<OMX_INDEXTYPE>(OMX_IndexConfigAndroidVendorExtension)) return ERROR_UNSUPPORTED;
        return fromOmx(OMX_SetConfig(mHandle, index, const_cast<void*>(params)));
    }
    status_t setPortMode(OMX_U32 port, IOMX::PortMode mode) override {
        if (port > 1) return BAD_VALUE;
        return mode == IOMX::kPortModePresetByteBuffer ? (status_t) OK : INVALID_OPERATION;
    }
    status_t prepareForAdaptivePlayback(OMX_U32, OMX_BOOL, OMX_U32, OMX_U32) override { return INVALID_OPERATION; }
    status_t configureVideoTunnelMode(OMX_U32, OMX_BOOL, OMX_U32, native_handle_t**) override { return INVALID_OPERATION; }
    status_t getGraphicBufferUsage(OMX_U32, OMX_U32*) override { return INVALID_OPERATION; }
    status_t setInputSurface(const sp<IOMXBufferSource>&) override { return INVALID_OPERATION; }
    status_t allocateSecureBuffer(OMX_U32, size_t, buffer_id*, void**, sp<NativeHandle>*) override { return INVALID_OPERATION; }

    status_t useBuffer(OMX_U32 port, const OMXBuffer& buffer, buffer_id* id) override {
        *id = 0;
        if (mDying) return DEAD_OBJECT;
        const sp<IMemory> mem = KkOMXNode::memoryOf(buffer);
        if (mem == nullptr || mem->pointer() == nullptr) return BAD_TYPE;
        OMX_BUFFERHEADERTYPE* header = nullptr;
        const OMX_ERRORTYPE err = OMX_UseBuffer(mHandle, &header, port, nullptr, mem->size(), static_cast<OMX_U8*>(mem->pointer()));
        if (err != OMX_ErrorNone || header == nullptr) return err != OMX_ErrorNone ? fromOmx(err) : UNKNOWN_ERROR;
        std::lock_guard<std::mutex> l(mLock);
        *id = ++mLastId;
        mBuffers[*id] = {header, port, mem};
        return OK;
    }

    status_t freeBuffer(OMX_U32 port, buffer_id id) override {
        if (mDying) return DEAD_OBJECT;
        Buffer b;
        {
            std::lock_guard<std::mutex> l(mLock);
            const auto it = mBuffers.find(id);
            if (it == mBuffers.end() || it->second.port != port) return BAD_VALUE;
            b = it->second;
            mBuffers.erase(it);
        }
        return fromOmx(OMX_FreeBuffer(mHandle, port, b.header));
    }

    status_t fillBuffer(buffer_id id, const OMXBuffer&, int fenceFd) override {
        if (fenceFd >= 0) close(fenceFd);
        OMX_BUFFERHEADERTYPE* const header = find(id, 1);
        if (mDying || header == nullptr) return BAD_VALUE;
        header->nFilledLen = 0;
        header->nOffset = 0;
        header->nFlags = 0;
        return fromOmx(OMX_FillThisBuffer(mHandle, header));
    }

    status_t emptyBuffer(buffer_id id, const OMXBuffer& range, OMX_U32 flags, OMX_TICKS timestamp, int fenceFd) override {
        if (fenceFd >= 0) close(fenceFd);
        OMX_BUFFERHEADERTYPE* const header = find(id, 0);
        OMX_U32 offset, length;
        KkOMXNode::rangeOf(range, &offset, &length);
        if (mDying || header == nullptr || offset > header->nAllocLen || length > header->nAllocLen - offset) return BAD_VALUE;
        header->nOffset = offset;
        header->nFilledLen = length;
        header->nFlags = flags;
        header->nTimeStamp = timestamp;
        return fromOmx(OMX_EmptyThisBuffer(mHandle, header));
    }

    status_t getExtensionIndex(const char* name, OMX_INDEXTYPE* index) override {
        *index = OMX_IndexComponentStartUnused;
        if (mDying) return DEAD_OBJECT;
        return fromOmx(OMX_GetExtensionIndex(mHandle, const_cast<char*>(name), index));
    }

    status_t dispatchMessage(const omx_message&) override { return INVALID_OPERATION; }

private:
    struct Buffer {
        OMX_BUFFERHEADERTYPE* header;
        OMX_U32 port;
        sp<IMemory> mem;
    };

    OMX_STATETYPE waitFor(OMX_STATETYPE wanted) {
        OMX_STATETYPE state = OMX_StateInvalid;
        for (int i = 0; i < 200; i++) {
            if (OMX_GetState(mHandle, &state) != OMX_ErrorNone || state == wanted || state == OMX_StateInvalid) break;
            usleep(5000);
        }
        return state;
    }

    void freeBuffers() {
        std::map<buffer_id, Buffer> all;
        {
            std::lock_guard<std::mutex> l(mLock);
            all.swap(mBuffers);
        }
        for (const auto& b : all) OMX_FreeBuffer(mHandle, b.second.port, b.second.header);
    }

    OMX_BUFFERHEADERTYPE* find(buffer_id id, OMX_U32 port) {
        std::lock_guard<std::mutex> l(mLock);
        const auto it = mBuffers.find(id);
        return it != mBuffers.end() && it->second.port == port ? it->second.header : nullptr;
    }

    buffer_id idOf(const OMX_BUFFERHEADERTYPE* header) {
        std::lock_guard<std::mutex> l(mLock);
        for (const auto& b : mBuffers) {
            if (b.second.header == header) return b.first;
        }
        return 0;
    }

    // codec thread call this. ACodec observer only put message in its queue
    void tell(const omx_message& msg) {
        if (mDying) return;
        std::list<omx_message> messages;
        messages.push_back(msg);
        mObserver->onMessages(messages);
    }

    static OMX_ERRORTYPE onEvent(OMX_HANDLETYPE, OMX_PTR me, OMX_EVENTTYPE event, OMX_U32 data1, OMX_U32 data2, OMX_PTR) {
        omx_message msg;
        msg.type = omx_message::EVENT;
        msg.fenceFd = -1;
        msg.u.event_data.event = event;
        msg.u.event_data.data1 = data1;
        msg.u.event_data.data2 = data2;
        static_cast<SoftNode*>(me)->tell(msg);
        return OMX_ErrorNone;
    }
    static OMX_ERRORTYPE onEmptied(OMX_HANDLETYPE, OMX_PTR me, OMX_BUFFERHEADERTYPE* header) {
        omx_message msg;
        msg.type = omx_message::EMPTY_BUFFER_DONE;
        msg.fenceFd = -1;
        msg.u.buffer_data.buffer = static_cast<SoftNode*>(me)->idOf(header);
        static_cast<SoftNode*>(me)->tell(msg);
        return OMX_ErrorNone;
    }
    static OMX_ERRORTYPE onFilled(OMX_HANDLETYPE, OMX_PTR me, OMX_BUFFERHEADERTYPE* header) {
        omx_message msg;
        msg.type = omx_message::FILL_BUFFER_DONE;
        msg.fenceFd = -1;
        msg.u.extended_buffer_data.buffer = static_cast<SoftNode*>(me)->idOf(header);
        msg.u.extended_buffer_data.range_offset = header->nOffset;
        msg.u.extended_buffer_data.range_length = header->nFilledLen;
        msg.u.extended_buffer_data.flags = header->nFlags;
        msg.u.extended_buffer_data.timestamp = header->nTimeStamp;
        static_cast<SoftNode*>(me)->tell(msg);
        return OMX_ErrorNone;
    }

    const sp<IOMXObserver> mObserver;
    OMX_COMPONENTTYPE* mHandle = nullptr;
    std::atomic<bool> mDying{false};
    std::mutex mLock;
    std::map<buffer_id, Buffer> mBuffers;
    buffer_id mLastId = 0;
};

class KkOMX : public IOMX {
public:
    explicit KkOMX(const sp<IBinder>& remote) : mRemote(remote) {}

    status_t listNodes(List<ComponentInfo>* list) override {
        list->clear();
        Parcel data, reply;
        data.writeInterfaceToken(kOmx);
        const status_t err = mRemote->transact(LIST_NODES, data, &reply);
        if (err != NO_ERROR) return err;
        const int32_t count = reply.readInt32();
        for (int32_t i = 0; i < count && reply.dataAvail() > 0; i++) {
            ComponentInfo info;
            info.mName = reply.readString8();
            const int32_t roles = reply.readInt32();
            for (int32_t j = 0; j < roles && reply.dataAvail() > 0; j++) info.mRoles.push_back(reply.readString8());
            if (!isSoft(info.mName.string())) list->push_back(info);
        }
        for (const auto& s : kSoft) {
            ComponentInfo info;
            info.mName = s.name;
            info.mRoles.push_back(String8(s.role));
            list->push_back(info);
        }
        return NO_ERROR;
    }

    status_t allocateNode(const char* name, const sp<IOMXObserver>& observer, sp<IOMXNode>* node) override {
        if (isSoft(name)) {
            const sp<SoftNode> soft = new SoftNode(observer);
            const status_t err = soft->init(name);
            if (err == OK) *node = soft;
            return err;
        }
        ProcessState::self()->startThreadPool();
        const sp<KkObserver> front = new KkObserver(observer);
        Parcel data, reply;
        data.writeInterfaceToken(kOmx);
        data.writeCString(name);
        data.writeStrongBinder(front);
        status_t err = mRemote->transact(ALLOCATE_NODE, data, &reply);
        if (err == NO_ERROR) err = reply.readInt32();
        if (err != NO_ERROR) return err;
        *node = new KkOMXNode(mRemote, reply.readUint32(), front, name);
        return NO_ERROR;
    }

    status_t createInputSurface(sp<IGraphicBufferProducer>*, sp<IGraphicBufferSource>*) override {
        return INVALID_OPERATION;  // KitKat make one for a node, not alone
    }

private:
    const sp<IBinder> mRemote;
};

}  // namespace

sp<IOMX> omx() {
    static std::mutex lock;
    static sp<IBinder> remote;
    std::lock_guard<std::mutex> l(lock);
    if (remote == nullptr || !remote->isBinderAlive()) {
        remote = nullptr;
        const sp<IBinder> service = mediaPlayerService();
        if (service == nullptr) return nullptr;
        Parcel data, reply;
        data.writeInterfaceToken(String16("android.media.IMediaPlayerService"));
        if (service->transact(GET_OMX, data, &reply) != NO_ERROR) return nullptr;
        remote = reply.readStrongBinder();
        if (remote == nullptr) return nullptr;
    }
    return new KkOMX(remote);
}

// for ACodec. `node` was made by omx()
status_t createInputSurface(const sp<IOMXNode>& node, sp<IGraphicBufferProducer>* producer, sp<IGraphicBufferSource>* source) {
    const sp<KkOMXNode> kk = static_cast<KkOMXNode*>(node.get());
    const status_t err = kk->createInputSurface(producer);
    if (err == NO_ERROR) *source = new KkBufferSource(kk);
    return err;
}

// codec list from our media_codecs.xml, only codec that KitKat media server really has
using hardware::Return;
using hardware::Void;
using hardware::hidl_string;
using hardware::hidl_vec;
using hardware::media::omx::V1_0::IOmx;
using hardware::media::omx::V1_0::IOmxStore;
using hardware::media::omx::V1_0::Status;

class KkOmxStore : public IOmxStore {
public:
    explicit KkOmxStore(const sp<IOMX>& omx) {
        std::set<std::string> present;
        List<IOMX::ComponentInfo> nodes;
        omx->listNodes(&nodes);
        for (const IOMX::ComponentInfo& info : nodes) present.insert(info.mName.string());

        MediaCodecsXmlParser parser;
        parser.parseXmlFilesInSearchDirs({"media_codecs.xml"}, {"/system/etc/compat10"});
        mStatus = parser.getParsingStatus() == OK ? Status::OK : Status::NAME_NOT_FOUND;
        mPrefix = parser.getCommonPrefix();
        std::vector<ServiceAttribute> settings;
        for (const auto& pair : parser.getServiceAttributeMap()) settings.push_back({pair.first, pair.second});
        mSettings = settings;
        std::vector<RoleInfo> roles;
        for (const auto& pair : parser.getRoleMap()) {
            RoleInfo role;
            role.role = pair.first;
            role.type = pair.second.type;
            role.isEncoder = pair.second.isEncoder;
            role.preferPlatformNodes = false;
            std::vector<NodeInfo> list;
            for (const auto& entry : pair.second.nodeList) {
                if (present.count(entry.second.name) == 0) {
                    ALOGI("%s is not on this phone", entry.second.name.c_str());
                    continue;
                }
                NodeInfo node;
                node.name = entry.second.name;
                node.owner = "default";
                std::vector<NodeAttribute> attributes;
                for (const auto& a : entry.second.attributeList) attributes.push_back({a.first, a.second});
                node.attributes = attributes;
                list.push_back(node);
            }
            role.nodes = list;
            roles.push_back(role);
        }
        mRoles = roles;
        ALOGI("%zu codecs in KitKat's media server, %zu roles listed", present.size(), roles.size());
    }

    Return<void> listServiceAttributes(listServiceAttributes_cb cb) override { cb(mStatus, mSettings); return Void(); }
    Return<void> getNodePrefix(getNodePrefix_cb cb) override { cb(mPrefix); return Void(); }
    Return<void> listRoles(listRoles_cb cb) override { cb(mRoles); return Void(); }
    Return<sp<IOmx>> getOmx(const hidl_string&) override { return sp<IOmx>(); }

private:
    Status mStatus;
    hidl_string mPrefix;
    hidl_vec<ServiceAttribute> mSettings;
    hidl_vec<RoleInfo> mRoles;
};

sp<IOmxStore> omxStore() {
    const sp<IOMX> client = omx();
    return client == nullptr ? nullptr : sp<IOmxStore>(new KkOmxStore(client));
}

}  // namespace kitkat
}  // namespace android
