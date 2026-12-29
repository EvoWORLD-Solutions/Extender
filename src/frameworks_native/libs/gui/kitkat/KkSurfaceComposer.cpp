#define LOG_TAG "KkComposer"

#include "KkSurfaceComposer.h"

#include <binder/IInterface.h>
#include <binder/Parcel.h>
#include <gui/IGraphicBufferProducer.h>
#include <gui/IRegionSamplingListener.h>
#include <gui/LayerDebugInfo.h>
#include <gui/LayerState.h>
#include <private/gui/BitTube.h>
#include <ui/DisplayInfo.h>
#include <ui/DisplayStatInfo.h>
#include <ui/HdrCapabilities.h>
#include <utils/Log.h>

#include <algorithm>

namespace android {
namespace kitkat {

namespace {

// KitKat number (checked in phone's BnSurfaceComposer::onTransact)
enum : uint32_t {
    CREATE_CONNECTION = 2,
    CREATE_DISPLAY_EVENT_CONNECTION = 4,
    CREATE_DISPLAY = 5,
    DESTROY_DISPLAY = 6,
    GET_BUILT_IN_DISPLAY = 7,
    SET_TRANSACTION_STATE = 8,
    AUTHENTICATE_SURFACE = 9,
    GET_DISPLAY_INFO = 12,
};
enum : uint32_t { CLIENT_CREATE_SURFACE = 1 };
enum : uint32_t { EVENT_GET_DATA_CHANNEL = 1, EVENT_SET_VSYNC_RATE = 2, EVENT_REQUEST_NEXT_VSYNC = 3 };

// position, z order, size, alpha, matrix, transparent region, flags, layer stack and crop have same
// bits in both. KitKat does not know anything above
constexpr uint64_t kLayerBits = 0x1ff;
constexpr uint32_t kDisplayBits = 0x7;
constexpr PhysicalDisplayId kInternalDisplay = 0;

struct KkDisplayInfo {
    uint32_t w, h;
    float xdpi, ydpi, fps, density;
    uint8_t orientation, secure, reserved[2];
};
static_assert(sizeof(KkDisplayInfo) == 28, "KitKat DisplayInfo");

struct KkEvent {
    uint32_t type, id;
    int64_t timestamp;
    uint32_t value;  // vsync count. for hotplug: connected in first byte
    uint32_t padding;
};
static_assert(sizeof(KkEvent) == 24, "KitKat DisplayEventReceiver::Event");

#define UNSUPPORTED_ONCE(what)                                  \
    do {                                                        \
        static bool logged = false;                             \
        if (!logged) ALOGW("%s: not possible on KitKat", what); \
        logged = true;                                          \
    } while (0)

void writeRect(Parcel& out, const Rect& r) {
    out.writeInt32(r.left);
    out.writeInt32(r.top);
    out.writeInt32(r.right);
    out.writeInt32(r.bottom);
}

// KitKat: byte count, then raw rectangles. if more than one, last one is bounds
void writeRegion(Parcel& out, const Region& region) {
    size_t n = 0;
    const Rect* rects = region.getArray(&n);
    if (n <= 1) {
        out.writeInt32(4 * sizeof(int32_t));
        writeRect(out, region.getBounds());
        return;
    }
    out.writeInt32((n + 1) * 4 * sizeof(int32_t));
    for (size_t i = 0; i < n; i++) writeRect(out, rects[i]);
    writeRect(out, region.getBounds());
}

void writeLayer(Parcel& out, const ComposerState& c, uint32_t what, bool hide) {
    const layer_state_t& s = c.state;
    out.writeStrongBinder(IInterface::asBinder(c.client));
    out.writeStrongBinder(s.surface);
    out.writeInt32(what);
    out.writeFloat(s.x);
    out.writeFloat(s.y);
    out.writeInt32(std::max(s.z, 0));  // unsigned on KitKat, negative value would be on top
    out.writeInt32(s.w);
    out.writeInt32(s.h);
    out.writeInt32(s.layerStack);
    out.writeFloat(s.alpha);
    // KitKat know only "hidden". opaque and secure are fixed when layer is created
    out.writeInt32(hide ? layer_state_t::eLayerHidden : s.flags & layer_state_t::eLayerHidden);
    out.writeInt32(hide ? layer_state_t::eLayerHidden : s.mask & layer_state_t::eLayerHidden);
    // same order on both sides. last two only changed name later, not meaning
    out.write(&s.matrix, sizeof(s.matrix));
    writeRect(out, s.crop_legacy);
    writeRegion(out, s.transparentRegion);
}

class KkSurfaceComposer : public BpInterface<ISurfaceComposer> {
public:
    explicit KkSurfaceComposer(const sp<IBinder>& impl) : BpInterface<ISurfaceComposer>(impl) {}

