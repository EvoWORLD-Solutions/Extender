#!/usr/bin/env python3
"""compat10: Android 10 sound client (libaudioclient) talk to KitKat media.audio_flinger and media.audio_policy
checked with phone's libmedia.so: MediaTek kept KitKat calls and shared buffer layout, only added
calls from 0x7fff0000. not possible: faster or slower play at same pitch, fade (volume shaper), choose device"""
import re

D = 'frameworks/av/media/libaudioclient/'
H = D + 'include/media/'


def sub(path, *pairs):
    s = open(path, encoding='utf-8').read()
    for a, b in pairs:
        assert s.count(a) == 1, (path, s.count(a), a)
        s = s.replace(a, b)
    open(path, 'w', encoding='utf-8').write(s)


def body(path, start, new):
    """replace body of method (4 spaces deep) that begin with start"""
    s = open(path, encoding='utf-8').read()
    i = s.index(start)
    a = s.index('\n    {\n', i) + 1 if '\n    {\n' in s[i:i + 1500] else s.index('{\n', i)
    b = s.index('\n    }\n', a)
    open(path, 'w', encoding='utf-8').write(s[:a] + ('    {' if s[a] == ' ' else '{') + new.rstrip('\n') + s[b:])


def cut(path, start, end):
    s = open(path, encoding='utf-8').read()
    a = s.index(start)
    b = s.index(end, a)
    open(path, 'w', encoding='utf-8').write(s[:a] + s[b:])


# shared buffer
P = 'frameworks/av/include/private/media/AudioTrackShared.h'
import os
if not os.path.exists(P) or os.path.islink(P):
    P = os.path.realpath(P)
s = open(P, encoding='utf-8').read()

# 1. KitKat layout, 64 bytes
a = s.index('    volatile int32_t mStop;')
b = s.index('    volatile uint32_t mUnderrunFrames;', a)
s = s[:a] + s[b:]
a = s.index('    volatile uint32_t mUnderrunCount;')
s = s[:a] + s[s.index('\n', a) + 1:]
a = s.index('struct AudioTrackSharedStatic {')
b = s.index('};', a)
s = s[:a] + '''struct AudioTrackSharedStatic {
    // compat10: KitKat's queue with one entry, written by hand
    volatile int32_t mAck;
    volatile int32_t mSequence;
    uint32_t mLoopStart;
    uint32_t mLoopEnd;
    int32_t  mLoopCount;
    uint32_t mBufferPosition;
''' + s[b:]
s = s.replace('                uint32_t    mPad1;      // unused\n',
              '                uint32_t    frameCount_;    // compat10: the size the server chose\n', 1)
s = s.replace('                gain_minifloat_packed_t mVolumeLR;\n', '                uint32_t    mVolumeLR;      // compat10: 2 x U4.12\n', 1)
s = s.replace('                PlaybackRateQueue::Shared mPlaybackRateQueue;\n', '', 1)
s = s.replace('                ExtendedTimestampQueue::Shared mExtendedTimestampQueue;\n', '', 1)
s = re.sub(r'    volatile    uint32_t   mBufferSizeInFrames;[^\n]*\n', '', s, 1)

# 2. what app side do with it
s = s.replace('''        (void) mTimestampObserver.poll(mTimestamp);
''', '''        // compat10: KitKat has no timestamps in the shared buffer
        mTimestamp.clear();
        mTimestamp.mPosition[ExtendedTimestamp::LOCATION_SERVER] = mCblk->mServer;
        mTimestamp.mTimeNs[ExtendedTimestamp::LOCATION_SERVER] = systemTime();
        AudioTimestamp shown;
        if (mKkTimestamp && mKkTimestamp(shown) == OK) {
            mTimestamp.mPosition[ExtendedTimestamp::LOCATION_KERNEL] = shown.mPosition;
            mTimestamp.mTimeNs[ExtendedTimestamp::LOCATION_KERNEL] =
                    shown.mTime.tv_sec * 1000000000LL + shown.mTime.tv_nsec;
        }
''', 1)
s = s.replace('''    virtual void stop() { }; // called by client in AudioTrack::stop()
''', '''    virtual void stop() { }; // called by client in AudioTrack::stop()

    // compat10: asks the server what was heard last
    std::function<status_t(AudioTimestamp&)> mKkTimestamp;
''', 1)
s = s.replace('    ExtendedTimestampQueue::Observer mTimestampObserver;\n', '', 1)
s = s.replace('''          clientInServer),
          mPlaybackRateMutator(&cblk->mPlaybackRateQueue) {''', '''          clientInServer) {''', 1)
s = s.replace('        mCblk->mVolumeLR = volumeLR;\n', '''        const uint32_t l = (uint32_t)(float_from_gain(gain_minifloat_unpack_left(volumeLR)) * 0x1000);
        const uint32_t r = (uint32_t)(float_from_gain(gain_minifloat_unpack_right(volumeLR)) * 0x1000);
        mCblk->mVolumeLR = (r > 0x1000 ? 0x1000 : r) << 16 | (l > 0x1000 ? 0x1000 : l);
''', 1)
s = s.replace('    void        setPlaybackRate(const AudioPlaybackRate& playbackRate) {\n        mPlaybackRateMutator.push(playbackRate);\n',
              '    void        setPlaybackRate(const AudioPlaybackRate& /*playbackRate*/) {  // compat10: not on KitKat\n', 1)
s = s.replace('        return mCblk->u.mStreaming.mUnderrunCount;\n', '''        const uint32_t frames = mCblk->u.mStreaming.mUnderrunFrames;
        if (frames != mKkLastFrames) {
            mKkLastFrames = frames;
            mKkUnderruns++;
        }
        return mKkUnderruns;
''', 1)
s = s.replace('    PlaybackRateQueue::Mutator   mPlaybackRateMutator;\n',
              '    mutable uint32_t mKkLastFrames = 0, mKkUnderruns = 0;\n', 1)
a = s.index('    StaticAudioTrackSingleStateQueue::Mutator   mMutator;')
b = s.index('};', a)
s = s[:a] + '    size_t mKkLoopStart = 0, mKkLoopEnd = 0;\n    int mKkLoopCount = 0;\n' + s[b:]

