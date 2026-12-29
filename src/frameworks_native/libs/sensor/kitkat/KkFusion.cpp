#define LOG_TAG "compat10"
#pragma clang diagnostic ignored "-Weverything"
#include "KkFusion.h"
#include "Fusion.h"  // reapply_native.sh copy it from services/sensorservice
#include <android/sensor.h>
#include <fcntl.h>
#include <hardware/sensors.h>
#include <log/log.h>
#include <math.h>
#include <stdlib.h>
#include <string.h>
#include <algorithm>
#include <sensor/ISensorEventConnection.h>
#include <unistd.h>

namespace android {
namespace kitkat {

static const float G = 9.80665f;
static const int32_t kBase = 0x00c10a00;  // our handle = kBase + type
static int32_t sAcc = -1, sMag = -1, sGyro = -1;
static bool isOurs(int32_t handle) { return (handle & ~0xff) == kBase; }
static bool needsMag(int type) { return type == SENSOR_TYPE_ROTATION_VECTOR || type == SENSOR_TYPE_ORIENTATION; }

Vector<Sensor> fixSensorList(const Vector<Sensor>& list) {
    Vector<Sensor> r;
    const Sensor *acc = nullptr, *mag = nullptr, *gyro = nullptr;
    for (const Sensor& s : list) {
        switch (s.getType()) {
            case SENSOR_TYPE_ORIENTATION: case SENSOR_TYPE_GRAVITY: case SENSOR_TYPE_LINEAR_ACCELERATION:
            case SENSOR_TYPE_ROTATION_VECTOR: case SENSOR_TYPE_GAME_ROTATION_VECTOR: case SENSOR_TYPE_GEOMAGNETIC_ROTATION_VECTOR:
                continue;
        }
        if (s.getVendor() == "AOSP") continue;  // "Corrected Gyroscope", "Gyroscope Bias": from same broken fusion
        const int t = s.getType();
        if (t == SENSOR_TYPE_ACCELEROMETER || t == SENSOR_TYPE_GYROSCOPE || t == SENSOR_TYPE_MAGNETIC_FIELD) {
            // MediaTek say 0 for shortest delay, on Android 10 this mean "only when it changes"
            sensor_t c = {};
            c.name = s.getName().string(); c.vendor = s.getVendor().string(); c.version = s.getVersion();
            c.handle = s.getHandle(); c.type = t; c.maxRange = s.getMaxValue(); c.resolution = s.getResolution();
            c.power = s.getPowerUsage(); c.minDelay = t == SENSOR_TYPE_MAGNETIC_FIELD ? 20000 : 10000; c.maxDelay = 200000;
            r.add(Sensor(&c, SENSORS_DEVICE_API_VERSION_1_3));
        } else {
            r.add(s);
        }
        if (s.getType() == SENSOR_TYPE_ACCELEROMETER && !acc) acc = &s;
        if (s.getType() == SENSOR_TYPE_MAGNETIC_FIELD && !mag) mag = &s;
        if (s.getType() == SENSOR_TYPE_GYROSCOPE && !gyro) gyro = &s;
    }
    if (!acc || !gyro || getenv("COMPAT10_RAW_SENSORS")) return list;  // variable is for test
    sAcc = acc->getHandle(); sGyro = gyro->getHandle(); sMag = mag ? mag->getHandle() : -1;
    static const struct { int type; const char* name; float max, resolution; } kOurs[] = {
        {SENSOR_TYPE_GRAVITY, "Gravity", G * 2, 1.0f / (1 << 24)}, {SENSOR_TYPE_LINEAR_ACCELERATION, "Linear Acceleration", 0, 0},
        {SENSOR_TYPE_GAME_ROTATION_VECTOR, "Game Rotation Vector", 1, 1.0f / (1 << 24)},
        {SENSOR_TYPE_ROTATION_VECTOR, "Rotation Vector", 1, 1.0f / (1 << 24)}, {SENSOR_TYPE_ORIENTATION, "Orientation", 360, 1.0f / 256}};
    for (const auto& k : kOurs) {
        if (needsMag(k.type) && !mag) continue;
        sensor_t t = {};
        t.name = k.name; t.vendor = "compat10"; t.version = 1; t.handle = kBase + k.type; t.type = k.type;
        t.maxRange = k.max ? k.max : acc->getMaxValue();
        t.resolution = k.resolution ? k.resolution : acc->getResolution();
        t.power = acc->getPowerUsage() + gyro->getPowerUsage() + (needsMag(k.type) ? mag->getPowerUsage() : 0);
        t.minDelay = 10000; t.maxDelay = 200000;
        t.flags = SENSOR_FLAG_CONTINUOUS_MODE;
        r.add(Sensor(&t, SENSORS_DEVICE_API_VERSION_1_3));
    }
    return r;
}

struct KkFusion::State {
    Fusion abs, game;
    nsecs_t gyroTime = 0, accTime = 0;
    vec3_t bias, sum, lo, hi;  // drift of gyroscope, measured while phone does not move
    int n = 0, gyros = 0;
    vec3_t g1, g2;
    static float median(float a, float b, float c) { return fmaxf(fminf(a, b), fminf(fmaxf(a, b), c)); }
    State() { bias = 0; g1 = 0; g2 = 0; abs.init(FUSION_9AXIS); game.init(FUSION_NOMAG); }

