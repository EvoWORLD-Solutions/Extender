#!/usr/bin/env python3
"""compat10: ACodec and codec list use KitKat media server (media/libstagefright/kitkat/KkOMX.cpp)"""
import os
os.chdir(os.path.expanduser('~/aosp10/frameworks/av/media'))


def sub(path, *pairs):
    s = open(path, encoding='utf-8').read()
    for a, b in pairs:
        assert s.count(a) == 1, (path, s.count(a), a)
        s = s.replace(a, b)
    open(path, 'w', encoding='utf-8').write(s)


sub('libstagefright/Android.bp',
    ('        "OMXClient.cpp",\n', '        "OMXClient.cpp",\n        "kitkat/KkOMX.cpp",\n'),
    ('        "libstagefright_omx_utils",\n        "libRScpp",\n', '        "libstagefright_omx_utils",\n        "libstagefright_xmlparser",\n        "libRScpp",\n'))
sub('libstagefright/xmlparser/Android.bp',
    ('    name: "libstagefright_xmlparser",\n', '    name: "libstagefright_xmlparser",\n    double_loadable: true,  // compat10: libstagefright uses it\n'))
sub('libmedia/include/media/OMXBuffer.h',
    ('struct OMXNodeInstance;\nusing', 'struct OMXNodeInstance;\nnamespace kitkat { class KkOMXNode; }  // compat10\nusing'),
    ('    friend struct OMXNodeInstance;\n', '    friend struct OMXNodeInstance;\n    friend class kitkat::KkOMXNode;\n'))
sub('libstagefright/OMXClient.cpp',
    ('#include <media/omx/1.0/WOmx.h>\n\nnamespace android {\n', '#include <media/omx/1.0/WOmx.h>\n#include <unistd.h>\n\nnamespace android {\n\nnamespace kitkat { sp<IOMX> omx(); }  // compat10: kitkat/KkOMX.cpp\n'),
    ('    sp<IOmx> tOmx = IOmx::getService(name);\n',
     '    if (access("/dev/hwbinder", F_OK) != 0) {  // compat10\n        mOMX = kitkat::omx();\n'
     '        return mOMX == nullptr ? NO_INIT : (status_t) OK;\n    }\n    sp<IOmx> tOmx = IOmx::getService(name);\n'))
sub('libstagefright/OmxInfoBuilder.cpp',
    ('    sp<IOmxStore> omxStore = IOmxStore::getService();\n',
     '    sp<IOmxStore> omxStore = access("/dev/hwbinder", F_OK) != 0 ? kitkat::omxStore() : IOmxStore::getService();  // compat10\n'))
p = 'libstagefright/OmxInfoBuilder.cpp'
s = open(p).read()
i = s.index('namespace android {')
s = (s[:i] + '#include <unistd.h>\n\nnamespace android {\nnamespace kitkat { sp<hardware::media::omx::V1_0::IOmxStore> omxStore(); }  // compat10\n}\n\n' + s[i:])
open(p, 'w').write(s)
# KitKat media.player answer other calls at these numbers
sub('libstagefright/MediaCodecList.cpp',
    ('            defaultServiceManager()->getService(String16("media.player"));\n',
     '            access("/dev/hwbinder", F_OK) != 0 ? nullptr  // compat10\n'
     '                    : defaultServiceManager()->getService(String16("media.player"));\n'))

