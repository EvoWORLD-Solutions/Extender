#!/usr/bin/env python3
"""put KitKat translators into frameworks/native. run once in ~/aosp10/frameworks/native"""
def sub(path, *pairs):
    s = open(path).read()
    for a, b in pairs:
        assert s.count(a) == 1, (path, s.count(a), a)
        s = s.replace(a, b)
    open(path, 'w').write(s)

sub('libs/binder/Parcel.cpp',
    ("""    updateWorkSourceRequestHeaderPosition();
    writeInt32(threadState->shouldPropagateWorkSource() ?
            threadState->getCallingWorkSourceUid() : IPCThreadState::kUnsetWorkSource);
""", """    // compat10: KitKat's header has no work source. Both sides of every call in this tree leave it out.
"""),
    ("""    // WorkSource.
    updateWorkSourceRequestHeaderPosition();
    int32_t workSource = readInt32();
    threadState->setCallingWorkSourceUidWithoutPropagation(workSource);
""", """    // compat10: no work source in the header, see writeInterfaceToken()
    threadState->setCallingWorkSourceUidWithoutPropagation(IPCThreadState::kUnsetWorkSource);
"""))

sub('libs/ui/Android.bp', ('        "HdrCapabilities.cpp",\n', '        "HdrCapabilities.cpp",\n        "kitkat/KkGralloc.cpp",\n'))
sub('libs/ui/GraphicBufferMapper.cpp',
    ('#include <system/graphics.h>\n', '#include <system/graphics.h>\n\n#include "kitkat/KkGralloc.h"\n'),
    ("GraphicBufferMapper::GraphicBufferMapper() {\n", """GraphicBufferMapper::GraphicBufferMapper() {
    if (KkGrallocMapper::wanted()) {  // compat10
        mMapper = std::make_unique<const KkGrallocMapper>();
        mMapperVersion = Version::GRALLOC_2;
        LOG_ALWAYS_FATAL_IF(!mMapper->isLoaded(), "KitKat gralloc is missing");
        return;
    }
"""),
    ("void GraphicBufferMapper::preloadHal() {\n", """void GraphicBufferMapper::preloadHal() {
    if (KkGrallocMapper::wanted()) return;  // compat10
"""))
sub('libs/ui/GraphicBufferAllocator.cpp',
    ('#include <ui/GraphicBufferMapper.h>\n', '#include <ui/GraphicBufferMapper.h>\n\n#include "kitkat/KkGralloc.h"\n'),
    ("GraphicBufferAllocator::GraphicBufferAllocator() : mMapper(GraphicBufferMapper::getInstance()) {\n",
     """GraphicBufferAllocator::GraphicBufferAllocator() : mMapper(GraphicBufferMapper::getInstance()) {
    if (KkGrallocMapper::wanted()) {  // compat10
        mAllocator = std::make_unique<const KkGrallocAllocator>(
                reinterpret_cast<const KkGrallocMapper&>(mMapper.getGrallocMapper()));
        LOG_ALWAYS_FATAL_IF(!mAllocator->isLoaded(), "KitKat gralloc cannot allocate");
        return;
    }
"""))

sub('libs/gui/Android.bp', ('        "IProducerListener.cpp",\n', '        "IProducerListener.cpp",\n        "kitkat/KkGraphicBufferProducer.cpp",\n        "kitkat/KkSurfaceComposer.cpp",\n'))
p = 'libs/gui/IGraphicBufferProducer.cpp'
s = open(p).read()
i = s.index('namespace android {')
s = s[:i] + '#include "kitkat/KkGraphicBufferProducer.h"\n\n' + s[i:]
a = 'IMPLEMENT_HYBRID_META_INTERFACE(GraphicBufferProducer,\n        "android.gui.IGraphicBufferProducer");\n'
assert s.count(a) == 1
s = s.replace(a, '''// compat10: IMPLEMENT_HYBRID_META_INTERFACE written out, because asInterface() must recognise KitKat's queues.
IGraphicBufferProducer::HalVariant IGraphicBufferProducer::getHalVariant() const {
    return HalVariant{std::in_place_index<0>};
}
size_t IGraphicBufferProducer::getHalIndex() const {
    return getHalVariant().index();
}
constexpr uint32_t IGraphicBufferProducer::sGetHalTokenTransactionCode;
const ::android::String16 IGraphicBufferProducer::descriptor("android.gui.IGraphicBufferProducer");
const ::android::String16& IGraphicBufferProducer::getInterfaceDescriptor() const {
    return IGraphicBufferProducer::descriptor;
}
sp<IGraphicBufferProducer> IGraphicBufferProducer::asInterface(const sp<IBinder>& obj) {
    if (obj == nullptr) return nullptr;
    sp<IGraphicBufferProducer> intr = static_cast<IGraphicBufferProducer*>(
            obj->queryLocalInterface(IGraphicBufferProducer::descriptor).get());
    if (intr == nullptr) {
        if (kitkat::isKitKatProducer(obj)) {
            intr = kitkat::makeProducer(obj);
        } else {
            intr = new HpGraphicBufferProducer(obj);
        }
    }
    return intr;
}
IGraphicBufferProducer::IGraphicBufferProducer() { }
IGraphicBufferProducer::~IGraphicBufferProducer() { }
''')
j = s.index('status_t BnGraphicBufferProducer::onTransact(')
k = s.index('    switch(code) {\n', j)
s = s[:k] + '''    if (code == kitkat::kProbeCode) {  // compat10
        reply->writeUint32(kitkat::kProbeReply);
        return NO_ERROR;
    }
''' + s[k:]
open(p, 'w').write(s)

def replace_client(path, cls, iface, make, end):
    """take out Android 10 client class, asInterface() return ours (kitkat/KkSurfaceComposer.h)"""
    s = open(path).read()
    i, j = s.index('class ' + cls + ' : public'), s.index(end)
    descriptor = end[end.index('"') + 1:end.rindex('"')]
    s = (s[:i] + '// compat10: ' + cls + ' is replaced by kitkat/KkSurfaceComposer.cpp\n' +
         'const ::android::String16 %s::descriptor("%s");\n' % (iface, descriptor) +
         'const ::android::String16& %s::getInterfaceDescriptor() const { return %s::descriptor; }\n' % (iface, iface) +
         'sp<%s> %s::asInterface(const sp<IBinder>& obj) {\n' % (iface, iface) +
         '    if (obj == nullptr) return nullptr;\n' +
         '    sp<%s> intr = static_cast<%s*>(obj->queryLocalInterface(%s::descriptor).get());\n' % (iface, iface, iface) +
         '    return intr != nullptr ? intr : kitkat::%s(obj);\n}\n' % make +
         '%s::%s() { }\n%s::~%s() { }\n' % (iface, iface, iface, iface) + s[j + len(end):])
    k = s.index('namespace android {')
    s = s[:k] + '#include "kitkat/KkSurfaceComposer.h"\n\n' + s[k:]
    open(path, 'w').write(s)

replace_client('libs/gui/ISurfaceComposer.cpp', 'BpSurfaceComposer', 'ISurfaceComposer', 'makeComposer',
    'IMPLEMENT_META_INTERFACE(SurfaceComposer, "android.ui.ISurfaceComposer");')
