#!/usr/bin/env python3
"""compat10: Android 10's own keystore service on this phone. KitKat one has other calls and no AES key, and there is no
/dev/hwbinder, so Google software keymaster run inside keystore process. reapply_keystore.sh run this in ~/aosp10"""

D = 'system/security/keystore/'


def sub(path, *pairs):
    s = open(path).read()
    for a, b in pairs:
        assert s.count(a) == 1, (path, s.count(a), a)
        s = s.replace(a, b)
    open(path, 'w').write(s)


# 1. start: software keymaster in this process, service "compat10.keystore" (KitKat one keep old name), no wifi HAL
p = D + 'keystore_main.cpp'
s = open(p).read()
s = s[:s.index('template <typename Wrapper>')]
s = s.replace('#include "permissions.h"\n', '''#include "permissions.h"

#include <AndroidKeymaster4Device.h>  // compat10
#include <dirent.h>
#include <grp.h>
#include <private/android_filesystem_config.h>
#include <stdio.h>
#include <sys/stat.h>
#include <unistd.h>
''')
s += '''// compat10: every thread must have given up root for good (setresuid changes only the calling one)
static bool allThreadsAre(uid_t uid) {
    DIR* tasks = opendir("/proc/self/task");
    if (!tasks) return false;
    bool ok = true;
    while (dirent* e = readdir(tasks)) {
        if (e->d_name[0] == '.') continue;
        const std::string path = std::string("/proc/self/task/") + e->d_name + "/status";
        FILE* f = fopen(path.c_str(), "re");
        if (!f) continue;  // ended meanwhile
        char line[256];
        unsigned r, eff, saved, fs;
        while (fgets(line, sizeof(line), f)) {
            if (sscanf(line, "Uid: %u %u %u %u", &r, &eff, &saved, &fs) == 4) {
                ok = ok && r == uid && eff == uid && saved == uid && fs == uid;
            }
        }
        fclose(f);
    }
    closedir(tasks);
    return ok;
}

int main(int argc, char* argv[]) {
    CHECK(argc >= 2) << "A directory must be specified!";
    CHECK(getuid() == 0) << "start as root, KitKat's service manager wants that";
    // Files are made as user keystore from the start; root is only needed again to register
    CHECK(setgroups(0, nullptr) == 0 && setresgid(AID_KEYSTORE, AID_KEYSTORE, AID_KEYSTORE) == 0 && seteuid(AID_KEYSTORE) == 0);
    umask(077);
    CHECK(chdir(argv[1]) != -1) << "chdir: " << argv[1] << ": " << strerror(errno);

    KeymasterDevices kmDevices;
    kmDevices[SecurityLevel::TRUSTED_ENVIRONMENT] = new Keymaster4(
        ::keymaster::V4_0::ng::CreateKeymasterDevice(SecurityLevel::SOFTWARE), "default");  // as on the emulator
    auto fbdev = android::keystore::makeSoftwareKeymasterDevice();
    CHECK(fbdev.get()) << "Unable to create Software Keymaster Device";
    kmDevices[SecurityLevel::SOFTWARE] = new Keymaster3(fbdev, "Software");

    android::sp<keystore::KeyStore> keyStore(
        new keystore::KeyStore(kmDevices, SecurityLevel::TRUSTED_ENVIRONMENT));
    keyStore->initialize();
    android::sp<android::IServiceManager> sm = android::defaultServiceManager();
    android::sp<keystore::KeyStoreService> service = new keystore::KeyStoreService(keyStore);
    CHECK(seteuid(0) == 0);
    android::status_t ret = sm->addService(android::String16("compat10.keystore"), service);
    CHECK(ret == android::OK) << "Couldn't register binder service!";
    CHECK(setresuid(AID_KEYSTORE, AID_KEYSTORE, AID_KEYSTORE) == 0);
    CHECK(allThreadsAre(AID_KEYSTORE)) << "still root somewhere";  // calls are only served from here on
    LOG(INFO) << "compat10: keystore ready";

    android::IPCThreadState::self()->joinThreadPool();
    return 1;
}
'''
for line in ('#include <android/hidl/manager/1.1/IServiceManager.h>\n', '#include <android/system/wifi/keystore/1.0/IKeystore.h>\n',
             '#include <hidl/HidlTransportSupport.h>\n', '#include <wifikeystorehal/keystore.h>\n',
             'using ::android::hardware::configureRpcThreadpool;\n', 'using ::android::system::wifi::keystore::V1_0::IKeystore;\n',
             'using ::android::system::wifi::keystore::V1_0::implementation::Keystore;\n',
             'using ::android::hidl::manager::V1_1::IServiceManager;\n'):
    assert s.count(line) == 1, line
    s = s.replace(line, '')
open(p, 'w').write(s)