    void gyro(const ASensorEvent& e, bool mag) {
        const vec3_t now(e.data);
        // this gyroscope send garbage for first 0.2 s, and sometimes one wrong value
        vec3_t w;
        for (int i = 0; i < 3; i++) w[i] = median(g1[i], g2[i], now[i]);
        g1 = g2; g2 = now;
        if (++gyros < 40) { gyroTime = e.timestamp; return; }
        if (gyros > 1000) gyros = 1000;
        if (n == 0) { sum = 0; lo = hi = w; }
        for (int i = 0; i < 3; i++) { lo[i] = fminf(lo[i], w[i]); hi[i] = fmaxf(hi[i], w[i]); }
        sum += w;
        const vec3_t range(hi - lo);
        if (fmaxf(range.x, fmaxf(range.y, range.z)) > kStill) n = 0;
        else if (++n >= 60) {
            const vec3_t mean(sum * (1.0f / n));
            if (length(mean) < 0.2f) bias = mean;
            n = 0;
        }
        const nsecs_t d = e.timestamp - gyroTime;
        gyroTime = e.timestamp;
        if (d <= 0 || d > 100000000) return;
        const float dT = d / 1e9f;
        if (mag) abs.handleGyro(w - bias, dT);
        game.handleGyro(w - bias, dT);
    }
    void acc(const ASensorEvent& e, bool mag) {
        const nsecs_t d = e.timestamp - accTime;
        accTime = e.timestamp;
        if (d <= 0 || d > 200000000 || gyros < 40) return;
        const vec3_t a(e.data);
        if (length_squared(a) < 0.01f) return;
        if (mag) abs.handleAcc(a, d / 1e9f);
        game.handleAcc(a, d / 1e9f);
    }
    // KitKat compass daemon calibrate itself when phone is turned (seen 2026-12-20: 271 uT before, 40-70 after, status
    // 0 -> 3), so use its numbers as they are. trust it after 25 values in a row with earth strength. magnet near
    // (PC, cover) end this, then north is forgotten until field is clean again
    int goodRun = 0;
    bool good() const { return goodRun >= 25; }
    void magnet(const ASensorEvent& e) {
        const vec3_t m(e.data);
        const float l = length(m);
        if (l > 20 && l < 80 && e.magnetic.status > 0) {
            if (goodRun < 1000) goodRun++;
        } else {
            if (good()) abs.init(FUSION_9AXIS);
            goodRun = 0;
        }
        if (good()) abs.handleMag(m);
    }
    // no good compass = north is unknown, but rest of rotation is right
    const Fusion& best(int type) const { return needsMag(type) && good() && abs.hasEstimate() ? abs : game; }
    static constexpr float kStill = 0.03f;  // rad/s
};

KkFusion::KkFusion(const sp<ISensorEventConnection>& connection) : mConnection(connection), mState(nullptr) {}
KkFusion::~KkFusion() { delete mState; }

// tell KitKat fastest rate that app or computed sensor need from real sensor
status_t KkFusion::applyLocked(int32_t handle) {
    bool on = false;
    nsecs_t period = 0, latency = 0; int flags = 0;
    auto app = mWanted.find(handle);
    if (app != mWanted.end()) { on = true; period = app->second.period; latency = app->second.latency; flags = app->second.flags; }
    for (const auto& w : mWanted) {
        if (!isOurs(w.first) || (handle == sMag && !needsMag(w.first - kBase))) continue;
        nsecs_t p = handle == sGyro ? 10000000 : 20000000;
        if (handle == sAcc && w.second.period < p) p = w.second.period < 10000000 ? 10000000 : w.second.period;
        if (!on || p < period) period = p;
        on = true; latency = 0; flags = 0;
    }
    auto run = mRunning.find(handle);
    if (!on) {
        if (run == mRunning.end()) return NO_ERROR;
        mRunning.erase(run);
        return mConnection->enableDisable(handle, false, 0, 0, 0);
    }
    if (run != mRunning.end() && run->second == period) return NO_ERROR;
    status_t err = mConnection->enableDisable(handle, true, period, latency, flags);
    if (err == NO_ERROR) mRunning[handle] = period;
    return err;
}

status_t KkFusion::enable(int32_t handle, bool on, nsecs_t period, nsecs_t latency, int flags) {
    Mutex::Autolock _l(mLock);
    if (on) mWanted[handle] = Want{period, latency, flags, 0}; else mWanted.erase(handle);
    bool any = false;
    for (const auto& w : mWanted) any |= isOurs(w.first) || w.first == sMag;  // compass need correction too
    if (any && !mState) mState = new State();
    if (!any) { delete mState; mState = nullptr; }
    if (!isOurs(handle)) {
        status_t err = applyLocked(handle);
        if (err != NO_ERROR && on) mWanted.erase(handle);
        return err;
    }
    status_t err = applyLocked(sAcc), err2 = applyLocked(sGyro);
    if (sMag >= 0) applyLocked(sMag);
    return err != NO_ERROR ? err : err2;
}

status_t KkFusion::setRate(int32_t handle, nsecs_t period) {
    Mutex::Autolock _l(mLock);
    auto w = mWanted.find(handle);
    if (w == mWanted.end()) return INVALID_OPERATION;
    w->second.period = period;
    if (!isOurs(handle)) return applyLocked(handle);
    return applyLocked(sAcc);
}

bool KkFusion::process(const ASensorEvent* in, size_t count, std::vector<ASensorEvent>* out) {
    Mutex::Autolock _l(mLock);
    if (!mState) return false;
    State& s = *mState;
    const bool mag = sMag >= 0 && mRunning.count(sMag);
    // app get its own rate, not the faster one we use here
    auto due = [](Want& w, nsecs_t now) {
        if (now - w.last < w.period - w.period / 8 && now >= w.last) return false;
        w.last = now;
        return true;
    };
    out->clear();
    for (size_t i = 0; i < count; i++) {
        const ASensorEvent& e = in[i];
        if (e.type == SENSOR_TYPE_GYROSCOPE) s.gyro(e, mag);
        else if (e.type == SENSOR_TYPE_MAGNETIC_FIELD && mag) s.magnet(e);
        auto w = mWanted.find(e.sensor);
        if (w != mWanted.end() && (mRunning[e.sensor] >= w->second.period || due(w->second, e.timestamp))) {
            out->push_back(e);
            if (e.type == SENSOR_TYPE_MAGNETIC_FIELD) {
                ASensorEvent& o = out->back();
                o.magnetic.status = s.good() ? SENSOR_STATUS_ACCURACY_HIGH : SENSOR_STATUS_UNRELIABLE;
            }
        }
        if (e.type != SENSOR_TYPE_ACCELEROMETER) continue;
        s.acc(e, mag);
        for (auto& v : mWanted) {
            if (!isOurs(v.first)) continue;
            const int type = v.first - kBase;
            const Fusion& f = s.best(type);
            if (!f.hasEstimate() || !due(v.second, e.timestamp)) continue;
            ASensorEvent o = e;
            o.sensor = v.first; o.type = type;
            memset(o.data, 0, sizeof(o.data));
            const mat33_t R(f.getRotationMatrix());
            switch (type) {
                case SENSOR_TYPE_GRAVITY:
                case SENSOR_TYPE_LINEAR_ACCELERATION: {
                    const vec3_t g(R[2] * G);
                    for (int k = 0; k < 3; k++) o.data[k] = type == SENSOR_TYPE_GRAVITY ? g[k] : e.data[k] - g[k];
                    o.vector.status = SENSOR_STATUS_ACCURACY_HIGH;
                    break;
                }
                case SENSOR_TYPE_ORIENTATION: {
                    const float deg = 180 / float(M_PI);
                    float az = atan2f(-R[1][0], R[0][0]) * deg;
                    o.data[0] = az < 0 ? az + 360 : az;
                    o.data[1] = atan2f(-R[2][1], R[2][2]) * deg;
                    o.data[2] = asinf(fminf(1, fmaxf(-1, R[2][0]))) * deg;
                    o.vector.status = s.good() ? SENSOR_STATUS_ACCURACY_HIGH : SENSOR_STATUS_UNRELIABLE;
                    break;
                }
                default: {
                    const vec4_t q(f.getAttitude());
                    o.data[0] = q.x; o.data[1] = q.y; o.data[2] = q.z; o.data[3] = q.w;
                    if (type == SENSOR_TYPE_ROTATION_VECTOR) o.data[4] = -1;  // accuracy of north is unknown
                }
            }
            out->push_back(o);
        }
    }
    return true;
}

}  // namespace kitkat
}  // namespace android