replace_client('libs/gui/ISurfaceComposerClient.cpp', 'BpSurfaceComposerClient', 'ISurfaceComposerClient', 'makeComposerClient',
    'IMPLEMENT_META_INTERFACE(SurfaceComposerClient, "android.ui.ISurfaceComposerClient");')
replace_client('libs/gui/IDisplayEventConnection.cpp', 'BpDisplayEventConnection', 'IDisplayEventConnection', 'makeEventConnection',
    'IMPLEMENT_META_INTERFACE(DisplayEventConnection, "android.gui.DisplayEventConnection");')
sub('libs/gui/DisplayEventReceiver.cpp',
    ('#include <private/gui/BitTube.h>\n', '#include <private/gui/BitTube.h>\n\n#include "kitkat/KkSurfaceComposer.h"\n'),
    ('    return gui::BitTube::recvObjects(dataChannel, events, count);\n',
     '    return kitkat::readEvents(dataChannel, events, count);  // compat10\n'))
# services: same rule as ServiceManager.java (patch_zygote.py). KitKat service has other call number
sub('libs/binder/IServiceManager.cpp',
    ('class BpServiceManager : public BpInterface<IServiceManager>\n', '''// compat10: services native code may reach on KitKat. All others do not exist until they have a translator.
// "permission" has same call. media.player and media.extractor are our own processes (patch_media.py), KitKat ones keep their name
static String16 kkName(const String16& name) {
    if (name == String16("media.player") || name == String16("media.extractor")) {
        String16 ours("compat10.");
        ours.append(name);
        return ours;
    }
    return name;
}

static bool isTranslated(const String16& name) {
    const String8 n(name);
    if (n == "permission" || n == "SurfaceFlinger" || n == "sensorservice" || n == "mobile" ||
            n == "media.audio_flinger" || n == "media.audio_policy" || n == "media.camera" || strncmp(n.string(), "compat10.", 9) == 0) return true;
    ALOGW("compat10: no translator for service %s", n.string());
    return false;
}

class BpServiceManager : public BpInterface<IServiceManager>
'''),
    ('        sp<IBinder> svc = checkService(name);\n        if (svc != nullptr) return svc;\n',
     '        if (!isTranslated(kkName(name))) return nullptr;\n        sp<IBinder> svc = checkService(name);\n        if (svc != nullptr) return svc;\n'),
    ('        Parcel data, reply;\n        data.writeInterfaceToken(IServiceManager::getInterfaceDescriptor());\n        data.writeString16(name);\n        remote()->transact(CHECK_SERVICE_TRANSACTION',
     '        if (!isTranslated(kkName(name))) return nullptr;\n        Parcel data, reply;\n        data.writeInterfaceToken(IServiceManager::getInterfaceDescriptor());\n        data.writeString16(kkName(name));\n        remote()->transact(CHECK_SERVICE_TRANSACTION'),
    ('                                bool allowIsolated, int dumpsysPriority) {\n        Parcel data, reply;\n        data.writeInterfaceToken(IServiceManager::getInterfaceDescriptor());\n        data.writeString16(name);\n',
     '                                bool allowIsolated, int dumpsysPriority) {\n        // Our own services only: a name of KitKat\'s would replace it for the whole phone\n'
     '        if (strncmp(String8(kkName(name)).string(), "compat10.", 9) != 0) return PERMISSION_DENIED;\n        Parcel data, reply;\n        data.writeInterfaceToken(IServiceManager::getInterfaceDescriptor());\n        data.writeString16(kkName(name));\n'))
print('PATCH_NATIVE_OK')

# compat10: window buffer is sent as plain binder, KitKat has no marker before it
p = 'libs/gui/IGraphicBufferProducer.cpp'
s = open(p).read()
a = """    status_t res = OK;
    res = parcel->writeUint32(USE_BUFFER_QUEUE);
    if (res != NO_ERROR) {
        ALOGE("exportToParcel: Cannot write magic, res=%d.", res);
        return res;
    }

"""
assert s.count(a) == 1
s = s.replace(a, '')
a = """        status_t res = OK;
        res = parcel->writeUint32(IGraphicBufferProducer::USE_BUFFER_QUEUE);
        if (res != NO_ERROR) return res;
"""
assert s.count(a) == 1
s = s.replace(a, '')
i = s.index('sp<IGraphicBufferProducer> IGraphicBufferProducer::createFromParcel(const Parcel* parcel) {')
j = s.index('\n}\n', i)
s = s[:i] + """sp<IGraphicBufferProducer> IGraphicBufferProducer::createFromParcel(const Parcel* parcel) {
    sp<IBinder> binder;
    if (parcel->readNullableStrongBinder(&binder) != NO_ERROR) {
        ALOGE("createFromParcel: Can't read strong binder.");
        return nullptr;
    }
    return interface_cast<IGraphicBufferProducer>(binder);""" + s[j:]
open(p, 'w').write(s)

# compat10: touch and key come direct from KitKat input dispatcher, in its message format
sub('include/input/InputTransport.h',
    ("    int mFd = -1;\n\n    sp<IBinder> mToken = nullptr;\n",
     "    int mFd = -1;\n    bool mKitKat = false;  // compat10: the other end is KitKat's system_server\n\n"
     "    sp<IBinder> mToken = nullptr;\n"))
