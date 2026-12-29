// compat10: Android 10 MediaDrm and MediaCrypto on DRM engine of KitKat media server (Widevine)
// call number and format: AOSP 4.4.2. engine, keys and certificate stay in KitKat, we read nothing of them
#define LOG_TAG "KkDrm"
#include <binder/IMemory.h>
#include <binder/IServiceManager.h>
#include <binder/Parcel.h>
#include <binder/PersistableBundle.h>
#include <binder/ProcessState.h>
#include <log/log.h>
#include <mediadrm/ICrypto.h>
#include <mediadrm/IDrm.h>
#include <mediadrm/IDrmClient.h>
#include <mediadrm/IMediaDrmService.h>
#include <media/stagefright/MediaErrors.h>
#include <media/stagefright/foundation/AString.h>
#include <unistd.h>

#include <map>
#include <mutex>
#include <set>
#include <vector>

namespace android {
namespace kitkat {
namespace {

typedef Vector<uint8_t> Bytes;

enum : uint32_t {
    MAKE_CRYPTO = 7, MAKE_DRM,  // IMediaPlayerService
    // IDrm
    INIT_CHECK = 1, IS_CRYPTO_SUPPORTED, CREATE_PLUGIN, DESTROY_PLUGIN, OPEN_SESSION, CLOSE_SESSION, GET_KEY_REQUEST,
    PROVIDE_KEY_RESPONSE, REMOVE_KEYS, RESTORE_KEYS, QUERY_KEY_STATUS, GET_PROVISION_REQUEST, PROVIDE_PROVISION_RESPONSE,
    GET_SECURE_STOPS, RELEASE_SECURE_STOPS, GET_PROPERTY_STRING, GET_PROPERTY_BYTE_ARRAY, SET_PROPERTY_STRING,
    SET_PROPERTY_BYTE_ARRAY, SET_CIPHER_ALGORITHM, SET_MAC_ALGORITHM, ENCRYPT, DECRYPT, SIGN, VERIFY, SET_LISTENER,
    // ICrypto: first four are same
    REQUIRES_SECURE_COMPONENT = 5, CRYPTO_DECRYPT,
};

const String16 kDrm("android.drm.IDrm");
const String16 kCrypto("android.hardware.ICrypto");
const String16 kClient("android.media.IDrmClient");
const uint8_t kWidevine[16] = {0xed, 0xef, 0x8b, 0xa9, 0x79, 0xd6, 0x4a, 0xce, 0xa3, 0xc8, 0x27, 0xdc, 0xd5, 0x1d, 0x21, 0xed};

// service guard in libbinder hide media.player from others, because its other calls are not translated
sp<IBinder> make(uint32_t code, const String16& expected) {
    Parcel data, reply;
    data.writeInterfaceToken(String16("android.os.IServiceManager"));
    data.writeString16(String16("media.player"));
    const sp<IBinder> manager = ProcessState::self()->getContextObject(nullptr);
    if (manager == nullptr || manager->transact(2 /* checkService */, data, &reply) != NO_ERROR) return nullptr;
    const sp<IBinder> player = reply.readStrongBinder();
    if (player == nullptr) return nullptr;
    Parcel call, made;
    call.writeInterfaceToken(String16("android.media.IMediaPlayerService"));
    if (player->transact(code, call, &made) != NO_ERROR) return nullptr;
    const sp<IBinder> binder = made.readStrongBinder();
    if (binder == nullptr || binder->getInterfaceDescriptor() != expected) {
        ALOGE("KitKat's media server answered call %u with something else", code);
        return nullptr;
    }
    return binder;
}

void write(Parcel* p, const Bytes& bytes) {
    p->writeInt32(bytes.size());
    p->write(bytes.array(), bytes.size());
}
void read(const Parcel& p, Bytes* bytes) {
    bytes->clear();
    const uint32_t size = p.readUint32();
    if (size > p.dataAvail()) return;
    const void* const raw = p.readInplace(size);
    if (raw != nullptr) bytes->appendArray(static_cast<const uint8_t*>(raw), size);
}
std::vector<uint8_t> key(const Bytes& b) { return std::vector<uint8_t>(b.array(), b.array() + b.size()); }

// one call to engine: token, then data of caller
struct Call {
    Call(const sp<IBinder>& remote, const String16& token) : mRemote(remote) { data.writeInterfaceToken(token); }
    bool send(uint32_t code) { return (mError = mRemote->transact(code, data, &reply)) == NO_ERROR; }
    status_t result() { return mError != NO_ERROR ? mError : reply.readInt32(); }
    status_t run(uint32_t code) { send(code); return result(); }
    Parcel data, reply;
private:
    const sp<IBinder> mRemote;
    status_t mError = NO_ERROR;
};

// read fields of protocol buffer: call f(number, bytes or nullptr, length or value)
template <typename F>
bool eachField(const uint8_t* p, size_t size, F f) {
    const uint8_t* const end = p + size;
    auto number = [&p, end](uint64_t* v) {
        *v = 0;
        for (int shift = 0; shift < 64 && p < end; shift += 7) {
            *v |= static_cast<uint64_t>(*p & 0x7f) << shift;
            if ((*p++ & 0x80) == 0) return true;
        }
        return false;
    };
    while (p < end) {
        uint64_t tag, value;
        if (!number(&tag)) return false;
        switch (tag & 7) {
            case 0:
                if (!number(&value)) return false;
                f(tag >> 3, static_cast<const uint8_t*>(nullptr), value);
                break;
            case 2:
                if (!number(&value) || value > static_cast<uint64_t>(end - p)) return false;
                f(tag >> 3, p, value);
                p += value;
                break;
            case 1: if (end - p < 8) return false; p += 8; break;
            case 5: if (end - p < 4) return false; p += 4; break;
            default: return false;
        }
    }
    return true;
}

// names (not keys) of content keys in Widevine licence: SignedMessage.msg(2) -> License.key(3) -> id(1), type(4)
std::vector<std::vector<uint8_t>> keyIds(const Bytes& licence) {
    std::vector<std::vector<uint8_t>> ids;
    uint64_t kind = 0;
    const uint8_t* body = nullptr;
    uint64_t bodySize = 0;
    eachField(licence.array(), licence.size(), [&](uint64_t n, const uint8_t* p, uint64_t v) {
        if (n == 1 && p == nullptr) kind = v;
        if (n == 2 && p != nullptr) { body = p; bodySize = v; }
    });
    if (kind != 2 /* LICENSE */ || body == nullptr) return ids;
    eachField(body, bodySize, [&](uint64_t n, const uint8_t* p, uint64_t v) {
        if (n != 3 || p == nullptr) return;
        std::vector<uint8_t> id;
        uint64_t type = 0;
        eachField(p, v, [&](uint64_t m, const uint8_t* q, uint64_t w) {
            if (m == 1 && q != nullptr) id.assign(q, q + w);
            if (m == 4 && q == nullptr) type = w;
        });
        if (type == 2 /* CONTENT */ && !id.empty()) ids.push_back(id);
    });
    return ids;
}

// KitKat event has same number and content
class KkDrmClient : public BBinder {
public:
    const String16& getInterfaceDescriptor() const override { return kClient; }
    void setTarget(const sp<IDrmClient>& target) {
        std::lock_guard<std::mutex> l(mLock);
        mTarget = target;
    }
    void notify(DrmPlugin::EventType event, int extra, const Parcel* obj) {
        sp<IDrmClient> target;
        {
            std::lock_guard<std::mutex> l(mLock);
            target = mTarget;
        }
        if (target != nullptr) target->notify(event, extra, obj);
    }
    status_t onTransact(uint32_t code, const Parcel& data, Parcel* reply, uint32_t flags) override {
        if (code != IBinder::FIRST_CALL_TRANSACTION) return BBinder::onTransact(code, data, reply, flags);
        if (!data.checkInterface(this)) return PERMISSION_DENIED;
        const int32_t event = data.readInt32();
        const int32_t extra = data.readInt32();
        Parcel obj;
        if (data.dataAvail() > 0) obj.appendFrom(&data, data.dataPosition(), data.dataAvail());
        notify(static_cast<DrmPlugin::EventType>(event), extra, &obj);
        return NO_ERROR;
    }

private:
    std::mutex mLock;
    sp<IDrmClient> mTarget;
};

class KkDrm : public BnDrm {
public:
    explicit KkDrm(const sp<IBinder>& remote) : mRemote(remote), mClient(new KkDrmClient) {
        ProcessState::self()->startThreadPool();
    }
    ~KkDrm() override { mClient->setTarget(nullptr); }