# 3. server side is not used here
a = s.index('// Proxy used by AudioFlinger server\nclass ServerProxy')
b = s.rindex('// ----', 0, s.rindex('}', 0, s.rindex('#endif')))
assert b > a
s = s[:a] + s[b:]
s = s.replace('#include <utils/RefBase.h>\n', '#include <functional>\n#include <utils/RefBase.h>\n#include <utils/Timers.h>\n', 1)
open(P, 'w', encoding='utf-8').write(s)

C = D + 'AudioTrackShared.cpp'
s = open(C, encoding='utf-8').read()
s = s.replace('''    , mVolumeLR(GAIN_MINIFLOAT_PACKED_UNITY), mSampleRate(0), mSendLevel(0)
    , mBufferSizeInFrames(0)
''', '''    , mVolumeLR(0x10001000), mSampleRate(0), mSendLevel(0)
''', 1)
s = s.replace('    , mTimestampObserver(&cblk->mExtendedTimestampQueue)\n', '', 1)
s = re.sub(r'    // for server to read\n    android_atomic_release_store\(clippedSize[^\n]*\n', '', s, 1)
s = s.replace('static uint32_t incrementSequence(', '__attribute__((unused)) static uint32_t incrementSequence(', 1)
a = s.index('void AudioTrackClientProxy::sendStreamingFlushStop(bool flush)')
b = s.index('\n}\n', a)
s = s[:a] + '''void AudioTrackClientProxy::sendStreamingFlushStop(bool flush)
{
    // compat10: KitKat server drop everything when this number change. it has no stop position
    if (flush) android_atomic_inc(&mCblk->u.mStreaming.mFlush);''' + s[b:]
a = s.index('uint32_t ClientProxy::setBufferSizeInFrames(')
a = s.index('{\n', a) + 2
s = s[:a] + '''    size = mFrameCount;  // compat10: KitKat starts to play only when the whole buffer is full
''' + s[a:]
a = s.index('StaticAudioTrackClientProxy::StaticAudioTrackClientProxy(')
b = s.index('ServerProxy::ServerProxy(')
b = s.rindex('// ----', a, b)
s = s[:a] + '''StaticAudioTrackClientProxy::StaticAudioTrackClientProxy(audio_track_cblk_t* cblk, void *buffers,
        size_t frameCount, size_t frameSize)
    : AudioTrackClientProxy(cblk, buffers, frameCount, frameSize)
{
}

void StaticAudioTrackClientProxy::flush()
{
    LOG_ALWAYS_FATAL("static flush");
}

void StaticAudioTrackClientProxy::stop()
{
}

void StaticAudioTrackClientProxy::setLoop(size_t loopStart, size_t loopEnd, int loopCount)
{
    AudioTrackSharedStatic& q = mCblk->u.mStatic;
    mKkLoopStart = loopStart;
    mKkLoopEnd = loopEnd;
    mKkLoopCount = loopCount;
    const int32_t sequence = q.mSequence;
    android_atomic_release_store(sequence + 1, &q.mSequence);  // odd: being written
    android_memory_barrier();
    q.mLoopStart = loopStart;
    q.mLoopEnd = loopEnd;
    q.mLoopCount = loopCount;
    android_atomic_release_store(sequence + 2, &q.mSequence);
}

void StaticAudioTrackClientProxy::setBufferPosition(size_t /*position*/)
{
    // compat10: KitKat server start from beginning after stop, can not jump
}

void StaticAudioTrackClientProxy::setBufferPositionAndLoop(size_t /*position*/, size_t loopStart,
        size_t loopEnd, int loopCount)
{
    setLoop(loopStart, loopEnd, loopCount);
}

size_t StaticAudioTrackClientProxy::getBufferPosition()
{
    const size_t position = mCblk->u.mStatic.mBufferPosition;
    return position < mFrameCount ? position : mFrameCount;
}

void StaticAudioTrackClientProxy::getBufferPositionAndLoopCount(size_t *position, int *loopCount)
{
    if (position != NULL) *position = getBufferPosition();
    if (loopCount != NULL) *loopCount = mKkLoopCount;
}

}   // namespace android
'''
open(C, 'w', encoding='utf-8').write(s)

# IAudioTrack, IAudioPolicyService: KitKat numbers
sub(D + 'IAudioTrack.cpp',
    ('    SET_PARAMETERS,\n    SELECT_PRESENTATION,\n    GET_TIMESTAMP,\n    SIGNAL,\n    APPLY_VOLUME_SHAPER,\n',
     '    SET_PARAMETERS = IBinder::FIRST_CALL_TRANSACTION + 10,  // compat10\n    GET_TIMESTAMP,\n    SIGNAL,\n'
     '    SELECT_PRESENTATION = 1000,\n    APPLY_VOLUME_SHAPER,\n'))

s = open(D + 'IAudioPolicyService.cpp', encoding='utf-8').read()
a = s.index('enum {\n    SET_DEVICE_CONNECTION_STATE')
b = s.index('};', a)
old = re.findall(r'^    ([A-Z0-9_]+)', s[a:b], re.M)
kk = '''SET_DEVICE_CONNECTION_STATE GET_DEVICE_CONNECTION_STATE SET_PHONE_STATE SET_RINGER_MODE SET_FORCE_USE GET_FORCE_USE
GET_OUTPUT START_OUTPUT STOP_OUTPUT RELEASE_OUTPUT GET_INPUT_FOR_ATTR START_INPUT STOP_INPUT RELEASE_INPUT INIT_STREAM_VOLUME
SET_STREAM_VOLUME GET_STREAM_VOLUME GET_STRATEGY_FOR_STREAM GET_OUTPUT_FOR_EFFECT REGISTER_EFFECT UNREGISTER_EFFECT
IS_STREAM_ACTIVE IS_SOURCE_ACTIVE GET_DEVICES_FOR_STREAM QUERY_DEFAULT_PRE_PROCESSING SET_EFFECT_ENABLED
IS_STREAM_ACTIVE_REMOTELY IS_OFFLOAD_SUPPORTED'''.split()
assert set(kk) <= set(old), set(kk) - set(old)
# only system make these calls, and they mean other thing on KitKat. never send them. server answer nothing to unknown one
for name in 'START_OUTPUT STOP_OUTPUT RELEASE_OUTPUT GET_INPUT_FOR_ATTR START_INPUT STOP_INPUT RELEASE_INPUT IS_OFFLOAD_SUPPORTED'.split():
    kk[kk.index(name)] = 'KK_' + name