sub('libs/input/InputTransport.cpp',
    ('namespace android {\n', """namespace android {

// compat10: KitKat InputMessage. Android 10 added display, action button and classification, and has room
// for 30 axes, not 14. "finished" message did not change. event is also sent: to KitKat keyboard
namespace kitkat {
struct Coords {
    uint64_t bits;
    float values[14];
};
struct Message {
    uint32_t type;
    uint32_t padding;
    union {
        struct {
            uint32_t seq;
            nsecs_t eventTime __attribute__((aligned(8)));
            int32_t deviceId, source, action, flags, keyCode, scanCode, metaState, repeatCount;
            nsecs_t downTime __attribute__((aligned(8)));
        } key;
        struct {
            uint32_t seq;
            nsecs_t eventTime __attribute__((aligned(8)));
            int32_t deviceId, source, action, flags, metaState, buttonState, edgeFlags;
            nsecs_t downTime __attribute__((aligned(8)));
            float xOffset, yOffset, xPrecision, yPrecision;
            uint32_t pointerCount;
            struct {
                PointerProperties properties;
                Coords coords;
            } pointers[16] __attribute__((aligned(8)));
        } motion;
    } __attribute__((aligned(8)));
};
static_assert(sizeof(Coords) == 64 && sizeof(PointerProperties) == 8, "KitKat's pointer is 72 bytes");
static_assert(sizeof(Message::key) == 56, "KitKat key message");
static_assert(offsetof(Message, motion.downTime) == 56 && offsetof(Message, motion.pointers) == 88,
              "KitKat motion message");

// Like recv(): the size of the message in Android 10's format, 0 at the end, -1 for errno; 1 for a bad message.
static ssize_t receive(int fd, InputMessage* out) {
    Message in;
    const ssize_t size = ::recv(fd, &in, sizeof(in), MSG_DONTWAIT);
    if (size <= 0) return size;
    memset(out, 0, sizeof(*out));
    out->header.type = in.type;
    if (in.type == InputMessage::TYPE_KEY && size_t(size) == 8 + sizeof(in.key)) {
        InputMessage::Body::Key& k = out->body.key;
        k.seq = in.key.seq;
        k.eventTime = in.key.eventTime;
        k.deviceId = in.key.deviceId;
        k.source = in.key.source;
        k.displayId = ADISPLAY_ID_DEFAULT;
        k.action = in.key.action;
        k.flags = in.key.flags;
        k.keyCode = in.key.keyCode;
        k.scanCode = in.key.scanCode;
        k.metaState = in.key.metaState;
        k.repeatCount = in.key.repeatCount;
        k.downTime = in.key.downTime;
        return out->size();
    }
    if (in.type == InputMessage::TYPE_FINISHED && size == 16) {
        memcpy(&out->body, &in.key, 8);
        return out->size();
    }
    if (in.type != InputMessage::TYPE_MOTION || size_t(size) < offsetof(Message, motion.pointers)) return 1;
    const uint32_t count = in.motion.pointerCount;
    if (count < 1 || count > MAX_POINTERS || count > 16 ||
        size_t(size) != offsetof(Message, motion.pointers) + count * sizeof(in.motion.pointers[0])) {
        return 1;
    }
    InputMessage::Body::Motion& m = out->body.motion;
    m.seq = in.motion.seq;
    m.eventTime = in.motion.eventTime;
    m.deviceId = in.motion.deviceId;
    m.source = in.motion.source;
    m.displayId = ADISPLAY_ID_DEFAULT;
    m.action = in.motion.action;
    m.flags = in.motion.flags;
    m.metaState = in.motion.metaState;
    m.buttonState = in.motion.buttonState;
    m.classification = MotionClassification::NONE;
    m.edgeFlags = in.motion.edgeFlags;
    m.downTime = in.motion.downTime;
    m.xOffset = in.motion.xOffset;
    m.yOffset = in.motion.yOffset;
    m.xPrecision = in.motion.xPrecision;
    m.yPrecision = in.motion.yPrecision;
    m.pointerCount = count;
    for (uint32_t i = 0; i < count; i++) {
        const Coords& c = in.motion.pointers[i].coords;
        if (__builtin_popcountll(c.bits) > 14) return 1;
        m.pointers[i].properties.copyFrom(in.motion.pointers[i].properties);
        // KitKat marks axis n with bit n, Android 10 counts from the highest bit. The values have the same order.
        m.pointers[i].coords.bits = __builtin_bitreverse64(c.bits);
        memcpy(m.pointers[i].coords.values, c.values, sizeof(c.values));
    }
    return out->size();
}

// Like send(), but returns the size in Android 10's format when everything was sent.
static ssize_t send(int fd, const InputMessage& in) {
    Message out;
    memset(&out, 0, sizeof(out));
    out.type = in.header.type;
    size_t size;
    if (in.header.type == InputMessage::TYPE_KEY) {
        const InputMessage::Body::Key& k = in.body.key;
        out.key.seq = k.seq;
        out.key.eventTime = k.eventTime;
        out.key.deviceId = k.deviceId;
        out.key.source = k.source;
        out.key.action = k.action;
        out.key.flags = k.flags;
        out.key.keyCode = k.keyCode;
        out.key.scanCode = k.scanCode;
        out.key.metaState = k.metaState;
        out.key.repeatCount = k.repeatCount;
        out.key.downTime = k.downTime;
        size = 8 + sizeof(out.key);
    } else {
        const InputMessage::Body::Motion& m = in.body.motion;
        out.motion.seq = m.seq;
        out.motion.eventTime = m.eventTime;
        out.motion.deviceId = m.deviceId;
        out.motion.source = m.source;
        out.motion.action = m.action;
        out.motion.flags = m.flags;
        out.motion.metaState = m.metaState;
        out.motion.buttonState = m.buttonState;
        out.motion.edgeFlags = m.edgeFlags;
        out.motion.downTime = m.downTime;
        out.motion.xOffset = m.xOffset;
        out.motion.yOffset = m.yOffset;
        out.motion.xPrecision = m.xPrecision;
        out.motion.yPrecision = m.yPrecision;
        out.motion.pointerCount = m.pointerCount;
        for (uint32_t i = 0; i < m.pointerCount; i++) {
            out.motion.pointers[i].properties.copyFrom(m.pointers[i].properties);
            Coords& c = out.motion.pointers[i].coords;
            c.bits = __builtin_bitreverse64(m.pointers[i].coords.bits);
            const int n = __builtin_popcountll(c.bits);
            if (n > 14) {
                errno = EINVAL;
                return -1;
            }
            memcpy(c.values, m.pointers[i].coords.values, n * sizeof(float));
        }
        size = offsetof(Message, motion.pointers) + m.pointerCount * sizeof(out.motion.pointers[0]);
    }
    const ssize_t sent = ::send(fd, &out, size, MSG_DONTWAIT | MSG_NOSIGNAL);
    return sent == ssize_t(size) ? ssize_t(in.size()) : sent < 0 ? -1 : 0;
}
} // namespace kitkat
"""),
    ('        nWrite = ::send(mFd, &cleanMsg, msgLength, MSG_DONTWAIT | MSG_NOSIGNAL);\n',
     '        nWrite = mKitKat && msg->header.type != InputMessage::TYPE_FINISHED ? kitkat::send(mFd, cleanMsg)\n'
     '                : ::send(mFd, &cleanMsg, msgLength, MSG_DONTWAIT | MSG_NOSIGNAL);\n'),
    ('        nRead = ::recv(mFd, msg, sizeof(InputMessage), MSG_DONTWAIT);\n',
     '        nRead = mKitKat ? kitkat::receive(mFd, msg) : ::recv(mFd, msg, sizeof(InputMessage), MSG_DONTWAIT);\n'),
    ("""    int fd = ::dup(getFd());
    return fd >= 0 ? new InputChannel(getName(), fd) : nullptr;
""", """    int fd = ::dup(getFd());
    if (fd < 0) return nullptr;
    sp<InputChannel> channel = new InputChannel(getName(), fd);
    channel->mKitKat = mKitKat;
    return channel;
"""),
    ("""    mToken = from.readStrongBinder();

    int rawFd = from.readFileDescriptor();
""", """    // compat10: KitKat sends the socket right after the name, Android 10 a token in between
    const size_t start = from.dataPosition();
    int rawFd = from.readFileDescriptor();
    mKitKat = rawFd >= 0;
    if (!mKitKat) {
        from.setDataPosition(start);
        mToken = from.readStrongBinder();
        rawFd = from.readFileDescriptor();
    }
"""))
sub('libs/input/KeyCharacterMap.cpp',
    ('            int32_t replacementKeyCode = parcel->readInt32();\n',
     "            int32_t replacementKeyCode = 0;  // compat10: not in KitKat's format\n"),
    ('            parcel->writeInt32(behavior->replacementKeyCode);\n', ''))