    sp<ISurfaceComposerClient> createConnection() override {
        return interface_cast<ISurfaceComposerClient>(getBinder(CREATE_CONNECTION));
    }

    sp<IDisplayEventConnection> createDisplayEventConnection(VsyncSource) override {
        return interface_cast<IDisplayEventConnection>(getBinder(CREATE_DISPLAY_EVENT_CONNECTION));
    }

    sp<IBinder> createDisplay(const String8& name, bool secure) override {
        Parcel data, reply;
        data.writeInterfaceToken(ISurfaceComposer::getInterfaceDescriptor());
        data.writeString8(name);
        data.writeInt32(secure);
        if (remote()->transact(CREATE_DISPLAY, data, &reply) != NO_ERROR) return nullptr;
        return reply.readStrongBinder();
    }

    void destroyDisplay(const sp<IBinder>& display) override {
        Parcel data, reply;
        data.writeInterfaceToken(ISurfaceComposer::getInterfaceDescriptor());
        data.writeStrongBinder(display);
        remote()->transact(DESTROY_DISPLAY, data, &reply);
    }

    std::vector<PhysicalDisplayId> getPhysicalDisplayIds() const override { return {kInternalDisplay}; }

    sp<IBinder> getPhysicalDisplayToken(PhysicalDisplayId id) const override {
        Parcel data, reply;
        data.writeInterfaceToken(ISurfaceComposer::getInterfaceDescriptor());
        data.writeInt32(static_cast<int32_t>(id));
        if (remote()->transact(GET_BUILT_IN_DISPLAY, data, &reply) != NO_ERROR) return nullptr;
        return reply.readStrongBinder();
    }

    void setTransactionState(const Vector<ComposerState>& states, const Vector<DisplayState>& displays,
                             uint32_t flags, const sp<IBinder>&, const InputWindowCommands&, int64_t,
                             const client_cache_t&,
                             const std::vector<ListenerCallbacks>& callbacks) override {
        if (!callbacks.empty()) UNSUPPORTED_ONCE("transaction completed callbacks");
        int32_t count = 0;
        Parcel data, reply;
        data.writeInterfaceToken(ISurfaceComposer::getInterfaceDescriptor());
        const size_t countPos = data.dataPosition();
        data.writeInt32(0);
        for (size_t i = 0; i < states.size(); i++) {
            const layer_state_t& s = states[i].state;
            uint32_t what = s.what & kLayerBits;
            // on Android 10, remove layer = "no parent any more". KitKat free it with last handle
            const bool hide = (s.what & layer_state_t::eDestroySurface) ||
                    ((s.what & layer_state_t::eReparent) && s.parentHandleForChild == nullptr);
            if (hide) what |= layer_state_t::eFlagsChanged;
            if ((s.what & ~kLayerBits) && !hide) {
                UNSUPPORTED_ONCE("parents, colours, scaling or buffers in a transaction");
            }
            if (!what) continue;
            writeLayer(data, states[i], what, hide);
            count++;
        }
        const size_t end = data.dataPosition();
        data.setDataPosition(countPos);
        data.writeInt32(count);
        data.setDataPosition(end);

        data.writeInt32(displays.size());
        for (size_t i = 0; i < displays.size(); i++) {
            const DisplayState& d = displays[i];
            data.writeStrongBinder(d.token);
            data.writeStrongBinder(IInterface::asBinder(d.surface));
            data.writeInt32(d.what & kDisplayBits);
            data.writeInt32(d.layerStack);
            data.writeInt32(d.orientation);
            writeRect(data, d.viewport);
            writeRect(data, d.frame);
        }
        data.writeInt32(flags & (eSynchronous | eAnimation));
        if (!count && displays.isEmpty()) return;
        const status_t err = remote()->transact(SET_TRANSACTION_STATE, data, &reply);
        ALOGE_IF(err != NO_ERROR, "setTransactionState failed: %d", err);
    }