sub('libstagefright/ACodec.cpp',
    ('#include <media/hardware/HardwareAPI.h>\n', '#include <media/hardware/HardwareAPI.h>\n#include <binder/MemoryDealer.h>  // compat10\n'),
    # buffer in KitKat shared memory. use whole pages: media server round address up to 512 and keep the size
    ('            if (mode != IOMX::kPortModePresetSecureBuffer) {\n                mAllocator[portIndex] = TAllocator',
     '            // compat10: KitKat\'s shared memory, whole pages each (its media server rounds the address up to 512)\n'
     '            const bool kitkat = access("/dev/hwbinder", F_OK) != 0;\n'
     '            sp<MemoryDealer> dealer;\n'
     '            if (kitkat && mode != IOMX::kPortModePresetByteBuffer) return INVALID_OPERATION;\n'
     '            if (kitkat) {\n'
     '                alignedSize = align(bufSize, 4096);\n'
     '                alignedConvSize = align(conversionBufferSize, 4096);\n'
     '                dealer = new MemoryDealer(def.nBufferCountActual * (alignedSize + alignedConvSize), "ACodec");\n'
     '            }\n\n'
     '            if (!kitkat && mode != IOMX::kPortModePresetSecureBuffer) {\n                mAllocator[portIndex] = TAllocator'),
    ('                    info.mCodecData = info.mData;\n                } else {\n                    bool success;\n',
     '                    info.mCodecData = info.mData;\n'
     '                } else if (kitkat) {\n'
     '                    mem = dealer->allocate(alignedSize);\n'
     '                    if (mem == nullptr || mem->pointer() == nullptr) return NO_MEMORY;\n'
     '                    err = mOMXNode->useBuffer(portIndex, mem, &info.mBufferID);\n'
     '                    info.mCodecData = new SharedMemoryBuffer(format, mem);\n'
     '                    info.mCodecData->setRange(0, bufSize);\n'
     '                    info.mCodecRef = mem;\n'
     '                    info.mData = info.mCodecData;\n'
     '                    info.mMemRef = info.mCodecRef;\n'
     '                    if (mConverter[portIndex] != NULL) {\n'
     '                        mem = dealer->allocate(alignedConvSize);\n'
     '                        if (mem == nullptr || mem->pointer() == nullptr) return NO_MEMORY;\n'
     '                        info.mData = new SharedMemoryBuffer(format, mem);\n'
     '                        info.mMemRef = mem;\n'
     '                    }\n'
     '                } else {\n                    bool success;\n'),
    # MediaTek decoder: its private format, size of memory and not of picture
    ('    ALOGV("gralloc usage: %#x(OMX) => %#x(ACodec)", omxUsage, usage);\n',
     '    ALOGV("gralloc usage: %#x(OMX) => %#x(ACodec)", omxUsage, usage);\n'
     '    if (mComponentName.startsWith("OMX.MTK.")) {  // compat10\n'
     '        return setNativeWindowSizeFormatAndUsage(nativeWindow, def.format.video.nStride, def.format.video.nSliceHeight,\n'
     '                0x103 /* HAL_PIXEL_FORMAT_YUV_PRIVATE */, mRotationDegrees, usage, reconnect);\n    }\n'),
    ('    // FIXME: assume that surface is controlled by app (native window\n',
     '    if (mComponentName.startsWith("OMX.MTK.")) {  // compat10: as MediaTek\'s own ACodec\n'
     '        OMX_U32 kept = *minUndequeuedBuffers;\n'
     '        (void)mOMXNode->setParameter((OMX_INDEXTYPE)0x7f00000e, &kept, sizeof(kept));\n    }\n\n'
     '    // FIXME: assume that surface is controlled by app (native window\n'))