# compat10: PowerVR driver of phone collect eglWaitSync entries (2 each) until next submit, then copy them without
# check into table of 32. up to 7 own entries and 2 for each shared texture are there too. Chromium wait often
# enough to overflow it (endless loop or crash in RGXKickTA). tools/patch_gles.py add function that return the number
sub('opengl/libs/EGL/egl_platform_entries.cpp',
    ('#include <condition_variable>\n', '#include <atomic>\n#include <condition_variable>\n'),
    ("""// NOTE: EGLSyncKHR and EGLSync are identical, no need to templatize
template <typename AttrType, typename FuncType>
EGLSyncKHR eglCreateSyncTmpl(""", """// compat10: which context waits on the GPU for a sync, see kkWaitDone
static std::mutex gKkWaitLock;
static std::unordered_map<EGLSyncKHR, EGLContext>& kkWaits() {
    static auto* waits = new std::unordered_map<EGLSyncKHR, EGLContext>();
    return *waits;
}
// Fences the app has deleted before the GPU reached them. The driver would free them at once, but the GPU still writes its "done"
// into the freed slot. A new fence in that slot then looks finished too early, is freed while a submit still refers to it, and
// the GPU ends up writing to address 0, which stops its firmware until a reboot. So they are deleted once the GPU is done.
static std::unordered_map<EGLSyncKHR, EGLDisplay>& kkLateSyncs() {
    static auto* syncs = new std::unordered_map<EGLSyncKHR, EGLDisplay>();
    return *syncs;
}
static bool kkUnfinished(EGLDisplay dpy, EGLSyncKHR sync) {
    egl_connection_t* const cnx = &gEGLImpl;
    EGLint value = 0;
    if (!cnx->egl.eglGetSyncAttribKHR ||
        !cnx->egl.eglGetSyncAttribKHR(dpy, sync, EGL_SYNC_STATUS_KHR, &value) || value == EGL_SIGNALED_KHR) return false;
    return cnx->egl.eglGetSyncAttribKHR(dpy, sync, EGL_SYNC_TYPE_KHR, &value) && value == EGL_SYNC_FENCE_KHR;
}
// Called with the lock held
static void kkDeleteFinished() {
    auto& late = kkLateSyncs();
    for (auto it = late.begin(); it != late.end();) {
        if (kkUnfinished(it->second, it->first)) { ++it; continue; }
        gEGLImpl.egl.eglDestroySyncKHR(it->second, it->first);
        it = late.erase(it);
    }
}
static void kkNewSync(EGLSyncKHR sync) {
    std::lock_guard<std::mutex> lock(gKkWaitLock);
    kkWaits().erase(sync);
    kkLateSyncs().erase(sync);  // the driver itself had freed it (eglTerminate)
    kkDeleteFinished();
}
// True if the deletion is put off
static bool kkDeleteLater(EGLDisplay dpy, EGLSyncKHR sync) {
    std::lock_guard<std::mutex> lock(gKkWaitLock);
    kkWaits().erase(sync);
    const bool later = kkLateSyncs().count(sync) == 0 && kkUnfinished(dpy, sync);
    if (later) {
        kkLateSyncs().emplace(sync, dpy);
        static int count = 0;
        if (++count <= 3 || count % 1000 == 0) ALOGI("compat10: %d fences deleted before the GPU reached them, %zu waiting",
                                                     count, kkLateSyncs().size());
    }
    kkDeleteFinished();
    return later;
}
// A new context may get the same address
static void kkForgetContext(EGLContext ctx) {
    std::lock_guard<std::mutex> lock(gKkWaitLock);
    for (auto& wait : kkWaits()) if (wait.second == ctx) wait.second = EGL_NO_CONTEXT;
}

// NOTE: EGLSyncKHR and EGLSync are identical, no need to templatize
template <typename AttrType, typename FuncType>
EGLSyncKHR eglCreateSyncTmpl("""),
    ('        result = eglCreateSyncFunc(dp->disp.dpy, type, attrib_list);\n',
     '        result = eglCreateSyncFunc(dp->disp.dpy, type, attrib_list);\n        kkNewSync(result);\n'),
    ('        result = eglDestroySyncFunc(dp->disp.dpy, sync);\n',
     '        if (kkDeleteLater(dp->disp.dpy, sync)) return EGL_TRUE;\n        result = eglDestroySyncFunc(dp->disp.dpy, sync);\n'),
    ('EGLBoolean eglDestroyContextImpl(EGLDisplay dpy, EGLContext ctx)\n{',
     'static void kkForgetContext(EGLContext ctx);\n\nEGLBoolean eglDestroyContextImpl(EGLDisplay dpy, EGLContext ctx)\n{'),
    ('    if (result == EGL_TRUE) {\n        _c.terminate();\n    }\n    return result;\n}\n\nEGLBoolean eglMakeCurrentImpl',
     '    if (result == EGL_TRUE) {\n        kkForgetContext(ctx);\n        _c.terminate();\n    }\n    return result;\n}\n\nEGLBoolean eglMakeCurrentImpl'),
    ("""// Need to template function type because return type is different
template <typename ReturnType, typename FuncType>
ReturnType eglWaitSyncTmpl(""", """static int kkPendingWaits(egl_connection_t* cnx) {
    typedef int (*PendingWaits)();
    static const PendingWaits count = [cnx]() -> PendingWaits {
        gl_hooks_t* hooks = cnx->hooks[egl_connection_t::GLESv2_INDEX];
        const uintptr_t base = hooks ? uintptr_t(hooks->gl.glFlush) - 0x2a5f1 : 1;
        if (base & 0xfff || memcmp(reinterpret_cast<void*>(base + 0x88ff0), "KKW1", 4)) {
            ALOGW("compat10: unknown or unpatched GLES driver");
            return nullptr;
        }
        return reinterpret_cast<PendingWaits>(base + 0x88ff5);
    }();
    return count ? count() : 0;
}

// True if the sync needs no GPU wait any more. Two limits of the driver make us wait on the CPU instead:
// - its queue is nearly full (see above)
// - another context already waits for this sync. The driver numbers the waits of a sync and frees it when the highest number is
//   reached. If the contexts submit in another order, the first one's queue still points at the freed sync: the GPU then writes
//   to address 0 and its firmware stops until a reboot. So only one context may have a GPU wait for a sync
static bool kkWaitDone(egl_connection_t* cnx, EGLDisplay dpy, EGLSyncKHR sync) {
    EGLint value = 0;
    if (!cnx->egl.eglGetSyncAttribKHR || !cnx->egl.eglClientWaitSyncKHR ||
        !cnx->egl.eglGetSyncAttribKHR(dpy, sync, EGL_SYNC_STATUS_KHR, &value)) return false;
    if (value == EGL_SIGNALED_KHR) return true;
    // Android's fence files are copied for each wait, so none of this concerns them
    if (cnx->egl.eglGetSyncAttribKHR(dpy, sync, EGL_SYNC_TYPE_KHR, &value) &&
        value == EGL_SYNC_NATIVE_FENCE_ANDROID) return false;
    const EGLContext ctx = egl_tls_t::getContext();
    if (ctx == EGL_NO_CONTEXT) return false;  // the driver reports the error
    bool first;
    {
        std::lock_guard<std::mutex> lock(gKkWaitLock);
        auto added = kkWaits().emplace(sync, ctx);
        first = added.second;
        if (!first && added.first->second == ctx) return true;  // this context's later work is already held back
    }
    if (first && kkPendingWaits(cnx) < 8) return false;
    if (!first) {
        static std::atomic<int> count{0};
        const int n = ++count;
        if (n <= 5 || n % 100 == 0) ALOGI("compat10: sync %p waited for by a second context (%d so far)", sync, n);
    }
    if (cnx->egl.eglClientWaitSyncKHR(dpy, sync, 0, EGL_FOREVER_KHR) == EGL_CONDITION_SATISFIED_KHR) return true;
    ALOGE("compat10: waiting for sync %p failed", sync);
    return !first;  // never a second GPU wait
}

// Need to template function type because return type is different
template <typename ReturnType, typename FuncType>
ReturnType eglWaitSyncTmpl("""),
    ("""    if (cnx->dso && eglWaitSyncFunc) {
""", """    if (cnx->dso && eglWaitSyncFunc) {
        if (kkWaitDone(cnx, dp->disp.dpy, sync)) return EGL_TRUE;
"""))
# compat10: PowerVR driver of phone say it has GL_EXT_texture_rg, but refuse plain names GL_RED and GL_RG (tested with
# compat10_gltest red). Chromium glyph texture use them, so all text was missing. exact names work, and extension
# leave choice of exact format to driver anyway
sub('opengl/libs/EGL/Loader.cpp',
    ("""void Loader::initialize_api(void* dso, egl_connection_t* cnx, uint32_t mask) {
""", """#include <algorithm>
#include <atomic>
#include <ctype.h>
#include <dlfcn.h>
#include <string>
#include <type_traits>
#include <vector>
static decltype(gl_hooks_t::gl_t::glTexImage2D) sTexImage2D;
static decltype(gl_hooks_t::gl_t::glCopyTexImage2D) sCopyTexImage2D;

static GLenum kkExactFormat(GLenum format, GLenum type) {
    const bool rg = format == 0x8227 /* GL_RG */;
    if (!rg && format != 0x1903 /* GL_RED */) return format;
    switch (type) {
        case GL_UNSIGNED_BYTE: return rg ? 0x822B : 0x8229;   // RG8, R8
        case 0x140B:                                          // half float, in OpenGL ES 3
        case 0x8D61: return rg ? 0x822F : 0x822D;             // and in OES_texture_half_float: RG16F, R16F
        case GL_FLOAT: return rg ? 0x8230 : 0x822E;           // RG32F, R32F
    }
    return format;
}

static void kkTexImage2D(GLenum target, GLint level, GLint internalformat, GLsizei width, GLsizei height, GLint border,
                         GLenum format, GLenum type, const void* pixels) {
    sTexImage2D(target, level, kkExactFormat(internalformat, type), width, height, border, format, type, pixels);
}

static void kkCopyTexImage2D(GLenum target, GLint level, GLenum internalformat, GLint x, GLint y, GLsizei width,
                             GLsizei height, GLint border) {
    sCopyTexImage2D(target, level, kkExactFormat(internalformat, GL_UNSIGNED_BYTE), x, y, width, height, border);
}

// Video textures (GL_TEXTURE_EXTERNAL_OES): the driver knows only the filters and clamping and answers GL_INVALID_ENUM to the ES 3 settings,
// which Android 10's Skia always sets and hwui then ends the app for. At their normal values they change nothing: left out
static void (*sTexParameteri)(GLenum, GLenum, GLint);
static void (*sTexParameterf)(GLenum, GLenum, GLfloat);

static bool kkNothingToDo(GLenum target, GLenum pname, GLint value) {
    if (target != 0x8D65 /* GL_TEXTURE_EXTERNAL_OES */) return false;
    switch (pname) {
        case 0x813A: return value <= 0;      // GL_TEXTURE_MIN_LOD; there is only level 0
        case 0x813B: return value >= 0;      // GL_TEXTURE_MAX_LOD
        case 0x813C: return value == 0;      // GL_TEXTURE_BASE_LEVEL
        case 0x813D: return value >= 0;      // GL_TEXTURE_MAX_LEVEL
        case 0x8E42: return value == 0x1903;  // GL_TEXTURE_SWIZZLE_R, GL_RED
        case 0x8E43: return value == 0x1904;
        case 0x8E44: return value == 0x1905;
        // GL_ONE = the picture is opaque (Bolt's map). hwui draws such pictures without blending, so their alpha does not matter
        case 0x8E45: return value == 0x1906 || value == GL_ONE;
        case 0x884C: return value == 0;      // GL_TEXTURE_COMPARE_MODE, GL_NONE
        default: return false;
    }
}

static void kkTexParameteri(GLenum target, GLenum pname, GLint value) {
    if (!kkNothingToDo(target, pname, value)) sTexParameteri(target, pname, value);
}

static void kkTexParameterf(GLenum target, GLenum pname, GLfloat value) {
    if (!kkNothingToDo(target, pname, static_cast<GLint>(value))) sTexParameterf(target, pname, value);
}

// Apps say little when the driver refuses something (black effects, missing pictures). When they ask and the answer is "failed",
// the reason goes to the log too. Nothing is checked that the app does not ask for itself.
static decltype(gl_hooks_t::gl_t::glGetShaderiv) sGetShaderiv;
static decltype(gl_hooks_t::gl_t::glGetProgramiv) sGetProgramiv;
static decltype(gl_hooks_t::gl_t::glCheckFramebufferStatus) sCheckFramebufferStatus;
static decltype(gl_hooks_t::gl_t::glGetError) sGetError;
static const gl_hooks_t::gl_t* sGl;

static bool kkTell(int limit, std::atomic<int>& count) { return count.load() < limit && ++count <= limit; }

// Video textures (camera, video) in "#version 300 es" programs need GL_OES_EGL_image_external_essl3, which this driver lacks: it refuses
// the program and the picture stays black (Instagram's camera effects). Tested (compat10_gltest essl3): the same driver takes such a
// program with the older directive GL_OES_EGL_image_external and texture2D() on the video sampler, and draws every pixel right.
// So that is what it gets: the directive is renamed, and texture()/textureProj() on samplerExternalOES names become texture2D()/
// texture2DProj(). Other programs are passed on untouched.
static decltype(gl_hooks_t::gl_t::glShaderSource) sShaderSource;

static bool kkWordChar(char c) { return isalnum(static_cast<unsigned char>(c)) || c == '_'; }

static std::string kkWord(const std::string& s, size_t& i) {
    while (i < s.size() && isspace(static_cast<unsigned char>(s[i]))) i++;
    const size_t start = i;
    while (i < s.size() && kkWordChar(s[i])) i++;
    return s.substr(start, i - start);
}

static bool kkEssl3(std::string& s) {
    static const char kExt[] = "GL_OES_EGL_image_external_essl3";
    size_t at = s.find(kExt);
    if (at == std::string::npos) return false;
    for (; at != std::string::npos; at = s.find(kExt, at)) s.erase(at + sizeof(kExt) - 7, 6);  // drop "_essl3"
    std::vector<std::string> names;  // every name declared as samplerExternalOES: uniforms and function parameters
    for (size_t i = s.find("samplerExternalOES"); i != std::string::npos; i = s.find("samplerExternalOES", i)) {
        i += 18;
        if (i < s.size() && kkWordChar(s[i])) continue;
        size_t j = i;
        for (;;) {
            const std::string name = kkWord(s, j);
            if (name.empty()) break;
            names.push_back(name);
            while (j < s.size() && isspace(static_cast<unsigned char>(s[j]))) j++;
            if (j < s.size() && s[j] == '[') { while (j < s.size() && s[j] != ']') j++; if (j < s.size()) j++; }
            while (j < s.size() && isspace(static_cast<unsigned char>(s[j]))) j++;
            if (j >= s.size() || s[j] != ',') break;
            const size_t k = j + 1;
            size_t probe = k;
            const std::string next = kkWord(s, probe);
            if (next.empty() || next == "in" || next == "const" || next == "lowp" || next == "mediump" || next == "highp"
                    || next.find("sampler") == 0 || next.find("vec") != std::string::npos || next == "float" || next == "int") break;
            j = k;  // "uniform samplerExternalOES a, b;"
        }
    }
    std::string out;
    out.reserve(s.size() + 64);
    for (size_t i = 0; i < s.size();) {
        if (!kkWordChar(s[i]) || (i > 0 && kkWordChar(s[i - 1]))) { out += s[i++]; continue; }
        size_t j = i;
        const std::string word = kkWord(s, j);
        const bool proj = word == "textureProj";
        if (word == "texture" || proj) {
            size_t k = j;
            while (k < s.size() && isspace(static_cast<unsigned char>(s[k]))) k++;
            if (k < s.size() && s[k] == '(') {
                size_t m = k + 1;
                const std::string arg = kkWord(s, m);
                while (m < s.size() && isspace(static_cast<unsigned char>(s[m]))) m++;
                if (m < s.size() && (s[m] == ',' || s[m] == '[')
                        && std::find(names.begin(), names.end(), arg) != names.end()) {
                    out += proj ? "texture2DProj" : "texture2D";
                    i = j;
                    continue;
                }
            }
        }
        out += word;
        i = j;
    }
    s.swap(out);
    return true;
}

static void kkShaderSource(GLuint shader, GLsizei count, const GLchar* const* string, const GLint* length) {
    if (count <= 0 || !string) { sShaderSource(shader, count, string, length); return; }
    bool has = false;
    std::string s;
    for (GLsizei i = 0; i < count; i++) {
        if (!string[i]) continue;
        if (length && length[i] >= 0) s.append(string[i], length[i]); else s.append(string[i]);
    }
    has = s.find("GL_OES_EGL_image_external_essl3") != std::string::npos;
    if (!has || !kkEssl3(s)) { sShaderSource(shader, count, string, length); return; }
    static std::atomic<int> told{0};
    if (kkTell(3, told)) ALOGI("compat10: video texture program rewritten for the driver (essl3)");
    const GLchar* one = s.c_str();
    sShaderSource(shader, 1, &one, nullptr);
}

static void kkGetShaderiv(GLuint shader, GLenum pname, GLint* params) {
    sGetShaderiv(shader, pname, params);
    static std::atomic<int> count{0};
    if (pname != GL_COMPILE_STATUS || !params || *params != GL_FALSE || !kkTell(6, count)) return;
    std::vector<char> text(6000);
    sGl->glGetShaderInfoLog(shader, 1000, nullptr, text.data());
    ALOGE("compat10: shader refused: %s", text.data());
    text[0] = 0;
    sGl->glGetShaderSource(shader, text.size(), nullptr, text.data());
    char* rest = nullptr;
    for (char* line = strtok_r(text.data(), "\\n", &rest); line; line = strtok_r(nullptr, "\\n", &rest)) ALOGE("compat10: | %s", line);
}

static void kkGetProgramiv(GLuint program, GLenum pname, GLint* params) {
    sGetProgramiv(program, pname, params);
    static std::atomic<int> count{0};
    if (pname != GL_LINK_STATUS || !params || *params != GL_FALSE || !kkTell(6, count)) return;
    char text[1000] = "";
    sGl->glGetProgramInfoLog(program, sizeof(text), nullptr, text);
    ALOGE("compat10: program refused: %s", text);
}

static GLenum kkCheckFramebufferStatus(GLenum target) {
    const GLenum r = sCheckFramebufferStatus(target);
    static std::atomic<int> count{0};
    if (r != GL_FRAMEBUFFER_COMPLETE && kkTell(20, count)) ALOGE("compat10: framebuffer not usable: 0x%x", r);
    return r;
}

// Test tool, compat10.glcheck=1 in compat10.prop: asks the driver after every call and names the one it refused. Slow, so normally off
static thread_local GLenum sFound;

static GLenum kkGetError() {
    GLenum r = sFound;  // taken by the tool, the app still gets it
    sFound = GL_NO_ERROR;
    if (r == GL_NO_ERROR) r = sGetError();
    static std::atomic<int> count{0};
    if (r != GL_NO_ERROR && kkTell(20, count)) ALOGE("compat10: the app was told GL error 0x%x", r);
    return r;
}

template <typename T, typename std::enable_if<std::is_floating_point<T>::value, int>::type = 0>
static void kkPut(std::string& s, T v) { s += " " + std::to_string(v); }
template <typename T, typename std::enable_if<std::is_integral<T>::value, int>::type = 0>
static void kkPut(std::string& s, T v) {
    char t[24];
    snprintf(t, sizeof(t), " 0x%llx", static_cast<unsigned long long>(v));
    s += t;
}
template <typename T, typename std::enable_if<std::is_pointer<T>::value, int>::type = 0>
static void kkPut(std::string& s, T v) { s += v ? " pointer" : " null"; }

template <typename... A>
static void kkRefused(const char* name, void* caller, A... a) {
    const GLenum e = sGetError();
    if (e == GL_NO_ERROR) return;
    if (sFound == GL_NO_ERROR) sFound = e;
    static std::atomic<int> count{0};
    if (!kkTell(60, count)) return;
    std::string args;
    int unused[] = {0, (kkPut(args, a), 0)...};
    (void)unused;
    Dl_info at = {};
    dladdr(caller, &at);
    ALOGE("compat10: glcheck: 0x%x from %s%s, called by %s", e, name, args.c_str(), at.dli_fname ? at.dli_fname : "?");
}

template <size_t I, typename F> struct KkCheck;
template <size_t I, typename R, typename... A> struct KkCheck<I, R(A...)> {
    static R (*real)(A...);
    static const char* name;
    static R call(A... a) {
        const R r = real(a...);
        kkRefused(name, __builtin_return_address(0), a...);
        return r;
    }
};
template <size_t I, typename... A> struct KkCheck<I, void(A...)> {
    static void (*real)(A...);
    static const char* name;
    static void call(A... a) {
        real(a...);
        kkRefused(name, __builtin_return_address(0), a...);
    }
};
template <size_t I, typename R, typename... A> R (*KkCheck<I, R(A...)>::real)(A...);
template <size_t I, typename R, typename... A> const char* KkCheck<I, R(A...)>::name;
template <size_t I, typename... A> void (*KkCheck<I, void(A...)>::real)(A...);
template <size_t I, typename... A> const char* KkCheck<I, void(A...)>::name;

template <typename C, typename F>
static void kkCheckOne(F& entry, const char* name) {
    if (!entry || entry == C::call || !strcmp(name, "glGetError")
            || reinterpret_cast<void*>(entry) == reinterpret_cast<void*>(gl_unimplemented)) return;
    C::real = entry;
    C::name = name;
    entry = C::call;
}

static void kkCheckAll(gl_hooks_t::gl_t& gl) {
#define GL_ENTRY(_r, _api, ...) kkCheckOne<KkCheck<offsetof(gl_hooks_t::gl_t, _api), _r(__VA_ARGS__)>>(gl._api, #_api);
#include "../entries.in"
#undef GL_ENTRY
    ALOGI("compat10: glcheck on");
}

void Loader::initialize_api(void* dso, egl_connection_t* cnx, uint32_t mask) {
"""),
    ("""                &cnx->hooks[egl_connection_t::GLESv2_INDEX]->gl,
            getProcAddress);
    }
}
""", """                &cnx->hooks[egl_connection_t::GLESv2_INDEX]->gl,
            getProcAddress);
        auto& gl = cnx->hooks[egl_connection_t::GLESv2_INDEX]->gl;
        if (gl.glTexImage2D && gl.glTexImage2D != kkTexImage2D) {
            sTexImage2D = gl.glTexImage2D;
            gl.glTexImage2D = kkTexImage2D;
        }
        if (gl.glCopyTexImage2D && gl.glCopyTexImage2D != kkCopyTexImage2D) {
            sCopyTexImage2D = gl.glCopyTexImage2D;
            gl.glCopyTexImage2D = kkCopyTexImage2D;
        }
        if (gl.glTexParameteri && gl.glTexParameteri != kkTexParameteri) {
            sTexParameteri = gl.glTexParameteri;
            gl.glTexParameteri = kkTexParameteri;
        }
        sGl = &gl;
        if (gl.glGetShaderiv && gl.glGetShaderiv != kkGetShaderiv) {
            sGetShaderiv = gl.glGetShaderiv;
            gl.glGetShaderiv = kkGetShaderiv;
        }
        if (gl.glGetProgramiv && gl.glGetProgramiv != kkGetProgramiv) {
            sGetProgramiv = gl.glGetProgramiv;
            gl.glGetProgramiv = kkGetProgramiv;
        }
        if (gl.glCheckFramebufferStatus && gl.glCheckFramebufferStatus != kkCheckFramebufferStatus) {
            sCheckFramebufferStatus = gl.glCheckFramebufferStatus;
            gl.glCheckFramebufferStatus = kkCheckFramebufferStatus;
        }
        if (gl.glShaderSource && gl.glShaderSource != kkShaderSource) {
            sShaderSource = gl.glShaderSource;
            gl.glShaderSource = kkShaderSource;
        }
        if (gl.glGetError && gl.glGetError != kkGetError) {
            sGetError = gl.glGetError;
            gl.glGetError = kkGetError;
        }
        if (gl.glTexParameterf && gl.glTexParameterf != kkTexParameterf) {
            sTexParameterf = gl.glTexParameterf;
            gl.glTexParameterf = kkTexParameterf;
        }
        if (property_get_bool("compat10.glcheck", false)) kkCheckAll(gl);
    }
}
"""))
print('native patched')