    void bootFinished() override { UNSUPPORTED_ONCE("bootFinished"); }  // KitKat system do this

    bool authenticateSurfaceTexture(const sp<IGraphicBufferProducer>& producer) const override {
        Parcel data, reply;
        data.writeInterfaceToken(ISurfaceComposer::getInterfaceDescriptor());
        data.writeStrongBinder(IInterface::asBinder(producer));
        return remote()->transact(AUTHENTICATE_SURFACE, data, &reply) == NO_ERROR && reply.readInt32() != 0;
    }

    status_t getSupportedFrameTimestamps(std::vector<FrameEvent>* out) const override {
        if (!out) return UNEXPECTED_NULL;
        out->clear();
        return NO_ERROR;
    }

    void setPowerMode(const sp<IBinder>&, int) override { UNSUPPORTED_ONCE("setPowerMode"); }

    status_t getDisplayConfigs(const sp<IBinder>& display, Vector<DisplayInfo>* configs) override {
        if (!configs) return UNEXPECTED_NULL;
        Parcel data, reply;
        data.writeInterfaceToken(ISurfaceComposer::getInterfaceDescriptor());
        data.writeStrongBinder(display);
        status_t err = remote()->transact(GET_DISPLAY_INFO, data, &reply);
        KkDisplayInfo k = {};
        if (err == NO_ERROR) err = reply.read(&k, sizeof(k));
        if (err == NO_ERROR) err = reply.readInt32();
        if (err != NO_ERROR) return err;
        DisplayInfo info;
        info.w = info.viewportW = k.w;
        info.h = info.viewportH = k.h;
        info.xdpi = k.xdpi;
        info.ydpi = k.ydpi;
        info.fps = k.fps;
        info.density = k.density;
        info.orientation = k.orientation;
        info.secure = k.secure;
        info.appVsyncOffset = 0;
        info.presentationDeadline = k.fps > 0 ? static_cast<nsecs_t>(1e9 / k.fps) : 16666667;
        configs->clear();
        configs->add(info);
        return NO_ERROR;
    }

    status_t getDisplayStats(const sp<IBinder>&, DisplayStatInfo*) override { return INVALID_OPERATION; }
    int getActiveConfig(const sp<IBinder>&) override { return 0; }
    status_t setActiveConfig(const sp<IBinder>&, int id) override { return id == 0 ? NO_ERROR : BAD_VALUE; }

    status_t getDisplayColorModes(const sp<IBinder>&, Vector<ui::ColorMode>* out) override {
        if (!out) return UNEXPECTED_NULL;
        out->clear();
        out->add(ui::ColorMode::NATIVE);
        return NO_ERROR;
    }
    status_t getDisplayNativePrimaries(const sp<IBinder>&, ui::DisplayPrimaries&) override {
        return INVALID_OPERATION;
    }
    ui::ColorMode getActiveColorMode(const sp<IBinder>&) override { return ui::ColorMode::NATIVE; }
    status_t setActiveColorMode(const sp<IBinder>&, ui::ColorMode mode) override {
        return mode == ui::ColorMode::NATIVE ? NO_ERROR : BAD_VALUE;
    }

    // KitKat draw screenshot into buffer queue, does not return buffer. app can not take it anyway
    status_t captureScreen(const sp<IBinder>&, sp<GraphicBuffer>*, bool&, const ui::Dataspace,
                           const ui::PixelFormat, Rect, uint32_t, uint32_t, bool, Rotation, bool) override {
        UNSUPPORTED_ONCE("captureScreen");
        return INVALID_OPERATION;
    }
    status_t captureScreen(uint64_t, ui::Dataspace*, sp<GraphicBuffer>*) override {
        UNSUPPORTED_ONCE("captureScreen");
        return INVALID_OPERATION;
    }
    status_t captureLayers(const sp<IBinder>&, sp<GraphicBuffer>*, const ui::Dataspace, const ui::PixelFormat,
                           const Rect&, const std::unordered_set<sp<IBinder>, SpHash<IBinder>>&, float,
                           bool) override {
        UNSUPPORTED_ONCE("captureLayers");
        return INVALID_OPERATION;
    }

