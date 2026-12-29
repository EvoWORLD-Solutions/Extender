// compat10: client for KitKat SurfaceFlinger. Android 10 SurfaceFlinger never run in this tree, so
// asInterface() of these three interfaces always return KitKat version
#pragma once

#include <binder/IBinder.h>
#include <gui/DisplayEventReceiver.h>
#include <gui/IDisplayEventConnection.h>
#include <gui/ISurfaceComposer.h>
#include <gui/ISurfaceComposerClient.h>

namespace android {
namespace kitkat {

sp<ISurfaceComposer> makeComposer(const sp<IBinder>& binder);
sp<ISurfaceComposerClient> makeComposerClient(const sp<IBinder>& binder);
sp<IDisplayEventConnection> makeEventConnection(const sp<IBinder>& binder);

// read KitKat 24 byte display event, convert to Android 10 32 byte event
ssize_t readEvents(gui::BitTube* tube, DisplayEventReceiver::Event* events, size_t count);

}  // namespace kitkat
}  // namespace android