# EGL 1.4 and reset notification: Android refuse newer (KHR) name of attribute, then Chromium (ANGLE) go
# back to OpenGL ES 2. PowerVR driver know it by older (EXT) name, values are same
def es3():
    path = 'opengl/libs/EGL/egl_platform_entries.cpp'
    t = open(path, encoding='utf-8').read()
    a = """                if (attr == EGL_CONTEXT_OPENGL_RESET_NOTIFICATION_STRATEGY_KHR) {
                    // We are GL ES context with EGL 1.4, this is an invalid
                    // attribute
                    return setError(EGL_BAD_ATTRIBUTE, EGL_NO_CONTEXT);
                }
            };
        }
        EGLContext context = cnx->egl.eglCreateContext(
                dp->disp.dpy, config, share_list, attrib_list);
"""
    b = """                kkAttributes.push_back(
                        attr == EGL_CONTEXT_OPENGL_RESET_NOTIFICATION_STRATEGY_KHR
                        ? EGL_CONTEXT_OPENGL_RESET_NOTIFICATION_STRATEGY_EXT : attr);
                kkAttributes.push_back(value);
                kkResetStrategy |= attr == EGL_CONTEXT_OPENGL_RESET_NOTIFICATION_STRATEGY_KHR;
            };
            kkAttributes.push_back(EGL_NONE);
        }
        EGLContext context = cnx->egl.eglCreateContext(
                dp->disp.dpy, config, share_list,
                kkResetStrategy ? kkAttributes.data() : attrib_list);
        if (context == EGL_NO_CONTEXT && kkResetStrategy) {
            // Not together with the other attributes: better a context without reset notification than none
            ALOGW("compat10: context without reset notification (0x%x)", cnx->egl.eglGetError());
            for (size_t i = 0; i + 1 < kkAttributes.size();) {
                if (kkAttributes[i] == EGL_CONTEXT_OPENGL_RESET_NOTIFICATION_STRATEGY_EXT
                        || kkAttributes[i] == EGL_CONTEXT_OPENGL_ROBUST_ACCESS_EXT) {
                    kkAttributes.erase(kkAttributes.begin() + i, kkAttributes.begin() + i + 2);
                } else {
                    i += 2;
                }
            }
            context = cnx->egl.eglCreateContext(dp->disp.dpy, config, share_list, kkAttributes.data());
        }
"""
    assert t.count(a) == 1
    t = t.replace(a, b)
    a = "        if (attrib_list && (cnx->driverVersion < EGL_MAKE_VERSION(1, 5, 0))) {\n"
    i = t.index("EGLContext eglCreateContextImpl(")
    j = t.index(a, i)
    t = t[:j] + "        std::vector<EGLint> kkAttributes;  // compat10\n        bool kkResetStrategy = false;\n" + t[j:]
    if '#include <vector>' not in t:
        t = t.replace('#include <unordered_map>\n', '#include <unordered_map>\n#include <vector>\n', 1)
    assert '#include <vector>' in t
    open(path, 'w', encoding='utf-8').write(t)