s = s[:a] + 'enum {  // compat10: KitKat\'s calls first\n    ' + ' = IBinder::FIRST_CALL_TRANSACTION,\n    '.join([kk[0], '']) \
    + ',\n    '.join(kk[1:]) + ',\n    ' + ' = 1000,\n    '.join([next(n for n in old if n not in kk), '']) \
    + ',\n    '.join([n for n in old if n not in kk][1:]) + '\n' + s[b:]
s = s.replace('''        data.writeInt32(static_cast <uint32_t>(stream));
        remote()->transact(GET_OUTPUT, data, &reply);
''', '''        data.writeInt32(static_cast <uint32_t>(stream));
        for (int i = 0; i < 5; i++) data.writeInt32(0);  // compat10: any rate, format, channels, flags; no offload
        remote()->transact(GET_OUTPUT, data, &reply);
''', 1)
open(D + 'IAudioPolicyService.cpp', 'w', encoding='utf-8').write(s)

# IAudioFlinger
F = D + 'IAudioFlinger.cpp'
s = open(F, encoding='utf-8').read()
a = s.index('enum {\n    CREATE_TRACK')
b = s.index('};', a)
e = s[a:b].replace('    SET_RECORD_SILENCED,\n', '').replace('    LIST_AUDIO_PORTS,', '    SET_RECORD_SILENCED = 1000,\n    LIST_AUDIO_PORTS,')
assert e.count('SET_RECORD_SILENCED') == 1 and 'LOW_RAM_DEVICE,\n    SET_RECORD' in e, e
s = s[:a] + e + s[b:]
s = s.replace('class BpAudioFlinger : public', r'''// compat10: KitKat's calls
static const String16 kKkPolicy("android.media.IAudioPolicyService");

static sp<IBinder> kkPolicy() { return defaultServiceManager()->checkService(String16("media.audio_policy")); }

static audio_stream_type_t kkStream(const audio_attributes_t& attr) {
    if ((attr.flags & AUDIO_FLAG_AUDIBILITY_ENFORCED) != 0) return AUDIO_STREAM_ENFORCED_AUDIBLE;
    if ((attr.flags & AUDIO_FLAG_SCO) != 0) return AUDIO_STREAM_BLUETOOTH_SCO;
    switch (attr.usage) {
        case AUDIO_USAGE_VOICE_COMMUNICATION: return AUDIO_STREAM_VOICE_CALL;
        case AUDIO_USAGE_VOICE_COMMUNICATION_SIGNALLING: return AUDIO_STREAM_DTMF;
        case AUDIO_USAGE_ASSISTANCE_SONIFICATION: return AUDIO_STREAM_SYSTEM;
        case AUDIO_USAGE_ALARM: return AUDIO_STREAM_ALARM;
        case AUDIO_USAGE_NOTIFICATION_TELEPHONY_RINGTONE: return AUDIO_STREAM_RING;
        case AUDIO_USAGE_NOTIFICATION:
        case AUDIO_USAGE_NOTIFICATION_COMMUNICATION_REQUEST:
        case AUDIO_USAGE_NOTIFICATION_COMMUNICATION_INSTANT:
        case AUDIO_USAGE_NOTIFICATION_COMMUNICATION_DELAYED:
        case AUDIO_USAGE_NOTIFICATION_EVENT: return AUDIO_STREAM_NOTIFICATION;
        default: return AUDIO_STREAM_MUSIC;
    }
}

/** MediaTek's question "... is trying to record": KitKat asks it in the app, so we have to as well. Waits for the answer. */
static bool kkMayRecord(uid_t uid) {
    const sp<IBinder> service = defaultServiceManager()->checkService(String16("mobile"));
    if (service == nullptr) return true;
    Parcel data, reply;
    data.writeInterfaceToken(String16("com.mediatek.common.mom.IMobileManagerService"));
    data.writeString16(String16("sub-permission.RECORD_MIC"));
    data.writeInt32(uid);
    if (service->transact(16 /* checkPermission */, data, &reply) != NO_ERROR || reply.readExceptionCode() != 0) return true;
    return reply.readInt32() == 0;
}

static audio_port_handle_t kkPort() {
    static std::atomic<int> sNext{1000};
    return sNext++;
}

/** KitKat's IAudioRecord. */
class KkAudioRecord : public media::BnAudioRecord {
public:
    explicit KkAudioRecord(const sp<IBinder>& kk) : mKk(kk) {}

    sp<IMemory> cblk() {
        Parcel reply;
        return call(1, 0, 0, &reply) == NO_ERROR ? interface_cast<IMemory>(reply.readStrongBinder()) : nullptr;
    }
    binder::Status start(int event, int session) override {
        Parcel reply;
        status_t status = call(2, event, session, &reply);
        if (status == NO_ERROR) status = reply.readInt32();
        return binder::Status::fromStatusT(status);
    }
    binder::Status stop() override {
        Parcel reply;
        call(3, 0, 0, &reply);
        return binder::Status::ok();
    }
    binder::Status getActiveMicrophones(std::vector<media::MicrophoneInfo>*) override { return binder::Status::ok(); }
    binder::Status setPreferredMicrophoneDirection(int) override { return no(); }
    binder::Status setPreferredMicrophoneFieldDimension(float) override { return no(); }
    // The death of the server matters, not of this object
    status_t linkToDeath(const sp<DeathRecipient>& r, void* cookie, uint32_t flags) override {
        return mKk->linkToDeath(r, cookie, flags);
    }
    status_t unlinkToDeath(const wp<DeathRecipient>& r, void* cookie, uint32_t flags, wp<DeathRecipient>* out) override {
        return mKk->unlinkToDeath(r, cookie, flags, out);
    }

private:
    static binder::Status no() { return binder::Status::fromStatusT(INVALID_OPERATION); }
    status_t call(uint32_t code, int a, int b, Parcel* reply) {
        Parcel data;
        data.writeInterfaceToken(String16("android.media.IAudioRecord"));
        if (code == 2) {
            data.writeInt32(a);
            data.writeInt32(b);
        }
        return mKk->transact(code, data, reply);
    }
    const sp<IBinder> mKk;
};

class BpAudioFlinger : public''', 1)
s = s.replace('#include "IAudioFlinger.h"\n', '#include "IAudioFlinger.h"\n', 1)
s = s.replace('#include <binder/Parcel.h>\n',
              '#include <atomic>\n#include <android/media/BnAudioRecord.h>\n#include <binder/IServiceManager.h>\n#include <binder/Parcel.h>\n'
              '#include <system/audio.h>\n', 1)