# 2. KitKat SELinux policy has no class keystore_key, and caller bring no context. check by uid stay as it is, only what
# Android 10 policy give to system parts alone is refused here
sub(D + 'permissions.cpp',
    ('''static bool keystore_selinux_check_access(uid_t uid, perm_t perm, pid_t spid, const char* ssid) {
''', '''static bool keystore_selinux_check_access(uid_t uid, perm_t perm, pid_t /*spid*/, const char* /*ssid*/) {
    return perm != P_GEN_UNIQUE_ID || uid == AID_SYSTEM;  // compat10
}

#if 0
static bool keystore_selinux_check_access_android10(uid_t uid, perm_t perm, pid_t spid, const char* ssid) {
'''),
    ('''    freecon(sctx);
    return allowed;
}
''', '''    freecon(sctx);
    return allowed;
}
#endif
'''),
    ('''static int audit_callback(''', '''#if 0  // compat10
static int audit_callback('''),
    ('''static bool keystore_selinux_check_access(uid_t uid''', '''#endif

static bool keystore_selinux_check_access(uid_t uid'''),
    ('''struct audit_data {
    pid_t pid;
    uid_t uid;
    const char* sid;
};
''', ''),
    ('''    if (sid == nullptr) {
        android_errorWriteLog(0x534e4554, "121035042");
    }
''', ''))

# 3. no confirmation screen. asking for it would open /dev/hwbinder and end the process
s = open(D + 'confirmation_manager.cpp').read()
assert s.count('IConfirmationUI::tryGetService()') == 2
open(D + 'confirmation_manager.cpp', 'w').write(s.replace('IConfirmationUI::tryGetService()', 'nullptr /* compat10 */'))

# 4. attestation say which app own the key. ask router (ConfigService.APP_ID in KitKat system_server)
sub(D + 'keystore_attestation_id.cpp',
    ('''using ::android::security::keymaster::BpKeyAttestationApplicationIdProvider;

class KeyAttestationApplicationIdProvider : public BpKeyAttestationApplicationIdProvider {
  public:
    KeyAttestationApplicationIdProvider();

    static KeyAttestationApplicationIdProvider& get();

  private:
    android::sp<android::IServiceManager> service_manager_;
};

KeyAttestationApplicationIdProvider& KeyAttestationApplicationIdProvider::get() {
    static KeyAttestationApplicationIdProvider mpm;
    return mpm;
}

KeyAttestationApplicationIdProvider::KeyAttestationApplicationIdProvider()
    : BpKeyAttestationApplicationIdProvider(
          android::defaultServiceManager()->getService(String16("sec_key_att_app_id_provider"))) {}
''', '''// compat10: reply = count, then for each package: name, version code, number of certificates, certificates
bool packagesOf(uid_t uid, std::vector<std::unique_ptr<::android::security::keymaster::KeyAttestationPackageInfo>>* out) {
    using ::android::security::keymaster::KeyAttestationPackageInfo;
    sp<IBinder> router = defaultServiceManager()->checkService(String16("compat10.config"));
    if (router == nullptr) return false;
    Parcel data, reply;
    data.writeInt32(static_cast<int32_t>(uid));
    if (router->transact(IBinder::FIRST_CALL_TRANSACTION + 8, data, &reply) != NO_ERROR) return false;
    const int32_t count = reply.readInt32();
    for (int32_t i = 0; i < count && i < 100; i++) {
        String16 name;
        if (reply.readString16(&name) != NO_ERROR) return false;
        const int32_t version = reply.readInt32(), certs = reply.readInt32();
        auto sigs = std::make_shared<KeyAttestationPackageInfo::SignaturesVector>();
        for (int32_t j = 0; j < certs && j < 100; j++) {
            std::vector<uint8_t> cert;
            if (reply.readByteVector(&cert) != NO_ERROR) return false;
            sigs->push_back(std::make_unique<content::pm::Signature>(std::move(cert)));
        }
        out->push_back(std::make_unique<KeyAttestationPackageInfo>(name, version, std::move(sigs)));
    }
    return !out->empty();
}
'''),
    ('''#include <android/security/keymaster/BpKeyAttestationApplicationIdProvider.h>
#include <android/security/keymaster/IKeyAttestationApplicationIdProvider.h>
''', ''),
    ('''StatusOr<std::vector<uint8_t>> gather_attestation_application_id(uid_t uid) {
    KeyAttestationApplicationId key_attestation_id;
''', '''StatusOr<std::vector<uint8_t>> gather_attestation_application_id(uid_t uid) {
    KeyAttestationApplicationId key_attestation_id;
    std::vector<std::unique_ptr<KeyAttestationPackageInfo>> packages;  // compat10
'''),
    ('''        auto& pm = KeyAttestationApplicationIdProvider::get();
        auto status = pm.getKeyAttestationApplicationId(uid, &key_attestation_id);
''', '''        const bool known = packagesOf(uid, &packages);
'''),
    ('''        if (!status.isOk()) {
            ALOGW("package manager request for key attestation ID failed with: %s %d",
                  status.exceptionMessage().string(), status.exceptionCode());
''', '''        if (known) {
            key_attestation_id = KeyAttestationApplicationId(std::move(packages));
        } else {
            ALOGW("compat10: no packages for uid %d from the router", uid);
'''))

