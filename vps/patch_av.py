#!/usr/bin/env python3
"""compat10: frameworks/av without Android 10 media services. remove each part when its translator is there"""


def sub(path, *pairs):
    s = open(path, encoding='utf-8').read()
    for a, b, n in pairs:
        assert s.count(a) == n, (path, s.count(a), a)
        s = s.replace(a, b)
    open(path, 'w', encoding='utf-8').write(s)


# no codec yet: give empty list, not null. Java side crash on null
sub('frameworks/av/media/libstagefright/MediaCodecList.cpp',
    ('        if (codecList->initCheck() == OK) {\n            sCodecList = codecList;\n',
     '        // compat10: without hwbinder there is no OMX store; the list is then empty\n'
     '        if (codecList->initCheck() == OK || access("/dev/hwbinder", F_OK) != 0) {\n'
     '            sCodecList = codecList;\n', 1),
    ('#include <media/stagefright/MediaCodecList.h>\n', '#include <media/stagefright/MediaCodecList.h>\n#include <unistd.h>\n', 1))

# KitKat has no ashmemd: open /dev/ashmem direct, no library search and log line each time
sub('system/core/libcutils/ashmem-dev.cpp',
    ('    openFdType openFd = nullptr;\n    void* handle', '    openFdType openFd = nullptr;\n    if (access("/dev/hwbinder", F_OK) != 0) return openFd;  // compat10\n    void* handle', 1))
print('PATCH_AV_OK')