    status_t clearAnimationFrameStats() override { return INVALID_OPERATION; }
    status_t getAnimationFrameStats(FrameStats*) const override { return INVALID_OPERATION; }
    status_t getHdrCapabilities(const sp<IBinder>&, HdrCapabilities* out) const override {
        if (!out) return UNEXPECTED_NULL;
        *out = HdrCapabilities();
        return NO_ERROR;
    }
    status_t enableVSyncInjections(bool) override { return INVALID_OPERATION; }
    status_t injectVSync(nsecs_t) override { return INVALID_OPERATION; }
    status_t getLayerDebugInfo(std::vector<LayerDebugInfo>*) override { return INVALID_OPERATION; }
    status_t getColorManagement(bool* out) const override { return setFalse(out); }
    status_t getCompositionPreference(ui::Dataspace* dataspace, ui::PixelFormat* format,
                                      ui::Dataspace* wideDataspace, ui::PixelFormat* wideFormat) const override {
        *dataspace = *wideDataspace = ui::Dataspace::V0_SRGB;
        *format = *wideFormat = ui::PixelFormat::RGBA_8888;
        return NO_ERROR;
    }
    status_t getDisplayedContentSamplingAttributes(const sp<IBinder>&, ui::PixelFormat*, ui::Dataspace*,
                                                   uint8_t*) const override {
        return INVALID_OPERATION;
    }
    status_t setDisplayContentSamplingEnabled(const sp<IBinder>&, bool, uint8_t, uint64_t) const override {
        return INVALID_OPERATION;
    }
    status_t getDisplayedContentSample(const sp<IBinder>&, uint64_t, uint64_t,
                                       DisplayedFrameStats*) const override {
        return INVALID_OPERATION;
    }
    status_t getProtectedContentSupport(bool* out) const override { return setFalse(out); }
    status_t isWideColorDisplay(const sp<IBinder>&, bool* out) const override { return setFalse(out); }
    status_t addRegionSamplingListener(const Rect&, const sp<IBinder>&,
                                       const sp<IRegionSamplingListener>&) override {
        return INVALID_OPERATION;
    }
    status_t removeRegionSamplingListener(const sp<IRegionSamplingListener>&) override {
        return INVALID_OPERATION;
    }
    status_t setAllowedDisplayConfigs(const sp<IBinder>&, const std::vector<int32_t>&) override {
        return INVALID_OPERATION;
    }
    status_t getAllowedDisplayConfigs(const sp<IBinder>&, std::vector<int32_t>* out) override {
        if (!out) return UNEXPECTED_NULL;
        *out = {0};
        return NO_ERROR;
    }
    status_t getDisplayBrightnessSupport(const sp<IBinder>&, bool* out) const override { return setFalse(out); }
    status_t setDisplayBrightness(const sp<IBinder>&, float) const override { return INVALID_OPERATION; }
    status_t notifyPowerHint(int32_t) override { return INVALID_OPERATION; }

private:
    static status_t setFalse(bool* out) {
        if (!out) return UNEXPECTED_NULL;
        *out = false;
        return NO_ERROR;
    }

    sp<IBinder> getBinder(uint32_t code) {
        Parcel data, reply;
        data.writeInterfaceToken(ISurfaceComposer::getInterfaceDescriptor());
        const status_t err = remote()->transact(code, data, &reply);
        if (err != NO_ERROR) {
            ALOGW("call %u failed: %d", code, err);  // for example app can not call createConnection
            return nullptr;
        }
        return reply.readStrongBinder();
    }
};

class KkSurfaceComposerClient : public BpInterface<ISurfaceComposerClient> {
public:
    explicit KkSurfaceComposerClient(const sp<IBinder>& impl) : BpInterface<ISurfaceComposerClient>(impl) {}