open(F, 'w', encoding='utf-8').write(s)

body(F, 'virtual sp<IAudioTrack> createTrack(', r'''
        const audio_format_t format = input.config.format;
        const uint32_t channels = audio_channel_count_from_out_mask(input.config.channel_mask);
        const size_t frameSize = audio_is_linear_pcm(format) ? channels * audio_bytes_per_sample(format) : 1;
        const audio_stream_type_t stream = kkStream(input.attr);
        uint32_t wanted = input.flags & (AUDIO_OUTPUT_FLAG_FAST | AUDIO_OUTPUT_FLAG_DEEP_BUFFER);
        *status = BAD_VALUE;
        if (audio_is_linear_pcm(format) && format != AUDIO_FORMAT_PCM_16_BIT) return nullptr;

        const sp<IBinder> policy = kkPolicy();
        if (policy == nullptr) { *status = NO_INIT; return nullptr; }
        audio_io_handle_t io;
        {
            Parcel data, reply;
            data.writeInterfaceToken(kKkPolicy);
            data.writeInt32(stream);
            data.writeInt32(input.config.sample_rate);
            data.writeInt32(format);
            data.writeInt32(input.config.channel_mask);
            data.writeInt32(wanted);
            data.writeInt32(0);  // no offload
            policy->transact(7 /* GET_OUTPUT */, data, &reply);
            io = reply.readInt32();
        }
        if (io == AUDIO_IO_HANDLE_NONE) {
            ALOGE("compat10: no output for stream %d, %u Hz", stream, input.config.sample_rate);
            return nullptr;
        }
        const uint32_t afRate = sampleRate(io);
        const size_t afFrames = frameCount(io);
        const uint32_t afLatency = latency(io);
        if (afRate == 0 || afFrames == 0) { *status = NO_INIT; return nullptr; }
        const uint32_t rate = input.config.sample_rate != 0 ? input.config.sample_rate : afRate;

        // As KitKat's own AudioTrack: enough for the mixer, one more part when it has to convert the rate
        const uint32_t parts = rate == afRate ? 2 : 3;
        size_t frames = input.frameCount;
        if (input.sharedBuffer != 0) {
            frames = input.sharedBuffer->size() / frameSize;
        } else if (!(wanted & AUDIO_OUTPUT_FLAG_FAST)) {
            const uint32_t period = 1000 * afFrames / afRate;
            const uint32_t count = std::max(parts, period != 0 ? afLatency / period : 0);
            const size_t least = (size_t) ((uint64_t) afFrames * rate * count / afRate * std::max(1.0f, input.speed));
            if (frames < least) frames = least;
        }

        Parcel data, reply;
        data.writeInterfaceToken(IAudioFlinger::getInterfaceDescriptor());
        data.writeInt32(stream);
        data.writeInt32(rate);
        data.writeInt32(format);
        data.writeInt32(input.config.channel_mask);
        data.writeInt32(frames);
        data.writeInt32((wanted & AUDIO_OUTPUT_FLAG_FAST) ? 2 /* TRACK_FAST */ : 0);
        if (input.sharedBuffer != 0) {
            data.writeInt32(1);
            data.writeStrongBinder(IInterface::asBinder(input.sharedBuffer));
        } else {
            data.writeInt32(0);
        }
        data.writeInt32(io);
        data.writeInt32(input.clientInfo.clientTid);
        data.writeInt32(input.sessionId);
        data.writeInt32(input.clientInfo.clientUid);
        *status = remote()->transact(CREATE_TRACK, data, &reply);
        if (*status != NO_ERROR) return nullptr;
        const int32_t got = reply.readInt32();
        output.sessionId = (audio_session_t) reply.readInt32();
        reply.readString8();  // a name for logs
        *status = reply.readInt32();
        sp<IAudioTrack> track = interface_cast<IAudioTrack>(reply.readStrongBinder());
        if (*status != NO_ERROR || track == nullptr) {
            ALOGE("compat10: createTrack stream %d, %u Hz, format %#x, channels %#x, %zu frames: %d", stream, rate, format,
                    input.config.channel_mask, frames, *status);
            if (*status == NO_ERROR) *status = NO_INIT;
            return nullptr;
        }
        const sp<IMemory> memory = track->getCblk();
        if (memory == nullptr || memory->pointer() == nullptr) { *status = NO_MEMORY; return nullptr; }
        frames = ((const uint32_t*) memory->pointer())[1];  // the size the server chose

        output.flags = (audio_output_flags_t) ((got & 2) ? input.flags : input.flags & ~AUDIO_OUTPUT_FLAG_FAST);
        output.frameCount = frames;
        size_t most = (got & 2) ? frames : frames / parts;
        if (input.notificationsPerBuffer > 0) most = std::min(most, frames / input.notificationsPerBuffer);
        output.notificationFrameCount = input.notificationFrameCount == 0 || input.notificationFrameCount > most
                ? most : input.notificationFrameCount;
        if (input.sharedBuffer != 0) output.notificationFrameCount = 0;
        output.selectedDeviceId = AUDIO_PORT_HANDLE_NONE;
        output.sampleRate = rate;
        output.afFrameCount = afFrames;
        output.afSampleRate = afRate;
        output.afLatencyMs = afLatency;
        output.outputId = io;
        output.portId = kkPort();
        return track;
''')
body(F, 'virtual sp<media::IAudioRecord> createRecord(', r'''
        const audio_format_t format = input.config.format;
        const uint32_t channels = audio_channel_count_from_in_mask(input.config.channel_mask);
        *status = BAD_VALUE;
        if (format != AUDIO_FORMAT_PCM_16_BIT || channels == 0) return nullptr;
        if (!kkMayRecord(input.clientInfo.clientUid)) {
            ALOGW("compat10: recording denied");
            *status = PERMISSION_DENIED;
            return nullptr;
        }
        const uint32_t rate = input.config.sample_rate != 0 ? input.config.sample_rate : 44100;
        audio_source_t source = input.attr.source;
        if (source == AUDIO_SOURCE_DEFAULT || source == AUDIO_SOURCE_UNPROCESSED) source = AUDIO_SOURCE_MIC;
        if (source == AUDIO_SOURCE_VOICE_PERFORMANCE) source = AUDIO_SOURCE_VOICE_RECOGNITION;
        audio_session_t session = input.sessionId;
        if (session == AUDIO_SESSION_ALLOCATE) {
            session = (audio_session_t) newAudioUniqueId(AUDIO_UNIQUE_ID_USE_SESSION);
        }

        const size_t least = 2 * getInputBufferSize(rate, format, input.config.channel_mask) / (channels * 2);
        if (least == 0) {
            ALOGE("compat10: no recording with %u Hz, channels %#x", rate, input.config.channel_mask);
            return nullptr;
        }
        // At least 200 ms of room: MediaRecorder asks for 46 ms, too little here (overruns). How often the app is called does not change
        const size_t wanted = std::max(least, input.frameCount);
        const size_t frames = std::max(wanted, static_cast<size_t>(rate / 5));

        const sp<IBinder> policy = kkPolicy();
        if (policy == nullptr) { *status = NO_INIT; return nullptr; }
        audio_io_handle_t io;
        {
            Parcel data, reply;
            data.writeInterfaceToken(kKkPolicy);
            data.writeInt32(source);
            data.writeInt32(rate);
            data.writeInt32(format);
            data.writeInt32(input.config.channel_mask);
            data.writeInt32(session);
            policy->transact(11 /* GET_INPUT */, data, &reply);
            io = reply.readInt32();
        }
        if (io == AUDIO_IO_HANDLE_NONE) {
            ALOGE("compat10: no input for source %d, %u Hz", source, rate);
            return nullptr;
        }

        Parcel data, reply;
        data.writeInterfaceToken(IAudioFlinger::getInterfaceDescriptor());
        data.writeInt32(io);
        data.writeInt32(rate);
        data.writeInt32(format);
        data.writeInt32(input.config.channel_mask);
        data.writeInt32(frames);
        data.writeInt32(0);   // not the fast kind
        data.writeInt32(-1);  // its thread
        data.writeInt32(session);
        // For MediaRecorder the app makes this call (patch_media.py): KitKat wants the caller itself to hold RECORD_AUDIO
        *status = gKkRecordVia != nullptr ? gKkRecordVia->transact(0x00c10a11, data, &reply) : remote()->transact(CREATE_RECORD, data, &reply);
        sp<KkAudioRecord> record;
        if (*status == NO_ERROR) {
            reply.readInt32();
            session = (audio_session_t) reply.readInt32();
            *status = reply.readInt32();
            const sp<IBinder> kk = reply.readStrongBinder();
            if (*status == NO_ERROR && kk == nullptr) *status = NO_INIT;
            if (*status == NO_ERROR) record = new KkAudioRecord(kk);
        }
        if (record != nullptr) {
            output.cblk = record->cblk();
            if (output.cblk == nullptr || output.cblk->pointer() == nullptr) *status = NO_MEMORY;
        }
        if (*status != NO_ERROR) {
            ALOGE("compat10: openRecord source %d, %u Hz, channels %#x, %zu frames: %d", source, rate,
                    input.config.channel_mask, frames, *status);
            if (record == nullptr) {  // otherwise the record gives it back
                Parcel d, r;
                d.writeInterfaceToken(kKkPolicy);
                d.writeInt32(io);
                policy->transact(14 /* RELEASE_INPUT */, d, &r);
            }
            return nullptr;
        }
        output.flags = (audio_input_flags_t) (input.flags & ~(AUDIO_INPUT_FLAG_FAST | AUDIO_INPUT_FLAG_RAW));
        output.frameCount = ((const uint32_t*) output.cblk->pointer())[1];
        if (output.frameCount == 0) output.frameCount = frames;
        const size_t most = std::min(output.frameCount, wanted) / 2;
        output.notificationFrameCount = input.notificationFrameCount == 0 || input.notificationFrameCount > most
                ? most : input.notificationFrameCount;
        output.selectedDeviceId = AUDIO_PORT_HANDLE_NONE;
        output.sessionId = session;
        output.sampleRate = rate;
        output.inputId = io;
        output.buffers = nullptr;
        output.portId = kkPort();
        return record;
''')
s = open(F, encoding='utf-8').read()  # effects: KitKat does not want app name
assert s.count('        data.writeString16(opPackageName);\n        data.writeInt32((int32_t) pid);\n') == 1
s = s.replace('        data.writeString16(opPackageName);\n        data.writeInt32((int32_t) pid);\n',
              '        (void) opPackageName; (void) pid;  // compat10\n')