# 5. build
sub(D + 'Android.bp',
    ('''    name: "keystore",
    defaults: ["keystore_defaults"],
''', '''    name: "keystore",
    stem: "compat10_keystore",  // KitKat's process is called keystore
    defaults: ["keystore_defaults"],
'''),
    ('''    init_rc: ["keystore.rc"],
''', ''),
    ('''    required: ["keystore_cli_v2"],
''', ''),
    ('''        "libsoftkeymasterdevice",
        "libutils",
        "libwifikeystorehal",
''', '''        "libsoftkeymasterdevice",
        "libkeymaster4",
        "libutils",
'''),
    ('''        "android.hardware.keymaster@4.0",
        "android.system.wifi.keystore@1.0",
        "libbase",
        "libbinder",
        "libcrypto",
        "libcutils",
        "libhardware",
''', '''        "android.hardware.keymaster@4.0",
        "libbase",
        "libbinder",
        "libcrypto",
        "libcutils",
        "libhardware",
'''))
# 6. log what app ask and get: compat10_log.txt in keystore folder (root only, max 2 x 256 KB) and
# logcat. made, imported, attested and cleared key always, others only when it fail. never key material or data
sub(D + 'key_store_service.h',
    ('''    explicit KeyStoreService(sp<KeyStore> keyStore) : mKeyStore(keyStore) {}
''', '''    explicit KeyStoreService(sp<KeyStore> keyStore) : mKeyStore(keyStore) {}
    android::status_t onTransact(uint32_t code, const android::Parcel& data, android::Parcel* reply,
                                 uint32_t flags) override;  // compat10: writes failed calls to the log
'''))
p = D + 'key_store_service.cpp'
sub(p,
    ('''#include <hardware/hw_auth_token.h>

namespace keystore {

using namespace android;
''', '''#include <hardware/hw_auth_token.h>

#include <stdio.h>
#include <time.h>

namespace keystore {

using namespace android;

// compat10
static void kkLog(int uid, const char* what, const String16& alias, int result, const std::string& more = "") {
    static std::mutex lock;
    std::lock_guard<std::mutex> guard(lock);
    const bool ok = result == 0 || result == 1;  // ErrorCode::OK, ResponseCode::NO_ERROR
    std::string line = "uid " + std::to_string(uid) + " " + what;
    if (alias.size()) line += std::string(" ") + String8(alias).string();
    line += ok ? ": OK" : ": ERROR " + std::to_string(result);
    line += more;
    __android_log_print(ok ? ANDROID_LOG_INFO : ANDROID_LOG_WARN, LOG_TAG, "compat10: %s", line.c_str());
    static const char kFile[] = "compat10_log.txt";
    struct stat st;
    if (stat(kFile, &st) == 0 && st.st_size > 256 * 1024) rename(kFile, "compat10_log.old.txt");
    FILE* f = fopen(kFile, "ae");
    if (!f) return;
    char when[32];
    const time_t now = time(nullptr);
    struct tm tm;
    strftime(when, sizeof(when), "%F %T", localtime_r(&now, &tm));
    fprintf(f, "%s %s\\n", when, line.c_str());
    fclose(f);
}

status_t KeyStoreService::onTransact(uint32_t code, const Parcel& data, Parcel* reply, uint32_t flags) {
    // The calls of IKeystoreService.aidl in order; "=" in front: the answer is a result code
    static const char* const kCalls[] = {
        "getState", "get", "=insert", "=del", "=exist", "list", "=reset", "=onUserPasswordChanged", "=lock", "=unlock", "isEmpty",
        "grant", "=ungrant", "getmtime", "is_hardware_backed", "=clear_uid", "=addRngEntropy", "=generateKey",
        "=getKeyCharacteristics", "=importKey", "=exportKey", "=begin", "=update", "=finish", "=abort", "=addAuthToken",
        "=onUserAdded", "=onUserRemoved", "=attestKey", "=attestDeviceIds", "=onDeviceOffBody", "=importWrappedKey",
        "=presentConfirmationPrompt", "=cancelConfirmationPrompt", "isConfirmationPromptSupported",
        "=onKeyguardVisibilityChanged", "=listUidsOfAuthBoundKeys"};
    const int uid = IPCThreadState::self()->getCallingUid();
    const status_t ret = BnKeystoreService::onTransact(code, data, reply, flags);
    if (code < 1 || code > sizeof(kCalls) / sizeof(kCalls[0]) || !reply) return ret;
    const char* name = kCalls[code - 1];
    const bool isResult = name[0] == '=';
    if (isResult) name++;
    int result = ret;
    if (ret == NO_ERROR) {
        const size_t end = reply->dataPosition();
        reply->setDataPosition(0);
        binder::Status status;
        status.readFromParcel(*reply);
        if (status.isOk()) result = isResult ? reply->readInt32() : 1;
        else result = status.serviceSpecificErrorCode() ? status.serviceSpecificErrorCode() : status.exceptionCode();
        reply->setDataPosition(end);
    }
    const bool ok = result == 0 || result == 1;
    // Asking for or deleting a key that is not there is normal
    const bool notThere = result == static_cast<int>(ResponseCode::KEY_NOT_FOUND) && code >= 2 && code <= 5;
    if ((!ok && !notThere) || !strcmp(name, "clear_uid")) kkLog(uid, name, String16(), result);
    return ret;
}
'''),
    ('''            cb->onFinished(rc,
                           android::security::keymaster::KeyCharacteristics(keyCharacteristics));
        });

    return AIDL_RETURN(ResponseCode::NO_ERROR);
}

Status KeyStoreService::getKeyCharacteristics(''', '''            kkLog(uid, "generateKey", name, rc.getErrorCode());
            cb->onFinished(rc,
                           android::security::keymaster::KeyCharacteristics(keyCharacteristics));
        });

    return AIDL_RETURN(ResponseCode::NO_ERROR);
}

Status KeyStoreService::getKeyCharacteristics('''),
    ('''            cb->onFinished(rc,
                           android::security::keymaster::KeyCharacteristics(keyCharacteristics));
        });

    return AIDL_RETURN(ResponseCode::NO_ERROR);
}

Status KeyStoreService::exportKey(''', '''            kkLog(uid, "importKey", name, rc.getErrorCode());
            cb->onFinished(rc,
                           android::security::keymaster::KeyCharacteristics(keyCharacteristics));
        });

    return AIDL_RETURN(ResponseCode::NO_ERROR);
}

Status KeyStoreService::exportKey('''),
    ('''               [this, cb, dev](OperationResult result_) {
''', '''               [this, cb, dev, callingUid, name, purpose](OperationResult result_) {
                   if (!result_.resultCode.isOk()) {
                       kkLog(callingUid, "begin", name, result_.resultCode.getErrorCode(),
                             " (purpose " + std::to_string(purpose) + ")");
                   }
'''),
    ('''    dev->update(token, params.getParameters(), input, [this, cb, token](OperationResult result_) {
        if (!result_.resultCode.isOk()) {
''', '''    const int callingUid = IPCThreadState::self()->getCallingUid();
    dev->update(token, params.getParameters(), input, [this, cb, token, callingUid](OperationResult result_) {
        if (!result_.resultCode.isOk()) {
            kkLog(callingUid, "update", String16(), result_.resultCode.getErrorCode());
'''),
    ('''    dev->finish(token, params.getParameters(), {}, signature, entropy,
                [this, cb, token](OperationResult result_) {
                    if (!result_.resultCode.isOk()) {
''', '''    const int callingUid = IPCThreadState::self()->getCallingUid();
    dev->finish(token, params.getParameters(), {}, signature, entropy,
                [this, cb, token, callingUid](OperationResult result_) {
                    if (!result_.resultCode.isOk()) {
                        kkLog(callingUid, "finish", String16(), result_.resultCode.getErrorCode());
'''),
    ('''        mKeyStore->getKeyForName(name8, callingUid, TYPE_KEYMASTER_10);

    auto dev = mKeyStore->getDevice(keyBlob);
    auto hidlKey = blob2hidlVec(keyBlob);
''', '''        mKeyStore->getKeyForName(name8, callingUid, TYPE_KEYMASTER_10);
    if (!rc.isOk()) return AIDL_RETURN(rc);  // compat10: Android 10 goes on without a key

    auto dev = mKeyStore->getDevice(keyBlob);
    auto hidlKey = blob2hidlVec(keyBlob);
'''),
    ('''        [dev, cb](Return<void> rc,
                  std::tuple<ErrorCode, hidl_vec<hidl_vec<uint8_t>>>&& hidlResult) {
            auto& [ret, certChain] = hidlResult;
''', '''        [dev, cb, callingUid, name](Return<void> rc,
                  std::tuple<ErrorCode, hidl_vec<hidl_vec<uint8_t>>>&& hidlResult) {
            auto& [ret, certChain] = hidlResult;
            kkLog(callingUid, "attestKey", name, rc.isOk() ? static_cast<int>(ret) : -1000,
                  " (app asked for proof of where the key lives; ours says software)");
'''))
print('patch_keystore OK')