es3()

# compat10: motion sensor. KitKat call has no package name, sensor has no flags
p = 'libs/sensor/ISensorServer.cpp'
s = open(p).read()
def cut(s, start, body):
    i = s.index(start); a = s.index('{', i); b = s.index('\n    }\n', a)
    return s[:a] + '{' + body + s[b:]
s = s.replace('        data.writeString16(opPackageName);\n        remote()->transact(GET_SENSOR_LIST', '        remote()->transact(GET_SENSOR_LIST', 1)
s = s.replace('        data.writeString8(packageName);\n        data.writeInt32(mode);\n        data.writeString16(opPackageName);\n', '        if (mode != 0) return nullptr;\n', 1)
s = cut(s, 'virtual Vector<Sensor> getDynamicSensorList', ' return Vector<Sensor>();')
s = cut(s, 'virtual int isDataInjectionEnabled()', ' return 0;')
s = cut(s, 'virtual sp<ISensorEventConnection> createSensorDirectConnection', ' return nullptr;')
s = cut(s, 'virtual int setOperationParameter', ' return INVALID_OPERATION;')
s = '#pragma clang diagnostic ignored "-Wunused-parameter"\n' + s
open(p, 'w').write(s)
p = 'libs/sensor/Sensor.cpp'
s = open(p).read()
a = '    if (!unflattenString8(buffer, size, mStringType)) {'
assert s.count(a) == 1
s = s.replace(a, """    if (size < sizeof(uint32_t)) {  // compat10: KitKat stops here
        static const struct { int type; const char* name; uint32_t flags; } kTypes[] = {
            {1, "accelerometer", 0}, {2, "magnetic_field", 0}, {3, "orientation", 0}, {4, "gyroscope", 0},
            {5, "light", SENSOR_FLAG_ON_CHANGE_MODE}, {6, "pressure", 0},
            {8, "proximity", SENSOR_FLAG_ON_CHANGE_MODE | SENSOR_FLAG_WAKE_UP}, {9, "gravity", 0},
            {10, "linear_acceleration", 0}, {11, "rotation_vector", 0},
            {12, "relative_humidity", SENSOR_FLAG_ON_CHANGE_MODE}, {13, "ambient_temperature", SENSOR_FLAG_ON_CHANGE_MODE},
            {14, "magnetic_field_uncalibrated", 0}, {15, "game_rotation_vector", 0}, {16, "gyroscope_uncalibrated", 0},
            {17, "significant_motion", SENSOR_FLAG_ONE_SHOT_MODE | SENSOR_FLAG_WAKE_UP},
            {18, "step_detector", SENSOR_FLAG_SPECIAL_REPORTING_MODE}, {19, "step_counter", SENSOR_FLAG_ON_CHANGE_MODE},
            {20, "geomagnetic_rotation_vector", 0}};
        mRequiredPermissionRuntime = false;
        mRequiredAppOp = 0;
        mMaxDelay = 0;
        mFlags = 0;
        for (const auto& t : kTypes) {
            if (t.type != mType) continue;
            mStringType = String8("android.sensor.") + t.name;
            mFlags = t.flags;
        }
        return NO_ERROR;
    }
""" + a)
open(p, 'w').write(s)