open(F, 'w', encoding='utf-8').write(s)
body(F, 'virtual void registerClient(const sp<IAudioFlingerClient>& client)',
     '\n        (void) client;  // compat10: KitKat would report changes in its own format\n')
body(F, 'virtual size_t frameCountHAL(audio_io_handle_t ioHandle) const', '\n        return frameCount(ioHandle);\n')

# MediaTek frameCount ask for stream first. size is 32 bit on KitKat
body(F, 'virtual size_t frameCount(audio_io_handle_t ioHandle) const', '''
        Parcel data, reply;
        data.writeInterfaceToken(IAudioFlinger::getInterfaceDescriptor());
        data.writeInt32(AUDIO_STREAM_MUSIC);
        data.writeInt32((int32_t) ioHandle);
        remote()->transact(FRAME_COUNT, data, &reply);
        return reply.readInt32();
''')
s = open(F, encoding='utf-8').read()
for call in ('GET_INPUTBUFFERSIZE', 'GET_PRIMARY_OUTPUT_FRAME_COUNT'):
    old = 'transact(%s, data, &reply);\n        return reply.readInt64();' % call
    assert s.count(old) == 1, call
    s = s.replace(old, old.replace('Int64', 'Int32'))
open(F, 'w', encoding='utf-8').write(s)