    status_t initCheck() const override { return call().run(INIT_CHECK); }

    status_t isCryptoSchemeSupported(const uint8_t uuid[16], const String8& mime, DrmPlugin::SecurityLevel level,
            bool* result) override {
        Call c = call();
        c.data.write(uuid, 16);
        c.data.writeString8(mime);
        *result = c.send(IS_CRYPTO_SUPPORTED) && c.reply.readInt32() != 0;
        if (*result && level > DrmPlugin::kSecurityLevelMax) {
            // only plug-in know its level
            const sp<IBinder> probe = make(MAKE_DRM, kDrm);
            if (probe == nullptr) return UNKNOWN_ERROR;
            const sp<KkDrm> drm = new KkDrm(probe);
            *result = drm->createPlugin(uuid, String8()) == OK && level <= drm->level();
            drm->destroyPlugin();
        }
        return OK;
    }

    status_t createPlugin(const uint8_t uuid[16], const String8&) override {
        mWidevine = memcmp(uuid, kWidevine, 16) == 0;
        Call c = call();
        c.data.write(uuid, 16);
        return c.run(CREATE_PLUGIN);
    }
    status_t destroyPlugin() override {
        mClient->setTarget(nullptr);
        return call().run(DESTROY_PLUGIN);
    }

    status_t openSession(DrmPlugin::SecurityLevel wanted, Bytes& session) override {
        if (wanted > DrmPlugin::kSecurityLevelMax && wanted > level()) return ERROR_DRM_CANNOT_HANDLE;
        Call c = call();
        if (c.send(OPEN_SESSION)) read(c.reply, &session);
        return c.result();
    }
    status_t closeSession(Bytes const& session) override {
        {
            std::lock_guard<std::mutex> l(mLock);
            mLicensed.erase(key(session));
        }
        return with(session, CLOSE_SESSION);
    }