    status_t createSurface(const String8& name, uint32_t w, uint32_t h, PixelFormat format, uint32_t flags,
                           const sp<IBinder>& parent, LayerMetadata, sp<IBinder>* handle,
                           sp<IGraphicBufferProducer>* gbp) override {
        const uint32_t type = flags & eFXSurfaceMask;
        if (type != eFXSurfaceBufferQueue && type != eFXSurfaceColor) {
            ALOGW("%s: KitKat has no layer type %#x", name.string(), type);
            return INVALID_OPERATION;
        }
        if (parent != nullptr) UNSUPPORTED_ONCE("child layers (made as top level layers)");
        Parcel data, reply;
        data.writeInterfaceToken(ISurfaceComposerClient::getInterfaceDescriptor());
        data.writeString8(name);
        data.writeInt32(w);
        data.writeInt32(h);
        data.writeInt32(format);
        data.writeInt32(flags & ~eCursorWindow);
        const status_t err = remote()->transact(CLIENT_CREATE_SURFACE, data, &reply);
        if (err != NO_ERROR) return err;
        *handle = reply.readStrongBinder();
        *gbp = interface_cast<IGraphicBufferProducer>(reply.readStrongBinder());
        return reply.readInt32();
    }

    status_t createWithSurfaceParent(const String8& name, uint32_t w, uint32_t h, PixelFormat format,
                                     uint32_t flags, const sp<IGraphicBufferProducer>&, LayerMetadata metadata,
                                     sp<IBinder>* handle, sp<IGraphicBufferProducer>* gbp) override {
        UNSUPPORTED_ONCE("child layers (made as top level layers)");
        return createSurface(name, w, h, format, flags, nullptr, std::move(metadata), handle, gbp);
    }

    status_t clearLayerFrameStats(const sp<IBinder>&) const override { return INVALID_OPERATION; }
    status_t getLayerFrameStats(const sp<IBinder>&, FrameStats*) const override { return INVALID_OPERATION; }
};

class KkDisplayEventConnection : public BpInterface<IDisplayEventConnection> {
public:
    explicit KkDisplayEventConnection(const sp<IBinder>& impl) : BpInterface<IDisplayEventConnection>(impl) {}

    status_t stealReceiveChannel(gui::BitTube* out) override {
        Parcel data, reply;
        data.writeInterfaceToken(IDisplayEventConnection::getInterfaceDescriptor());
        const status_t err = remote()->transact(EVENT_GET_DATA_CHANNEL, data, &reply);
        return err != NO_ERROR ? err : out->readFromParcel(&reply);
    }

    status_t setVsyncRate(uint32_t count) override {
        Parcel data, reply;
        data.writeInterfaceToken(IDisplayEventConnection::getInterfaceDescriptor());
        data.writeInt32(count);
        return remote()->transact(EVENT_SET_VSYNC_RATE, data, &reply);
    }

    void requestNextVsync() override {
        Parcel data, reply;
        data.writeInterfaceToken(IDisplayEventConnection::getInterfaceDescriptor());
        remote()->transact(EVENT_REQUEST_NEXT_VSYNC, data, &reply, IBinder::FLAG_ONEWAY);
    }
};

}  // namespace

sp<ISurfaceComposer> makeComposer(const sp<IBinder>& binder) {
    return new KkSurfaceComposer(binder);
}

sp<ISurfaceComposerClient> makeComposerClient(const sp<IBinder>& binder) {
    return new KkSurfaceComposerClient(binder);
}

sp<IDisplayEventConnection> makeEventConnection(const sp<IBinder>& binder) {
    return new KkDisplayEventConnection(binder);
}

ssize_t readEvents(gui::BitTube* tube, DisplayEventReceiver::Event* events, size_t count) {
    KkEvent in[32];
    const ssize_t n = gui::BitTube::recvObjects(tube, in, std::min<size_t>(count, 32));
    for (ssize_t i = 0; i < n; i++) {
        DisplayEventReceiver::Event& e = events[i];
        e = {};
        e.header.type = in[i].type;  // 'vsyn' and 'plug' are same number
        e.header.displayId = in[i].id;
        e.header.timestamp = in[i].timestamp;
        if (in[i].type == DisplayEventReceiver::DISPLAY_EVENT_HOTPLUG) {
            e.hotplug.connected = (in[i].value & 0xff) != 0;
        } else {
            e.vsync.count = in[i].value;
        }
    }
    return n;
}

}  // namespace kitkat
}  // namespace android