# AudioTrack and AudioRecord: KitKat mix only 16 bit
sub(D + 'AudioTrack.cpp',
    ('    mFormat = format;\n', '''    mAppFormat = mFormat = format;
    if (audio_is_linear_pcm(format) && format != AUDIO_FORMAT_PCM_16_BIT && sharedBuffer == 0) {
        format = mFormat = AUDIO_FORMAT_PCM_16_BIT;  // compat10: converted in write() and around the callback
    }
'''),
    ('    mProxy->setVolumeLR(gain_minifloat_pack(\n            gain_from_float(mVolume[AUDIO_INTERLEAVE_LEFT]),\n'
     '            gain_from_float(mVolume[AUDIO_INTERLEAVE_RIGHT])));\n\n    mProxy->setSendLevel',
     '    mProxy->mKkTimestamp = [track](AudioTimestamp& t) { return track->getTimestamp(t); };  // compat10\n'
     '    mProxy->setVolumeLR(gain_minifloat_pack(\n            gain_from_float(mVolume[AUDIO_INTERLEAVE_LEFT]),\n'
     '            gain_from_float(mVolume[AUDIO_INTERLEAVE_RIGHT])));\n\n    mProxy->setSendLevel'),
    ('ssize_t AudioTrack::write(const void* buffer, size_t userSize, bool blocking)\n{\n', '''ssize_t AudioTrack::write(const void* buffer, size_t userSize, bool blocking)
{
    if (mAppFormat == mFormat || buffer == NULL || ssize_t(userSize) < 0) return writeKk(buffer, userSize, blocking);
    const size_t app = audio_bytes_per_sample(mAppFormat);
    const size_t samples = userSize / app / mChannelCount * mChannelCount;
    const size_t most = 2048 / mChannelCount * mChannelCount;
    int16_t converted[2048];
    size_t done = 0;
    while (done < samples) {
        const size_t n = std::min(samples - done, most);
        memcpy_by_audio_format(converted, AUDIO_FORMAT_PCM_16_BIT, (const char*) buffer + done * app, mAppFormat, n);
        const ssize_t written = writeKk(converted, n * sizeof(int16_t), blocking);
        if (written < 0) return done > 0 ? ssize_t(done * app) : written;
        done += written / sizeof(int16_t);
        if (size_t(written) < n * sizeof(int16_t)) break;
    }
    return done * app;
}

ssize_t AudioTrack::writeKk(const void* buffer, size_t userSize, bool blocking)
{
'''),
    ('        size_t writtenSize = audioBuffer.size;\n', '''        if (convert) {
            const size_t samples = audioBuffer.size / audio_bytes_per_sample(mAppFormat);
            if (ssize_t(audioBuffer.size) > 0) {
                memcpy_by_audio_format(raw, mFormat, mAppData.data(), mAppFormat,
                        std::min(samples, reqSize / sizeof(int16_t)));
            }
            audioBuffer.raw = raw;
            audioBuffer.size = samples * sizeof(int16_t);
        }
        size_t writtenSize = audioBuffer.size;
'''),
    ('        size_t reqSize = audioBuffer.size;\n', '''        size_t reqSize = audioBuffer.size;
        void* const raw = audioBuffer.raw;  // compat10
        const bool convert = mAppFormat != mFormat && mTransfer == TRANSFER_CALLBACK;
        if (convert) {
            mAppData.resize(reqSize / sizeof(int16_t) * audio_bytes_per_sample(mAppFormat));
            audioBuffer.raw = mAppData.data();
            audioBuffer.size = mAppData.size();
        }
'''),
    ('#include <audio_utils/clock.h>\n', '#include <algorithm>\n#include <audio_utils/clock.h>\n#include <audio_utils/format.h>\n'))
sub(H + 'AudioTrack.h',
    ('audio_format_t format() const   { return mFormat; }', 'audio_format_t format() const   { return mAppFormat; }'),
    ('size_t      frameSize() const   { return mFrameSize; }',
     'size_t      frameSize() const   { return mAppFormat == mFormat ? mFrameSize\n'
     '                        : mChannelCount * audio_bytes_per_sample(mAppFormat); }'),
    ('    audio_format_t          mFormat;                // as requested by client, not forced to 16-bit\n',
     '    audio_format_t          mFormat;                // compat10: what the server gets\n'
     '    audio_format_t          mAppFormat = AUDIO_FORMAT_DEFAULT;  // what the app uses\n'
     '    std::vector<uint8_t>    mAppData;\n'
     '    ssize_t     writeKk(const void* buffer, size_t size, bool blocking);\n'),
    ('#include <media/AudioSystem.h>\n', '#include <vector>\n#include <media/AudioSystem.h>\n'))
sub(D + 'AudioRecord.cpp',
    ('    mFormat = format;\n', '''    mAppFormat = mFormat = format;
    if (audio_is_linear_pcm(format) && format != AUDIO_FORMAT_PCM_16_BIT) {
        format = mFormat = AUDIO_FORMAT_PCM_16_BIT;  // compat10: converted in read() and around the callback
    }
'''),
    ('ssize_t AudioRecord::read(void* buffer, size_t userSize, bool blocking)\n{\n', '''ssize_t AudioRecord::read(void* buffer, size_t userSize, bool blocking)
{
    if (mAppFormat == mFormat || buffer == NULL || ssize_t(userSize) < 0) return readKk(buffer, userSize, blocking);
    const size_t app = audio_bytes_per_sample(mAppFormat);
    const size_t samples = userSize / app / mChannelCount * mChannelCount;
    const size_t most = 2048 / mChannelCount * mChannelCount;
    int16_t data[2048];
    size_t done = 0;
    while (done < samples) {
        const size_t n = std::min(samples - done, most);
        const ssize_t got = readKk(data, n * sizeof(int16_t), blocking);
        if (got < 0) return done > 0 ? ssize_t(done * app) : got;
        memcpy_by_audio_format((char*) buffer + done * app, mAppFormat, data, AUDIO_FORMAT_PCM_16_BIT, got / sizeof(int16_t));
        done += got / sizeof(int16_t);
        if (size_t(got) < n * sizeof(int16_t)) break;
    }
    return done * app;
}

ssize_t AudioRecord::readKk(void* buffer, size_t userSize, bool blocking)
{
'''),
    ('        mCbf(EVENT_MORE_DATA, mUserData, &audioBuffer);\n', '''        void* const raw = audioBuffer.raw;  // compat10
        if (mAppFormat != mFormat) {
            const size_t app = audio_bytes_per_sample(mAppFormat);
            mAppData.resize(reqSize / sizeof(int16_t) * app);
            memcpy_by_audio_format(mAppData.data(), mAppFormat, raw, mFormat, reqSize / sizeof(int16_t));
            audioBuffer.raw = mAppData.data();
            audioBuffer.size = mAppData.size();
            mCbf(EVENT_MORE_DATA, mUserData, &audioBuffer);
            audioBuffer.raw = raw;
            audioBuffer.size = audioBuffer.size / app * sizeof(int16_t);
        } else {
            mCbf(EVENT_MORE_DATA, mUserData, &audioBuffer);
        }
'''),
    ('#include <media/AudioRecord.h>\n', '#include <algorithm>\n#include <audio_utils/format.h>\n#include <media/AudioRecord.h>\n'))
