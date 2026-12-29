#!/usr/bin/env python3
"""compat10: MediaDrm and MediaCrypto use KitKat media server (drm/libmediadrm/kitkat/KkDrm.cpp)"""
import os
os.chdir(os.path.expanduser('~/aosp10/frameworks'))


def sub(path, *pairs):
    s = open(path, encoding='utf-8').read()
    for a, b in pairs:
        assert s.count(a) == 1, (path, s.count(a), a)
        s = s.replace(a, b)
    open(path, 'w', encoding='utf-8').write(s)


sub('av/drm/libmediadrm/Android.bp', ('        "DrmHal.cpp",\n', '        "DrmHal.cpp",\n        "kitkat/KkDrm.cpp",\n'))
sub('av/media/libmedia/include/media/IMediaDrmService.h',
    ('struct ICrypto;\nstruct IDrm;\n', 'struct ICrypto;\nstruct IDrm;\n\nnamespace kitkat { sp<IBinder> drmService(); }  // compat10\n'))
for p in ('base/media/jni/android_media_MediaDrm.cpp', 'base/media/jni/android_media_MediaCrypto.cpp',
          'av/media/ndk/NdkMediaDrm.cpp', 'av/media/ndk/NdkMediaCrypto.cpp'):
    sub(p, ('    sp<IServiceManager> sm = defaultServiceManager();\n', ''),
        ('sm->getService(String16("media.drm"))', 'kitkat::drmService()  /* compat10 */'))
