// compat10: gravity, linear acceleration and rotation for one sensor queue, computed inside app process
// KitKat ones stay at zero on this phone: compass read far too much, then its fusion does not start
#pragma once
#include <sensor/ISensorEventConnection.h>
#include <sensor/Sensor.h>
#include <utils/Mutex.h>
#include <utils/StrongPointer.h>
#include <utils/Vector.h>
#include <map>
#include <vector>
struct ASensorEvent;
namespace android {
namespace kitkat {

// remove KitKat computed sensors, add ours. remember handle of real ones
Vector<Sensor> fixSensorList(const Vector<Sensor>& list);

class KkFusion {
public:
    explicit KkFusion(const sp<ISensorEventConnection>& connection);
    ~KkFusion();
    status_t enable(int32_t handle, bool on, nsecs_t period, nsecs_t latency, int flags);
    status_t setRate(int32_t handle, nsecs_t period);
    // take what KitKat sent. false = pass it on as it is, else `out` is for the app
    bool process(const ASensorEvent* in, size_t count, std::vector<ASensorEvent>* out);
private:
    struct State;
    struct Want { nsecs_t period; nsecs_t latency; int flags; nsecs_t last; };
    status_t applyLocked(int32_t handle);
    Mutex mLock;
    sp<ISensorEventConnection> mConnection;
    std::map<int32_t, Want> mWanted;      // what app asked
    std::map<int32_t, nsecs_t> mRunning;  // what we told KitKat
    State* mState;                        // only while a computed sensor is on
};

}  // namespace kitkat
}  // namespace android