# MediaTek decoder can not list its profiles (index 0x0600000f is refused), and app think empty list = can not play
sub('libstagefright/ACodec.cpp',
    ('status_t ACodec::queryCapabilities(\n',
     """// compat10: what the MT6595 decoders play (chip data, levels as the sizes in media_codecs.xml)
static void addKnownProfiles(const char *name, const char *mime, MediaCodecInfo::CapabilitiesWriter *caps) {
    static const struct { const char *mime; uint32_t profile, level; } kKnown[] = {
        { MEDIA_MIMETYPE_VIDEO_AVC, OMX_VIDEO_AVCProfileConstrainedBaseline, OMX_VIDEO_AVCLevel51 },
        { MEDIA_MIMETYPE_VIDEO_AVC, OMX_VIDEO_AVCProfileBaseline, OMX_VIDEO_AVCLevel51 },
        { MEDIA_MIMETYPE_VIDEO_AVC, OMX_VIDEO_AVCProfileMain, OMX_VIDEO_AVCLevel51 },
        { MEDIA_MIMETYPE_VIDEO_AVC, OMX_VIDEO_AVCProfileConstrainedHigh, OMX_VIDEO_AVCLevel51 },
        { MEDIA_MIMETYPE_VIDEO_AVC, OMX_VIDEO_AVCProfileHigh, OMX_VIDEO_AVCLevel51 },
        { MEDIA_MIMETYPE_VIDEO_HEVC, OMX_VIDEO_HEVCProfileMain, OMX_VIDEO_HEVCMainTierLevel5 },
        { MEDIA_MIMETYPE_VIDEO_VP8, OMX_VIDEO_VP8ProfileMain, OMX_VIDEO_VP8Level_Version3 },
        { MEDIA_MIMETYPE_VIDEO_VP9, OMX_VIDEO_VP9Profile0, OMX_VIDEO_VP9Level4 },
        { MEDIA_MIMETYPE_VIDEO_MPEG4, OMX_VIDEO_MPEG4ProfileSimple, OMX_VIDEO_MPEG4Level5 },
        { MEDIA_MIMETYPE_VIDEO_MPEG4, OMX_VIDEO_MPEG4ProfileAdvancedSimple, OMX_VIDEO_MPEG4Level5 },
        { MEDIA_MIMETYPE_VIDEO_H263, OMX_VIDEO_H263ProfileBaseline, OMX_VIDEO_H263Level70 },
        { MEDIA_MIMETYPE_VIDEO_MPEG2, OMX_VIDEO_MPEG2ProfileMain, OMX_VIDEO_MPEG2LevelHL },
        { MEDIA_MIMETYPE_AUDIO_AAC, OMX_AUDIO_AACObjectLC, 0 },
        { MEDIA_MIMETYPE_AUDIO_AAC, OMX_AUDIO_AACObjectHE, 0 },
        { MEDIA_MIMETYPE_AUDIO_AAC, OMX_AUDIO_AACObjectHE_PS, 0 },
    };
    if (access("/dev/hwbinder", F_OK) == 0) return;
    if (strstr(name, "VIDEO.ENCODER") != NULL) {  // values as in media_codecs.xml, not from a data sheet
        if (strcasecmp(mime, MEDIA_MIMETYPE_VIDEO_AVC) == 0) {
            caps->addProfileLevel(OMX_VIDEO_AVCProfileConstrainedBaseline, OMX_VIDEO_AVCLevel41);
            caps->addProfileLevel(OMX_VIDEO_AVCProfileBaseline, OMX_VIDEO_AVCLevel41);
        } else if (strcasecmp(mime, MEDIA_MIMETYPE_VIDEO_HEVC) == 0) {
            caps->addProfileLevel(OMX_VIDEO_HEVCProfileMain, OMX_VIDEO_HEVCMainTierLevel4);
        }
        return;
    }
    if (strstr(name, "ENCODER") != NULL) return;
    for (const auto &k : kKnown) {
        if (strcasecmp(mime, k.mime) == 0) caps->addProfileLevel(k.profile, k.level);
    }
}

status_t ACodec::queryCapabilities(
"""),
    ('        // Color format query\n        // return colors in the order',
     '        if (param.nProfileIndex == 0) addKnownProfiles(name, mime, caps);  // compat10\n\n'
     '        // Color format query\n        // return colors in the order'),
    ('            ALOGW("component %s doesn\'t support profile query.", name);\n',
     '            ALOGW("component %s doesn\'t support profile query.", name);\n'
     '            addKnownProfiles(name, mime, caps);  // compat10\n'))

# MediaTek decoder choose number of pictures itself, take that
sub('libstagefright/ACodec.cpp',
    ('    for (OMX_U32 extraBuffers = 2 + 1; /* condition inside loop */; extraBuffers--) {\n',
     '    const bool mtk = mComponentName.startsWith("OMX.MTK.");  // compat10\n'
     '    for (OMX_U32 extraBuffers = mtk ? 0 : 2 + 1; /* condition inside loop */; extraBuffers--) {\n'),
    ('    err = native_window_set_buffer_count(\n            mNativeWindow.get(), def.nBufferCountActual);\n\n    if (err != 0) {\n        ALOGE("native_window_set_buffer_count failed: %s (%d)", strerror(-err),\n                -err);\n        return err;\n    }\n\n    *bufferCount = def.nBufferCountActual;\n',
     '    if (mtk) {  // compat10\n'
     '        err = mOMXNode->getParameter(OMX_IndexParamPortDefinition, &def, sizeof(def));\n'
     '        if (err != OK) return err;\n'
     '        ALOGI("[%s] %u pictures of %ux%u, %u stay with the window", mComponentName.c_str(), def.nBufferCountActual,\n'
     '                def.format.video.nStride, def.format.video.nSliceHeight, *minUndequeuedBuffers);\n    }\n\n'
     '    err = native_window_set_buffer_count(\n            mNativeWindow.get(), def.nBufferCountActual);\n\n    if (err != 0) {\n        ALOGE("native_window_set_buffer_count failed: %s (%d)", strerror(-err),\n                -err);\n        return err;\n    }\n\n    *bufferCount = def.nBufferCountActual;\n'))