    status_t getKeyRequest(Bytes const& session, Bytes const& initData, String8 const& mime, DrmPlugin::KeyType type,
            KeyedVector<String8, String8> const& options, Bytes& request, String8& url,
            DrmPlugin::KeyRequestType* requestType) override {
        Call c = call();
        write(&c.data, session);
        write(&c.data, initData);
        c.data.writeString8(mime);
        c.data.writeInt32(type);
        c.data.writeInt32(options.size());
        for (size_t i = 0; i < options.size(); i++) {
            c.data.writeString8(options.keyAt(i));
            c.data.writeString8(options.valueAt(i));
        }
        if (c.send(GET_KEY_REQUEST)) {
            read(c.reply, &request);
            url = c.reply.readString8();
        }
        std::lock_guard<std::mutex> l(mLock);
        *requestType = type == DrmPlugin::kKeyType_Release ? DrmPlugin::kKeyRequestType_Release
                : mLicensed.count(key(session)) ? DrmPlugin::kKeyRequestType_Renewal : DrmPlugin::kKeyRequestType_Initial;
        return c.result();
    }

    status_t provideKeyResponse(Bytes const& session, Bytes const& response, Bytes& keySetId) override {
        Call c = call();
        write(&c.data, session);
        write(&c.data, response);
        if (c.send(PROVIDE_KEY_RESPONSE)) read(c.reply, &keySetId);
        const status_t err = c.result();
        if (err == OK) announceKeys(session, response);
        return err;
    }

    status_t removeKeys(Bytes const& keySetId) override { return with(keySetId, REMOVE_KEYS); }
    status_t restoreKeys(Bytes const& session, Bytes const& keySetId) override {
        Call c = call();
        write(&c.data, session);
        write(&c.data, keySetId);
        return c.run(RESTORE_KEYS);
    }
    status_t queryKeyStatus(Bytes const& session, KeyedVector<String8, String8>& info) const override {
        Call c = call();
        write(&c.data, session);
        info.clear();
        if (c.send(QUERY_KEY_STATUS)) {
            const int32_t count = c.reply.readInt32();
            for (int32_t i = 0; i < count && c.reply.dataAvail() > 0; i++) {
                const String8 name = c.reply.readString8();
                info.add(name, c.reply.readString8());
            }
        }
        return c.result();
    }

