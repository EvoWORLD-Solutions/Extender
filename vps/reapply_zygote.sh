#!/bin/bash
# reset files changed by patch_zygote.py, apply it again, save one patch per project in ~/patches
cd ~/aosp10 || exit 1
reset() { (cd "$1" && shift && git checkout -q -- "$@"); }
reset bionic libc/bionic/system_property_api.cpp libc/dns/net
reset system/core libprocessgroup libcutils/ashmem-dev.cpp
reset frameworks/base config core telephony wifi native/android native/webview location media/java/android/media/AudioPortEventHandler.java media/jni/android_media_MediaDrm.cpp media/jni/android_media_MediaCrypto.cpp
reset frameworks/av media include camera drm services/mediaextractor
rm -rf frameworks/av/camera/kitkat frameworks/av/media/libstagefright/kitkat frameworks/av/drm/libmediadrm/kitkat && tar xzf ~/av_src.tgz -C frameworks/av || exit 1
(cd frameworks/av && git add -N camera/kitkat media/libstagefright/kitkat drm/libmediadrm/kitkat media/mediaserver/KkService.h)
rm -rf frameworks/base/core/java/com/android/internal/compat10 && tar xzf ~/base_src.tgz -C frameworks/base || exit 1
(cd frameworks/base && git add -N core/java/com/android/internal/compat10 native/android/kk_surface_control.cpp)
python3 ~/patch_zygote.py && python3 ~/patch_wire.py && python3 ~/patch_translators.py && python3 ~/patch_av.py && python3 ~/patch_audio.py && python3 ~/patch_camera.py && python3 ~/patch_omx.py && python3 ~/patch_drm.py && python3 ~/patch_media.py || exit 1
mkdir -p ~/patches
(cd bionic && git diff) > ~/patches/bionic-0001-property-overrides.patch
(cd system/core && git diff -- libprocessgroup libcutils/ashmem-dev.cpp) > ~/patches/system_core-0002-kitkat-cgroups.patch
(cd frameworks/base && git diff) > ~/patches/frameworks_base-0001-zygote-and-service-guard.patch
(cd frameworks/av && git diff) > ~/patches/frameworks_av-0001-media-services.patch
wc -l ~/patches/*