# encoding: surface that KitKat media server make for this codec, and MediaTek encoder
sub('libstagefright/ACodec.cpp',
    ('    status_t err = mCodec->mOMX->createInputSurface(\n            &bufferProducer, &mCodec->mGraphicBufferSource);\n\n    if (err == OK) {\n        err = setupInputSurface();\n',
     '    const bool kitkat = access("/dev/hwbinder", F_OK) != 0;  // compat10\n'
     '    status_t err = kitkat ? kitkat::createInputSurface(mCodec->mOMXNode, &bufferProducer, &mCodec->mGraphicBufferSource)\n'
     '            : mCodec->mOMX->createInputSurface(\n            &bufferProducer, &mCodec->mGraphicBufferSource);\n\n'
     '    if (err == OK && kitkat) {\n'
     '        if (mCodec->mRepeatFrameDelayUs > 0LL) mCodec->mGraphicBufferSource->setRepeatPreviousFrameDelayUs(mCodec->mRepeatFrameDelayUs);\n'
     '        if (mCodec->mCreateInputBuffersSuspended) mCodec->mGraphicBufferSource->setSuspend(true, -1);\n'
     '    } else if (err == OK) {\n        err = setupInputSurface();\n'),
    ('    OMX_VIDEO_PARAM_PROFILELEVELTYPE params;\n    InitOMXParams(&params);\n    params.nPortIndex = portIndex;\n',
     '    if (mComponentName.startsWith("OMX.MTK.")) return OK;  // compat10: they cannot be asked\n'
     '    OMX_VIDEO_PARAM_PROFILELEVELTYPE params;\n    InitOMXParams(&params);\n    params.nPortIndex = portIndex;\n'),
    ('        video_def->eColorFormat = colorFormat;\n    }\n\n    err = mOMXNode->setParameter(\n            OMX_IndexParamPortDefinition, &def, sizeof(def));\n\n    if (err != OK) {\n        ALOGE("[%s] failed to set input port definition',
     '        video_def->eColorFormat = colorFormat;\n'
     '    } else if (mComponentName.startsWith("OMX.MTK.")) {\n'
     '        video_def->eColorFormat = OMX_COLOR_FormatYUV420Planar;  // compat10: else it stays at MediaTek\'s own format\n'
     '    }\n\n    err = mOMXNode->setParameter(\n            OMX_IndexParamPortDefinition, &def, sizeof(def));\n\n    if (err != OK) {\n        ALOGE("[%s] failed to set input port definition'),
    ('        h264type.eLevel = static_cast<OMX_VIDEO_AVCLEVELTYPE>(level);\n    } else {\n        h264type.eProfile = OMX_VIDEO_AVCProfileBaseline;\n#if 0',
     '        h264type.eLevel = static_cast<OMX_VIDEO_AVCLEVELTYPE>(level);\n'
     '        // compat10: newer than KitKat; the plain ones with the tools chosen below mean the same\n'
     '        if (profile == OMX_VIDEO_AVCProfileConstrainedBaseline) h264type.eProfile = OMX_VIDEO_AVCProfileBaseline;\n'
     '        if (profile == OMX_VIDEO_AVCProfileConstrainedHigh) h264type.eProfile = OMX_VIDEO_AVCProfileHigh;\n'
     '    } else {\n        h264type.eProfile = OMX_VIDEO_AVCProfileBaseline;\n#if 0'))
# sleeping core does not count as online. decoder made at quiet moment would keep one thread for whole video
sub('libstagefright/codecs/on2/dec/SoftVPX.cpp',
    ('    cfg.threads = GetCPUCoreCount();\n', '    cfg.threads = GetCPUCoreCount() < 4 ? 4 : GetCPUCoreCount();  // compat10\n'))
p = 'libstagefright/ACodec.cpp'
s = open(p).read()
i = s.index('namespace android {')
s = (s[:i] + 'namespace android {\nnamespace kitkat {  // compat10: kitkat/KkOMX.cpp\nstatus_t createInputSurface(const sp<IOMXNode>& node, sp<IGraphicBufferProducer>* producer, sp<IGraphicBufferSource>* source);\n}\n}\n\n' + s[i:])
open(p, 'w').write(s)
print('codecs connected')