    status_t getProvisionRequest(String8 const& certType, String8 const&, Bytes& request, String8& url) override {
        if (!certType.isEmpty() && certType != "none") return ERROR_DRM_CANNOT_HANDLE;  // X.509 came later
        Call c = call();
        if (c.send(GET_PROVISION_REQUEST)) {
            read(c.reply, &request);
            url = c.reply.readString8();
        }
        return c.result();
    }
    status_t provideProvisionResponse(Bytes const& response, Bytes& certificate, Bytes& wrappedKey) override {
        certificate.clear();
        wrappedKey.clear();
        return with(response, PROVIDE_PROVISION_RESPONSE);
    }

    status_t getSecureStops(List<Bytes>& stops) override {
        Call c = call();
        stops.clear();
        if (c.send(GET_SECURE_STOPS)) {
            const int32_t count = c.reply.readInt32();
            for (int32_t i = 0; i < count && c.reply.dataAvail() > 0; i++) {
                Bytes stop;
                read(c.reply, &stop);
                stops.push_back(stop);
            }
        }
        return c.result();
    }
    status_t releaseSecureStops(Bytes const& release) override { return with(release, RELEASE_SECURE_STOPS); }
    // newer than KitKat
    status_t getSecureStopIds(List<Bytes>&) override { return ERROR_DRM_CANNOT_HANDLE; }
    status_t getSecureStop(Bytes const&, Bytes&) override { return ERROR_DRM_CANNOT_HANDLE; }
    status_t removeSecureStop(Bytes const&) override { return ERROR_DRM_CANNOT_HANDLE; }
    status_t removeAllSecureStops() override { return ERROR_DRM_CANNOT_HANDLE; }
    status_t getNumberOfSessions(uint32_t*, uint32_t*) const override { return ERROR_DRM_CANNOT_HANDLE; }
    status_t getOfflineLicenseKeySetIds(List<Bytes>&) const override { return ERROR_DRM_CANNOT_HANDLE; }
    status_t removeOfflineLicense(Bytes const&) override { return ERROR_DRM_CANNOT_HANDLE; }
    status_t getOfflineLicenseState(Bytes const&, DrmPlugin::OfflineLicenseState*) const override {
        return ERROR_DRM_CANNOT_HANDLE;
    }
    // KitKat does not know, so promise nothing
    status_t getHdcpLevels(DrmPlugin::HdcpLevel* connected, DrmPlugin::HdcpLevel* max) const override {
        *connected = *max = DrmPlugin::kHdcpNone;
        return OK;
    }
    status_t getSecurityLevel(Bytes const&, DrmPlugin::SecurityLevel* out) const override {
        *out = level();
        return OK;
    }
    status_t getMetrics(os::PersistableBundle* metrics) override {
        *metrics = os::PersistableBundle();
        return OK;
    }

    status_t getPropertyString(String8 const& name, String8& value) const override {
        Call c = call();
        c.data.writeString8(name);
        if (c.send(GET_PROPERTY_STRING)) value = c.reply.readString8();
        return c.result();
    }
    status_t getPropertyByteArray(String8 const& name, Bytes& value) const override {
        Call c = call();
        c.data.writeString8(name);
        if (c.send(GET_PROPERTY_BYTE_ARRAY)) read(c.reply, &value);
        return c.result();
    }
    status_t setPropertyString(String8 const& name, String8 const& value) const override {
        Call c = call();
        c.data.writeString8(name);
        c.data.writeString8(value);
        const status_t err = c.run(SET_PROPERTY_STRING);
        ALOGI("property %s: %d", name.string(), err);
        // own certificate for each web site came after KitKat. all sites share one, same as KitKat browser
        if (err != OK && mWidevine && name == "origin") return OK;
        return err;
    }
    status_t setPropertyByteArray(String8 const& name, Bytes const& value) const override {
        Call c = call();
        c.data.writeString8(name);
        write(&c.data, value);
        return c.run(SET_PROPERTY_BYTE_ARRAY);
    }

