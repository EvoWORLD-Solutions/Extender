// compat10: producer side of buffer queue that is in KitKat process (SurfaceFlinger, system_server, KitKat app)
#pragma once

#include <binder/IBinder.h>
#include <gui/IGraphicBufferProducer.h>

namespace android {
namespace kitkat {

// Android 10 BnGraphicBufferProducer answer this call with kProbeReply, KitKat does not know it
enum : uint32_t { kProbeCode = 0x00c10a10, kProbeReply = 0x41313051 };

bool isKitKatProducer(const sp<IBinder>& binder);
sp<IGraphicBufferProducer> makeProducer(const sp<IBinder>& binder);

// give this to KitKat process that fill the queue. KitKat queue as it is, ours behind translator
sp<IBinder> binderForKitKat(const sp<IGraphicBufferProducer>& queue);

// buffer in KitKat parcel format
status_t writeGraphicBuffer(Parcel* p, const GraphicBuffer& buffer);

}  // namespace kitkat
}  // namespace android