sub(H + 'AudioRecord.h',
    ('audio_format_t format() const   { return mFormat; }', 'audio_format_t format() const   { return mAppFormat; }'),
    ('size_t      frameSize() const   { return mFrameSize; }',
     'size_t      frameSize() const   { return mAppFormat == mFormat ? mFrameSize\n'
     '                        : mChannelCount * audio_bytes_per_sample(mAppFormat); }'),
    ('    audio_format_t          mFormat;\n',
     '    audio_format_t          mFormat;    // compat10: what the server gives\n'
     '    audio_format_t          mAppFormat = AUDIO_FORMAT_DEFAULT;  // what the app uses\n'
     '    std::vector<uint8_t>    mAppData;\n'
     '    ssize_t     readKk(void* buffer, size_t size, bool blocking);\n'))
# AudioSystem: things we can not ask KitKat
# app that get empty output list play without sound (WhatsApp player). sound without stream became "music", calls too
KK_STREAMS = r'''// compat10: KitKat has neither product strategies nor a list of ports, so both are made here
static const AudioProductStrategyVector& kkStrategies() {
    static const AudioProductStrategyVector all = [] {
        const struct {
            const char* name;
            audio_stream_type_t stream;
            audio_content_type_t content;
            std::vector<audio_usage_t> usages;
            audio_flags_mask_t flags;
        } table[] = {
            // flags first: they count more than the usage
            {"enforced", AUDIO_STREAM_ENFORCED_AUDIBLE, AUDIO_CONTENT_TYPE_UNKNOWN, {AUDIO_USAGE_UNKNOWN}, AUDIO_FLAG_AUDIBILITY_ENFORCED},
            {"sco", AUDIO_STREAM_BLUETOOTH_SCO, AUDIO_CONTENT_TYPE_UNKNOWN, {AUDIO_USAGE_UNKNOWN}, AUDIO_FLAG_SCO},
            {"tts", AUDIO_STREAM_TTS, AUDIO_CONTENT_TYPE_UNKNOWN, {AUDIO_USAGE_UNKNOWN}, AUDIO_FLAG_BEACON},
            {"call", AUDIO_STREAM_VOICE_CALL, AUDIO_CONTENT_TYPE_UNKNOWN, {AUDIO_USAGE_VOICE_COMMUNICATION}, AUDIO_FLAG_NONE},
            {"dtmf", AUDIO_STREAM_DTMF, AUDIO_CONTENT_TYPE_UNKNOWN, {AUDIO_USAGE_VOICE_COMMUNICATION_SIGNALLING}, AUDIO_FLAG_NONE},
            {"ring", AUDIO_STREAM_RING, AUDIO_CONTENT_TYPE_UNKNOWN, {AUDIO_USAGE_NOTIFICATION_TELEPHONY_RINGTONE}, AUDIO_FLAG_NONE},
            {"alarm", AUDIO_STREAM_ALARM, AUDIO_CONTENT_TYPE_UNKNOWN, {AUDIO_USAGE_ALARM}, AUDIO_FLAG_NONE},
            {"notification", AUDIO_STREAM_NOTIFICATION, AUDIO_CONTENT_TYPE_UNKNOWN, {AUDIO_USAGE_NOTIFICATION,
                    AUDIO_USAGE_NOTIFICATION_COMMUNICATION_REQUEST, AUDIO_USAGE_NOTIFICATION_COMMUNICATION_INSTANT,
                    AUDIO_USAGE_NOTIFICATION_COMMUNICATION_DELAYED, AUDIO_USAGE_NOTIFICATION_EVENT}, AUDIO_FLAG_NONE},
            {"system", AUDIO_STREAM_SYSTEM, AUDIO_CONTENT_TYPE_UNKNOWN, {AUDIO_USAGE_ASSISTANCE_SONIFICATION}, AUDIO_FLAG_NONE},
            {"media", AUDIO_STREAM_MUSIC, AUDIO_CONTENT_TYPE_UNKNOWN, {AUDIO_USAGE_MEDIA, AUDIO_USAGE_GAME, AUDIO_USAGE_ASSISTANT,
                    AUDIO_USAGE_ASSISTANCE_NAVIGATION_GUIDANCE, AUDIO_USAGE_ASSISTANCE_ACCESSIBILITY, AUDIO_USAGE_UNKNOWN}, AUDIO_FLAG_NONE},
        };
        AudioProductStrategyVector v;
        for (const auto& t : table) {
            std::vector<AudioAttributes> attributes;
            for (audio_usage_t usage : t.usages) {
                audio_attributes_t a = AUDIO_ATTRIBUTES_INITIALIZER;
                a.content_type = t.content;
                a.usage = usage;
                a.flags = t.flags;
                attributes.push_back(AudioAttributes(static_cast<volume_group_t>(t.stream), t.stream, a));
            }
            v.push_back(AudioProductStrategy(t.name, attributes, static_cast<product_strategy_t>(t.stream)));
        }
        return v;
    }();
    return all;
}

static const AudioProductStrategy& kkStrategyFor(const audio_attributes_t& attr) {
    for (const auto& strategy : kkStrategies()) {
        for (const auto& a : strategy.getAudioAttributes()) {
            if (AudioProductStrategy::attributesMatches(a.getAttributes(), attr)) return strategy;
        }
    }
    return kkStrategies().back();  // media
}

static audio_port kkPort(int id, audio_devices_t device, const char* name) {
    const bool in = audio_is_input_device(device);
    const bool sco = audio_is_bluetooth_sco_device(device);
    audio_port p;
    memset(&p, 0, sizeof(p));
    p.id = id;
    p.role = in ? AUDIO_PORT_ROLE_SOURCE : AUDIO_PORT_ROLE_SINK;
    p.type = AUDIO_PORT_TYPE_DEVICE;
    strlcpy(p.name, name, sizeof(p.name));
    if (sco) {
        p.sample_rates[p.num_sample_rates++] = 8000;
    } else {
        p.sample_rates[p.num_sample_rates++] = 44100;
        p.sample_rates[p.num_sample_rates++] = 48000;
    }
    p.channel_masks[p.num_channel_masks++] = in ? AUDIO_CHANNEL_IN_MONO : AUDIO_CHANNEL_OUT_MONO;
    if (!sco) p.channel_masks[p.num_channel_masks++] = in ? AUDIO_CHANNEL_IN_STEREO : AUDIO_CHANNEL_OUT_STEREO;
    p.formats[p.num_formats++] = AUDIO_FORMAT_PCM_16_BIT;
    p.active_config.id = id;
    p.active_config.role = p.role;
    p.active_config.type = p.type;
    p.active_config.config_mask = AUDIO_PORT_CONFIG_SAMPLE_RATE | AUDIO_PORT_CONFIG_CHANNEL_MASK | AUDIO_PORT_CONFIG_FORMAT;
    p.active_config.sample_rate = p.sample_rates[0];
    p.active_config.channel_mask = p.channel_masks[p.num_channel_masks - 1];
    p.active_config.format = AUDIO_FORMAT_PCM_16_BIT;
    p.active_config.gain.index = -1;  // none
    p.active_config.ext.device.type = device;
    p.ext.device.type = device;
    return p;
}

/** The built-in devices, and what KitKat says is plugged in now. */
static std::vector<audio_port> kkPorts() {
    static const struct { audio_devices_t device; const char* name; bool fixed; } table[] = {
        {AUDIO_DEVICE_OUT_EARPIECE, "Earpiece", true},
        {AUDIO_DEVICE_OUT_SPEAKER, "Speaker", true},
        {AUDIO_DEVICE_OUT_WIRED_HEADSET, "Wired Headset", false},
        {AUDIO_DEVICE_OUT_WIRED_HEADPHONE, "Wired Headphones", false},
        {AUDIO_DEVICE_OUT_BLUETOOTH_SCO, "BT SCO", false},
        {AUDIO_DEVICE_OUT_BLUETOOTH_SCO_HEADSET, "BT SCO Headset", false},
        {AUDIO_DEVICE_OUT_BLUETOOTH_A2DP, "BT A2DP Out", false},
        {AUDIO_DEVICE_OUT_BLUETOOTH_A2DP_HEADPHONES, "BT A2DP Headphones", false},
        {AUDIO_DEVICE_OUT_BLUETOOTH_A2DP_SPEAKER, "BT A2DP Speaker", false},
        {AUDIO_DEVICE_IN_BUILTIN_MIC, "Built-In Mic", true},
        {AUDIO_DEVICE_IN_WIRED_HEADSET, "Wired Headset Mic", false},
        {AUDIO_DEVICE_IN_BLUETOOTH_SCO_HEADSET, "BT SCO Headset Mic", false},
    };
    std::vector<audio_port> ports;
    int id = 1;
    for (const auto& t : table) {
        id++;
        if (t.fixed || AudioSystem::getDeviceConnectionState(t.device, "") == AUDIO_POLICY_DEVICE_STATE_AVAILABLE) {
            ports.push_back(kkPort(id, t.device, t.name));
        }
    }
    return ports;
}

'''
p_ = D + 'AudioSystem.cpp'
s = open(p_, encoding='utf-8').read()