    status_t setCipherAlgorithm(Bytes const& session, String8 const& algorithm) override {
        return setAlgorithm(session, algorithm, SET_CIPHER_ALGORITHM);
    }
    status_t setMacAlgorithm(Bytes const& session, String8 const& algorithm) override {
        return setAlgorithm(session, algorithm, SET_MAC_ALGORITHM);
    }
    status_t encrypt(Bytes const& session, Bytes const& keyId, Bytes const& in, Bytes const& iv, Bytes& out) override {
        return crypt({&session, &keyId, &in, &iv}, &out, ENCRYPT);
    }
    status_t decrypt(Bytes const& session, Bytes const& keyId, Bytes const& in, Bytes const& iv, Bytes& out) override {
        return crypt({&session, &keyId, &in, &iv}, &out, DECRYPT);
    }
    status_t sign(Bytes const& session, Bytes const& keyId, Bytes const& message, Bytes& signature) override {
        return crypt({&session, &keyId, &message}, &signature, SIGN);
    }
    status_t verify(Bytes const& session, Bytes const& keyId, Bytes const& message, Bytes const& signature,
            bool& match) override {
        Call c = call();
        for (const Bytes* b : {&session, &keyId, &message, &signature}) write(&c.data, *b);
        match = c.send(VERIFY) && c.reply.readInt32() != 0;
        return c.result();
    }
    status_t signRSA(Bytes const&, String8 const&, Bytes const&, Bytes const&, Bytes&) override {
        return ERROR_DRM_CANNOT_HANDLE;
    }

    status_t setListener(const sp<IDrmClient>& listener) override {
        mClient->setTarget(listener);
        Call c = call();
        c.data.writeStrongBinder(mClient);
        return c.run(SET_LISTENER);
    }

private:
    Call call() const { return Call(mRemote, kDrm); }
    status_t with(Bytes const& bytes, uint32_t code) {
        Call c = call();
        write(&c.data, bytes);
        return c.run(code);
    }
    status_t setAlgorithm(Bytes const& session, String8 const& algorithm, uint32_t code) {
        Call c = call();
        write(&c.data, session);
        c.data.writeString8(algorithm);
        return c.run(code);
    }
    status_t crypt(std::initializer_list<const Bytes*> in, Bytes* out, uint32_t code) {
        Call c = call();
        for (const Bytes* b : in) write(&c.data, *b);
        if (c.send(code)) read(c.reply, out);
        return c.result();
    }
    DrmPlugin::SecurityLevel level() const {
        String8 value;
        if (getPropertyString(String8("securityLevel"), value) != OK) return DrmPlugin::kSecurityLevelSwSecureCrypto;
        return value == "L1" ? DrmPlugin::kSecurityLevelHwSecureAll
                : value == "L2" ? DrmPlugin::kSecurityLevelHwSecureCrypto : DrmPlugin::kSecurityLevelSwSecureCrypto;
    }
    // Android 6+ tell app which key can be used now. KitKat engine does not, so we do it
    void announceKeys(Bytes const& session, Bytes const& response) {
        if (!mWidevine) return;
        const std::vector<std::vector<uint8_t>> ids = keyIds(response);
        if (ids.empty()) return;  // answer to other message, like service certificate
        bool hasNew = false;
        {
            std::lock_guard<std::mutex> l(mLock);
            std::set<std::vector<uint8_t>>& known = mLicensed[key(session)];
            for (const std::vector<uint8_t>& id : ids) hasNew |= known.insert(id).second;
        }
        Parcel obj;
        write(&obj, session);
        obj.writeInt32(ids.size());
        for (const std::vector<uint8_t>& id : ids) {
            obj.writeInt32(id.size());
            obj.write(id.data(), id.size());
            obj.writeInt32(DrmPlugin::kKeyStatusType_Usable);
        }
        obj.writeInt32(hasNew);  // Chromium start decoder again only when this is right
        mClient->notify(DrmPlugin::kDrmPluginEventKeysChange, 0, &obj);
    }

    const sp<IBinder> mRemote;
    const sp<KkDrmClient> mClient;
    bool mWidevine = false;
    std::mutex mLock;
    std::map<std::vector<uint8_t>, std::set<std::vector<uint8_t>>> mLicensed;  // session -> names of keys
};

class KkCrypto : public BnCrypto {
public:
    explicit KkCrypto(const sp<IBinder>& remote) : mRemote(remote) {}

    status_t initCheck() const override { return call().run(INIT_CHECK); }
    bool isCryptoSchemeSupported(const uint8_t uuid[16]) override {
        Call c = call();
        c.data.write(uuid, 16);
        return c.send(IS_CRYPTO_SUPPORTED) && c.reply.readInt32() != 0;
    }
    status_t createPlugin(const uint8_t uuid[16], const void* bytes, size_t size) override {
        memcpy(mUuid, uuid, 16);
        Call c = call();
        c.data.write(uuid, 16);
        c.data.writeInt32(size);
        if (size > 0) c.data.write(bytes, size);
        return c.run(CREATE_PLUGIN);
    }
    status_t destroyPlugin() override { return call().run(DESTROY_PLUGIN); }
    bool requiresSecureDecoderComponent(const char* mime) const override {
        Call c = call();
        c.data.writeCString(mime);
        return c.send(REQUIRES_SECURE_COMPONENT) && c.reply.readInt32() != 0;
    }
    void notifyResolution(uint32_t, uint32_t) override {}
    // KitKat bind plug-in to session when it is made
    status_t setMediaDrmSession(const Bytes& session) override {
        destroyPlugin();
        return createPlugin(mUuid, session.array(), session.size());
    }