# compat10: shared memory (sound buffer, camera frame) use 32 bit numbers on KitKat
p = 'libs/binder/IMemory.cpp'
s = open(p).read()
import re
s, n = re.subn(r'\b(read|write)(Int|Uint)64\b', r'\1\g<2>32', s)
assert n == 8, n
open(p, 'w').write(s)

# each queued picture get new number in last reserved word of buffer. video converter beside GPU driver
# (src/compat10/kkshim/guiext.cpp) see by it that known buffer has new picture. same process only, others see 0
sub('libs/gui/Surface.cpp',
    ('    ALOGV("Surface::queueBuffer");\n    Mutex::Autolock lock(mMutex);\n',
     '    ALOGV("Surface::queueBuffer");\n    Mutex::Autolock lock(mMutex);\n'
     '    static_assert(offsetof(ANativeWindowBuffer, reserved_proc[5]) == 92, "compat10: guiext.cpp reads this word");\n'
     '    static uintptr_t sPicture = 0;  // compat10\n'
     '    do {\n        buffer->reserved_proc[5] = (void*) __atomic_add_fetch(&sPicture, 1, __ATOMIC_RELAXED);\n'
     '    } while (buffer->reserved_proc[5] == nullptr);\n'))

# compat10: gravity, linear acceleration and rotation are computed in app (libs/sensor/kitkat)
sub('libs/sensor/Android.bp',
    ('        "SensorManager.cpp",\n', '        "SensorManager.cpp",\n        "kitkat/Fusion.cpp",\n        "kitkat/KkFusion.cpp",\n'),
    ('        "-Wno-padded",\n', '        "-Wno-padded",\n        "-Wno-error",\n'))
