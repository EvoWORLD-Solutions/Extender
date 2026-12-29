// compat10: Android 10 camera service interface on KitKat 4.4.2 one (MTK). KitKat has only old camera API
// camera2 is made on it by Android 10 legacy layer (frameworks/base, camera2/legacy)
#define LOG_TAG "KkCameraService"

#include <errno.h>
#include <unistd.h>

#include <android/hardware/BnCameraService.h>
#include <android/hardware/ICamera.h>
#include <android/hardware/ICameraClient.h>
#include <binder/IServiceManager.h>
#include <binder/Parcel.h>
#include <log/log.h>

namespace android {
namespace kitkat {

namespace {

using binder::Status;
using hardware::ICamera;
using hardware::ICameraClient;
using hardware::ICameraService;

enum { GET_NUMBER_OF_CAMERAS = 1, GET_CAMERA_INFO, CONNECT };

Status failed(int code, const char* why) { return Status::fromServiceSpecificError(code, why); }

// MediaTek ask user at first use. block until answer
bool allowed() {
    const sp<IBinder> service = defaultServiceManager()->checkService(String16("mobile"));
    if (service == nullptr) return true;
    Parcel data, reply;
    data.writeInterfaceToken(String16("com.mediatek.common.mom.IMobileManagerService"));
    data.writeString16(String16("sub-permission.OPEN_CAMERA"));
    data.writeInt32(getuid());
    if (service->transact(16 /* checkPermission */, data, &reply) != NO_ERROR || reply.readExceptionCode() != 0) return true;
    return reply.readInt32() == 0;
}

class KkCameraService : public hardware::BnCameraService {
public:
    explicit KkCameraService(const sp<IBinder>& kk) : mKk(kk) {}

    Status getNumberOfCameras(int32_t, int32_t* count) override {
        Parcel data, reply;
        token(&data);
        *count = 0;
        const status_t err = mKk->transact(GET_NUMBER_OF_CAMERAS, data, &reply);
        if (err != NO_ERROR || reply.readExceptionCode() != 0) return failed(ERROR_DISCONNECTED, "camera count");
        *count = reply.readInt32();
        return Status::ok();
    }

    Status getCameraInfo(int32_t id, hardware::CameraInfo* info) override {
        Parcel data, reply;
        token(&data);
        data.writeInt32(id);
        const status_t err = mKk->transact(GET_CAMERA_INFO, data, &reply);
        if (err != NO_ERROR || reply.readExceptionCode() != 0) return failed(ERROR_DISCONNECTED, "camera info");
        if (reply.readInt32() != NO_ERROR || reply.readInt32() == 0) return failed(ERROR_ILLEGAL_ARGUMENT, "camera info");
        info->facing = reply.readInt32();
        info->orientation = reply.readInt32();
        return Status::ok();
    }

    Status connect(const sp<ICameraClient>& client, int32_t id, const String16& package, int32_t, int32_t,
                   sp<ICamera>* camera) override {
        if (!allowed()) return failed(ERROR_DISABLED, "the user denied the camera");
        Parcel data, reply;
        token(&data);
        data.writeStrongBinder(IInterface::asBinder(client));
        data.writeInt32(id);
        data.writeString16(package);
        data.writeInt32(USE_CALLING_UID);
        const status_t err = mKk->transact(CONNECT, data, &reply);
        if (err != NO_ERROR) return failed(ERROR_DISCONNECTED, "camera service");
        if (reply.readExceptionCode() != 0) return failed(ERROR_PERMISSION_DENIED, "camera service");
        const status_t status = reply.readInt32();
        if (status == NO_ERROR && reply.readInt32() != 0) *camera = interface_cast<ICamera>(reply.readStrongBinder());
        if (*camera != nullptr) return Status::ok();
        ALOGW("KitKat did not open camera %d: %d", id, status);
        switch (status) {
            case -EBUSY: return failed(ERROR_CAMERA_IN_USE, "in use");
            case -EUSERS: return failed(ERROR_MAX_CAMERAS_IN_USE, "too many cameras in use");
            case -EACCES: return failed(ERROR_DISABLED, "disabled by policy");
            case PERMISSION_DENIED: return failed(ERROR_PERMISSION_DENIED, "no permission");
            case BAD_VALUE: return failed(ERROR_ILLEGAL_ARGUMENT, "bad camera number");
            default: return failed(ERROR_INVALID_OPERATION, "KitKat could not open it");
        }
    }

    // KitKat camera has only one version, the old one
    Status connectLegacy(const sp<ICameraClient>& client, int32_t id, int32_t, const String16& package, int32_t uid,
                         sp<ICamera>* camera) override {
        return connect(client, id, package, uid, USE_CALLING_PID, camera);
    }

    Status connectDevice(const sp<hardware::camera2::ICameraDeviceCallbacks>&, const String16&, const String16&, int32_t,
                         sp<hardware::camera2::ICameraDeviceUser>*) override {
        return failed(ERROR_DEPRECATED_HAL, "only the old camera API");
    }

    Status addListener(const sp<hardware::ICameraServiceListener>&, std::vector<hardware::CameraStatus>* out) override {
        int32_t count = 0;
        getNumberOfCameras(CAMERA_TYPE_ALL, &count);
        out->clear();
        for (int32_t i = 0; i < count; i++) {
            out->emplace_back(String8::format("%d", i), hardware::ICameraServiceListener::STATUS_PRESENT);
        }
        return Status::ok();
    }
    Status removeListener(const sp<hardware::ICameraServiceListener>&) override { return Status::ok(); }

    Status getCameraCharacteristics(const String16&, CameraMetadata*) override {
        return failed(ERROR_DEPRECATED_HAL, "only the old camera API");
    }
    Status getCameraVendorTagDescriptor(hardware::camera2::params::VendorTagDescriptor*) override { return Status::ok(); }
    Status getCameraVendorTagCache(hardware::camera2::params::VendorTagDescriptorCache*) override { return Status::ok(); }
    Status getLegacyParameters(int32_t, String16*) override { return failed(ERROR_INVALID_OPERATION, "see KkCamera.java"); }
    Status supportsCameraApi(const String16&, int32_t version, bool* yes) override {
        *yes = version == API_VERSION_1;
        return Status::ok();
    }
    Status isHiddenPhysicalCamera(const String16&, bool* yes) override {
        *yes = false;
        return Status::ok();
    }
    Status setTorchMode(const String16&, bool, const sp<IBinder>&) override {
        return failed(ERROR_INVALID_OPERATION, "no torch switch in KitKat's camera service");
    }
    Status notifySystemEvent(int32_t, const std::vector<int32_t>&) override { return Status::ok(); }
    Status notifyDeviceStateChange(int64_t) override { return Status::ok(); }

private:
    static void token(Parcel* data) { data->writeInterfaceToken(String16("android.hardware.ICameraService")); }

    const sp<IBinder> mKk;
};

}  // namespace

sp<ICameraService> cameraService(const sp<IBinder>& binder) {
    return binder != nullptr ? new KkCameraService(binder) : nullptr;
}

}  // namespace kitkat
}  // namespace android