    ssize_t decrypt(const uint8_t key[16], const uint8_t iv[16], CryptoPlugin::Mode mode,
            const CryptoPlugin::Pattern& pattern, const SourceBuffer& source, size_t offset,
            const CryptoPlugin::SubSample* parts, size_t count, const DestinationBuffer& destination,
            AString* detail) override {
        if (destination.mType != kDestinationTypeSharedMemory) return ERROR_UNSUPPORTED;  // protected memory: not supported
        if (mode > CryptoPlugin::kMode_AES_WV || pattern.mEncryptBlocks != 0 || pattern.mSkipBlocks != 0) {
            detail->setTo("KitKat's engine knows no CBC or pattern encryption");
            return ERROR_UNSUPPORTED;
        }
        uint64_t total = 0;
        for (size_t i = 0; i < count; i++) {
            total += static_cast<uint64_t>(parts[i].mNumBytesOfClearData) + parts[i].mNumBytesOfEncryptedData;
        }
        if (source.mSharedMemory == nullptr || destination.mSharedMemory == nullptr) return BAD_VALUE;
        const uint8_t* const from = static_cast<const uint8_t*>(source.mSharedMemory->pointer());
        void* const to = destination.mSharedMemory->pointer();
        const size_t size = source.mSharedMemory->size();
        if (from == nullptr || to == nullptr || offset > size || total > size - offset
                || total > destination.mSharedMemory->size()) return BAD_VALUE;

        static const uint8_t kNone[16] = {};
        Call c = call();
        c.data.setDataCapacity(total + 512 + count * sizeof(*parts));
        c.data.writeInt32(0);  // not a protected decoder
        c.data.writeInt32(mode);
        c.data.write(key != nullptr ? key : kNone, 16);
        c.data.write(iv != nullptr ? iv : kNone, 16);
        c.data.writeInt32(total);
        c.data.write(from + offset, total);
        c.data.writeInt32(count);
        static_assert(sizeof(CryptoPlugin::SubSample) == 8, "KitKat's format");
        c.data.write(parts, sizeof(*parts) * count);
        if (!c.send(CRYPTO_DECRYPT)) return c.result();
        const int32_t result = c.reply.readInt32();
        if (result >= ERROR_DRM_VENDOR_MIN && result <= ERROR_DRM_VENDOR_MAX) {
            const char* const text = c.reply.readCString();
            if (text != nullptr) detail->setTo(text);
        }
        if (result < 0) return result;
        if (static_cast<uint64_t>(result) > total || c.reply.read(to, result) != NO_ERROR) return UNKNOWN_ERROR;
        return result;
    }

    int32_t setHeap(const sp<IMemoryHeap>&) override { return 0; }  // use memory of source itself
    void unsetHeap(int32_t) override {}

private:
    Call call() const { return Call(mRemote, kCrypto); }
    const sp<IBinder> mRemote;
    uint8_t mUuid[16] = {};
};

class KkDrmService : public BnMediaDrmService {
public:
    sp<ICrypto> makeCrypto() override {
        const sp<IBinder> remote = make(MAKE_CRYPTO, kCrypto);
        return remote == nullptr ? nullptr : new KkCrypto(remote);
    }
    sp<IDrm> makeDrm() override {
        const sp<IBinder> remote = make(MAKE_DRM, kDrm);
        return remote == nullptr ? nullptr : new KkDrm(remote);
    }
};

}  // namespace

// MediaDrm, MediaCrypto and NDK use this instead of service "media.drm"
sp<IBinder> drmService() {
    if (access("/dev/hwbinder", F_OK) == 0) return defaultServiceManager()->getService(String16("media.drm"));
    static const sp<IBinder> service = new KkDrmService;
    return service;
}

}  // namespace kitkat
}  // namespace android
