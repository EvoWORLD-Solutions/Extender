#!/usr/bin/env python3
"""compat10: Android 10 camera client talk to KitKat media.camera (camera/kitkat/KkCameraService.cpp)
first 20 (3) calls of ICamera and ICameraClient are same in both, checked in phone's libcamera_client.so"""
import os
os.chdir(os.path.expanduser('~/aosp10/frameworks'))


def sub(path, *pairs):
    s = open(path, encoding='utf-8').read()
    for a, b in pairs:
        assert s.count(a) == 1, (path, s.count(a), a)
        s = s.replace(a, b)
    open(path, 'w', encoding='utf-8').write(s)


FACTORY = ('namespace android {\nnamespace kitkat {  // compat10: camera/kitkat/KkCameraService.cpp\n'
           'sp<hardware::ICameraService> cameraService(const sp<IBinder>& binder);\n}  // namespace kitkat\n}  // namespace android\n\n')

sub('av/camera/Android.bp', ('        "CameraBase.cpp",\n', '        "CameraBase.cpp",\n        "kitkat/KkCameraService.cpp",\n'))
s = open('av/camera/CameraBase.cpp').read()
i = s.index('namespace android {')
s = s[:i] + FACTORY + s[i:]
a = 'gCameraService = interface_cast<::android::hardware::ICameraService>(binder);'
assert s.count(a) == 1
open('av/camera/CameraBase.cpp', 'w').write(s.replace(a, 'gCameraService = kitkat::cameraService(binder);  // compat10'))

p = 'av/camera/ndk/impl/ACameraManager.cpp'
s = open(p).read()
i = s.index('using namespace android')
a = 'interface_cast<hardware::ICameraService>(binder)'
assert s.count(a) == 1, s.count(a)
open(p, 'w').write((s[:i] + FACTORY + s[i:]).replace(a, 'kitkat::cameraService(binder)  /* compat10 */'))

# buffer queue: KitKat camera service get translator before ours (libgui/kitkat)
p = 'av/camera/ICamera.cpp'
s = open(p).read()
i = s.index('namespace android {')
s = (s[:i] + 'namespace android {\nnamespace kitkat {  // compat10: libgui/kitkat/KkGraphicBufferProducer.cpp\n'
     'sp<IBinder> binderForKitKat(const sp<IGraphicBufferProducer>& queue);\n}  // namespace kitkat\n}  // namespace android\n\n' + s[i:])
for v in ('bufferProducer', 'callbackProducer'):
    a = 'sp<IBinder> b(IInterface::asBinder(%s));' % v
    s = s.replace(a, 'sp<IBinder> b(android::kitkat::binderForKitKat(%s));  // compat10' % v)
assert s.count('binderForKitKat(') >= 3
# recording: KitKat know only "data" and "metadata" buffer (yes or no), no queue, no frame handle
a = '        data.writeInt32(videoBufferMode);\n'
assert s.count(a) == 1
s = s.replace(a, '        if (videoBufferMode == VIDEO_BUFFER_MODE_BUFFER_QUEUE) return INVALID_OPERATION;  // compat10\n' + a)
a = '        ALOGV("setVideoTarget");\n        Parcel data, reply;\n'
assert s.count(a) == 1
s = s.replace(a, '        if (true) return bufferProducer == nullptr ? (status_t) NO_ERROR : (status_t) INVALID_OPERATION;  // compat10\n' + a)
open(p, 'w').write(s)

# vendor tag is only in newer camera driver
p = 'base/core/jni/android_hardware_camera2_CameraMetadata.cpp'
a = ('static jint CameraMetadata_setupGlobalVendorTagDescriptor(JNIEnv *env, jobject thiz) {\n')
sub(p, (a, a + '    if (env != nullptr) return OK;  // compat10\n'))
print('camera connected')