sub('libs/sensor/SensorManager.cpp',
    ('#include <sensor/SensorManager.h>\n', '#include <sensor/SensorManager.h>\n#include "kitkat/KkFusion.h"\n'),
    ('        mSensors = mSensorServer->getSensorList(mOpPackageName);\n',
     '        mSensors = kitkat::fixSensorList(mSensorServer->getSensorList(mOpPackageName));\n'))
sub('libs/sensor/include/sensor/SensorEventQueue.h',
    ('#include <sys/types.h>\n', '#include <sys/types.h>\n#include <vector>\n'),
    ('class ISensorEventConnection;\n', 'class ISensorEventConnection;\nnamespace kitkat { class KkFusion; }\n'),
    ('    uint32_t mNumAcksToSend;\n', '    uint32_t mNumAcksToSend;\n    kitkat::KkFusion* mKk;  // compat10\n'
     '    std::vector<ASensorEvent> mKkEvents;\n    size_t mKkNext = 0;\n'))
p = 'libs/sensor/SensorEventQueue.cpp'
s = open(p).read()
def one(a, b):
    global s
    assert s.count(a) == 1, (s.count(a), a)
    s = s.replace(a, b)
one('#include <sensor/SensorEventQueue.h>\n', '#include <sensor/SensorEventQueue.h>\n#include "kitkat/KkFusion.h"\n')
one('      mNumAcksToSend(0) {\n', '      mNumAcksToSend(0), mKk(new kitkat::KkFusion(connection)) {\n')
one('    delete [] mRecBuffer;\n', '    delete [] mRecBuffer;\n    delete mKk;\n')
one('    if (mAvailable == 0) {\n', """    if (mKkNext < mKkEvents.size()) {  // compat10: computed events that did not fit last time
        size_t n = min(numEvents, mKkEvents.size() - mKkNext);
        memcpy(events, mKkEvents.data() + mKkNext, n * sizeof(ASensorEvent));
        mKkNext += n;
        return static_cast<ssize_t>(n);
    }
    while (mAvailable == 0) {
""")
one('        mConsumed = 0;\n    }\n', """        mConsumed = 0;
        if (err == 0) return 0;  // the channel is empty
        if (mKk->process(mRecBuffer, mAvailable, &mKkEvents)) {
            mAvailable = 0;
            mKkNext = 0;
            if (mKkEvents.empty()) continue;  // nothing for the app: read on until the channel is empty
            return read(events, numEvents);
        }
        break;
    }
""")
import re
s, n = re.subn(r'mSensorEventConnection->enableDisable\(sensor->getHandle\(\), true,', 'mKk->enable(sensor->getHandle(), true,', s); assert n == 1, n
s, n = re.subn(r'mSensorEventConnection->enableDisable\(', 'mKk->enable(', s); assert n == 3, n
one('mSensorEventConnection->setEventRate(sensor->getHandle(), ns)', 'mKk->setRate(sensor->getHandle(), ns)')
open(p, 'w').write(s)

# service that KitKat does not have, or without native translator, never come. do not wait up to 17 minutes for it
for p, limit in (('libs/binder/ActivityManager.cpp', '1000000'), ('libs/binder/AppOpsManager.cpp', '10000'),
                 ('libs/sensorprivacy/SensorPrivacyManager.cpp', '1000000')):
    s = open(p).read()
    s, n = re.subn(r'(\(uptimeMillis\(\) ?- ?startTime\)) > ' + limit + r'\)', r'\1 > 100)', s)
    assert n == 1, (p, n)
    s = s.replace('            sleep(1);\n', '            usleep(25000);\n')
    open(p, 'w').write(s)
print('PATCH_NATIVE_WAITS_OK')