def whole(s, start, new):
    # body of function that begin in first column
    assert s.count(start) == 1, (s.count(start), start)
    a = s.index('\n{\n', s.index(start)) + 3
    return s[:a] + new + s[s.index('\n}\n', a) + 1:]


s = whole(s, 'status_t AudioSystem::listAudioPorts(', '''    // compat10. Generation 0 means "ask again next time": KitKat does not tell when something is plugged in
    if (num_ports == NULL || generation == NULL || (*num_ports != 0 && ports == NULL)) return BAD_VALUE;
    unsigned int count = 0;
    for (const audio_port& port : kkPorts()) {
        if ((role != AUDIO_PORT_ROLE_NONE && port.role != role) || (type != AUDIO_PORT_TYPE_NONE && port.type != type)) continue;
        if (count < *num_ports) ports[count] = port;
        count++;
    }
    *num_ports = ports == NULL ? count : std::min(count, *num_ports);
    *generation = 0;
    return NO_ERROR;
''')
s = whole(s, 'status_t AudioSystem::getAudioPort(', '''    if (port == NULL) return BAD_VALUE;  // compat10
    for (const audio_port& p : kkPorts()) {
        if (p.id != port->id) continue;
        *port = p;
        return NO_ERROR;
    }
    return BAD_VALUE;
''')
s = whole(s, 'status_t AudioSystem::listAudioPatches(', '''    if (num_patches == NULL || generation == NULL) return BAD_VALUE;  // compat10: KitKat keeps them to itself
    (void) patches;
    *num_patches = 0;
    *generation = 0;
    return NO_ERROR;
''')
s = whole(s, 'status_t AudioSystem::listAudioProductStrategies(', '''    strategies = kkStrategies();  // compat10
    return NO_ERROR;
''')
s = whole(s, 'audio_stream_type_t AudioSystem::attributesToStreamType(', '''    return kkStrategyFor(attr).getAudioAttributes().front().getStreamType();  // compat10
''')
s = whole(s, 'status_t AudioSystem::getProductStrategyFromAudioAttributes(', '''    productStrategy = kkStrategyFor(aa.getAttributes()).getId();  // compat10
    return NO_ERROR;
''')
a = s.index('status_t AudioSystem::listAudioPorts(')
s = s[:a] + KK_STREAMS + s[a:]
a = s.index('#include <')
s = s[:a] + '#include <algorithm>\n#include <vector>\n#include <string.h>\n' + s[a:]
open(p_, 'w', encoding='utf-8').write(s)
print('PATCH_AUDIO_OK')
