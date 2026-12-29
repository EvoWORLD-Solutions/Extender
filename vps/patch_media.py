#!/usr/bin/env python3
"""compat10: Android 10 media.player and media.extractor as two processes (compat10_mediaserver, compat10_mediaextractor) beside
KitKat media server, that keep its name. libbinder (patch_native.py) change the two names to compat10.media.*. codec come from
KkOMX, sound goes by client of patch_audio.py. run after patch_omx.py and patch_audio.py"""


def sub(path, *pairs):
    s = open(path, encoding='utf-8').read()
    for a, b in pairs:
        assert s.count(a) == 1, (path, s.count(a), a)
        s = s.replace(a, b)
    open(path, 'w', encoding='utf-8').write(s)


A = 'frameworks/av/'
# no media.resource_manager. it take codec away from app by priority, and nobody tell it the priority here
sub(A + 'media/mediaserver/main_mediaserver.cpp',
    ('using namespace android;\n', '#include <private/android_filesystem_config.h>\n#include "KkService.h"  // compat10\n\nusing namespace android;\n'),
    ('    ResourceManagerService::instantiate();\n', '''    const gid_t groups[] = {AID_AUDIO, AID_CAMERA, AID_GRAPHICS, AID_INET, AID_NET_BW_ACCT, AID_SDCARD_R};  // compat10
    LOG_ALWAYS_FATAL_IF(!kitkat::dropRoot(AID_MEDIA, groups, sizeof(groups) / sizeof(groups[0])), "still root");
'''))
sub(A + 'media/mediaserver/Android.bp', ('    name: "mediaserver",\n', '    name: "mediaserver",\n    stem: "compat10_mediaserver",\n'))
# KitKat kernel has no seccomp, so parser is separated only by uid
sub(A + 'services/mediaextractor/main_extractorservice.cpp',
    ('using namespace android;\n', '#include <private/android_filesystem_config.h>\n#include "KkService.h"  // compat10\n\nusing namespace android;\n'),
    ('    SetUpMinijail(kSystemSeccompPolicyPath, kVendorSeccompPolicyPath);\n', '    (void)kSystemSeccompPolicyPath;  // compat10\n    (void)kVendorSeccompPolicyPath;\n'),
    ('    MediaExtractorService::instantiate();\n', '''    MediaExtractorService::instantiate();
    LOG_ALWAYS_FATAL_IF(!kitkat::dropRoot(AID_MEDIA_EX, nullptr, 0), "still root");
'''))
sub(A + 'services/mediaextractor/Android.bp',
    ('    name: "mediaextractor",\n', '    name: "mediaextractor",\n    stem: "compat10_mediaextractor",\n'),
    ('    include_dirs: ["frameworks/av/media/libmedia"],\n', '    include_dirs: ["frameworks/av/media/libmedia", "frameworks/av/media/mediaserver"],\n'))

# watch codec service need /dev/hwbinder. open it = process end
for f in ('MediaPlayerService.cpp', 'MediaRecorderClient.cpp'):
    sub(A + 'media/libmediaplayerservice/' + f,
        ('    {\n        using ::android::hidl::base::V1_0::IBase;\n',
         '    if (access("/dev/hwbinder", F_OK) == 0) {  // compat10\n        using ::android::hidl::base::V1_0::IBase;\n'))
sub(A + 'media/libstagefright/StagefrightPluginLoader.cpp',
    ('    if (android::base::GetIntProperty("debug.stagefright.ccodec", 1) == 0) {\n',
     '    if (access("/dev/hwbinder", F_OK) != 0 || android::base::GetIntProperty("debug.stagefright.ccodec", 1) == 0) {  // compat10\n'),
    ('namespace android {\n\n/* static */ Mutex', '#include <unistd.h>\n\nnamespace android {\n\n/* static */ Mutex'))
# KitKat has old (OMA) copy protection service, r47 wait for it forever. use r47 answer for phone without one
sub(A + 'drm/libdrmframework/DrmManagerClientImpl.cpp',
    ('        if (property_get("drm.service.enabled", value, NULL) == 0) {\n',
     '        if (access("/dev/hwbinder", F_OK) != 0 || property_get("drm.service.enabled", value, NULL) == 0) {  // compat10\n'),
    ('using namespace android;\n', '#include <unistd.h>\n\nusing namespace android;\n'))
# microphone: StagefrightRecorder -> IMediaRecorderClient of app -> KitKat openRecord -> same way back
sub(A + 'media/libaudioclient/IAudioFlinger.cpp',
    ('class BpAudioFlinger : public BpInterface<IAudioFlinger>\n', '''// compat10: who opens recordings started by this thread (nullptr: this process). The caller keeps the reference
static __thread IBinder* gKkRecordVia;
void kkSetRecordVia(IBinder* via) { gKkRecordVia = via; }

class BpAudioFlinger : public BpInterface<IAudioFlinger>
'''))
sub(A + 'media/libmediaplayerservice/StagefrightRecorder.cpp',
    ('sp<MediaCodecSource> StagefrightRecorder::createAudioSource() {\n',
     'void kkSetRecordVia(IBinder* via);  // compat10, libaudioclient\n\nsp<MediaCodecSource> StagefrightRecorder::createAudioSource() {\n'),
    ('    sp<AudioSource> audioSource =\n        new AudioSource(\n',
     '    kkSetRecordVia(mListener != nullptr ? IInterface::asBinder(mListener).get() : nullptr);\n    sp<AudioSource> audioSource =\n        new AudioSource(\n'),
    ('    status_t err = audioSource->initCheck();\n', '    kkSetRecordVia(nullptr);\n    status_t err = audioSource->initCheck();\n'))
sub(A + 'media/libmedia/IMediaRecorderClient.cpp',
    ('        default:\n            return BBinder::onTransact(code, data, reply, flags);\n', '''        case 0x00c10a11: {  // compat10: our media service asks us to open the microphone
            if (IPCThreadState::self()->getCallingUid() != 1013 /* AID_MEDIA */) return PERMISSION_DENIED;
            const sp<IBinder> flinger = defaultServiceManager()->checkService(String16("media.audio_flinger"));
            if (flinger == nullptr) return NAME_NOT_FOUND;
            Parcel answer;
            const status_t err = flinger->transact(2 /* openRecord */, data, &answer);
            return err != NO_ERROR ? err : reply->appendFrom(&answer, 0, answer.dataSize());
        }
        default:
            return BBinder::onTransact(code, data, reply, flags);
'''),
    ('\nenum {\n    NOTIFY', '\n}  // namespace android\n#include <binder/IPCThreadState.h>\n#include <binder/IServiceManager.h>\nnamespace android {\n\nenum {\n    NOTIFY'))
print('PATCH_MEDIA_OK')
