package com.compat10.router;

import android.content.Context;
import android.content.pm.PackageManager;
import android.util.Log;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedHelpers;

// rough position from our own service (com.compat10.location), not Google one. Google server refuse this phone
// KitKat ServiceWatcher pick "network" service by signature. when switch in Config app is on ("android" "location"
// = 0) it get ours. switch off, no app or any error here: KitKat choose as always
final class NetworkLocation {
    private static final String TAG = Router.TAG;
    private static final String OURS = "com.compat10.location";
    private static final String ACTION = "com.android.location.service.v3.NetworkLocationProvider";

    // KitKat watcher for "network", known after its first search
    private static volatile Object sWatcher;
    // null until setting can be read. at boot, watcher can be faster
    private static volatile ConfigService sConfig;

    private NetworkLocation() {}

    static void hook(ClassLoader loader) {
        final Class<?> watcher = XposedHelpers.findClass("com.android.server.ServiceWatcher", loader);
        XposedHelpers.findAndHookMethod(watcher, "bindBestPackageLocked", String.class, new XC_MethodHook() {
            @Override protected void beforeHookedMethod(MethodHookParam param) {
                try {
                    final Object w = param.thisObject;
                    if (!ACTION.equals(XposedHelpers.getObjectField(w, "mAction"))) return;
                    sWatcher = w;
                    final boolean bound = OURS.equals(XposedHelpers.getObjectField(w, "mPackageName"));
                    if (!wanted((Context) XposedHelpers.getObjectField(w, "mContext"))) {
                        if (bound) XposedHelpers.callMethod(w, "unbindLocked");
                        return;
                    }
                    if (!bound) {
                        XposedHelpers.callMethod(w, "bindToPackageLocked", OURS, Integer.MAX_VALUE, false);
                        Log.i(TAG, "network positions: own service");
                    }
                    param.setResult(!bound);
                } catch (Throwable t) {
                    Log.e(TAG, "network positions: KitKat's choice", t);
                }
            }
        });
    }

    private static boolean wanted(Context context) {
        final ConfigService config = sConfig;
        return config != null && config.get("android", "location") == ConfigService.ALLOWED && context.getPackageManager()
                .checkSignatures("com.compat10.router", OURS) == PackageManager.SIGNATURE_MATCH;
    }

    // setting is there now
    static void start(ConfigService config) {
        sConfig = config;
        apply();
    }

    // switch changed, KitKat choose again
    static void apply() {
        final Object w = sWatcher;
        final ConfigService config = sConfig;
        if (w == null || config == null) return;
        config.handler().post(new Runnable() {
            @Override public void run() {
                try {
                    synchronized (XposedHelpers.getObjectField(w, "mLock")) {
                        XposedHelpers.callMethod(w, "bindBestPackageLocked", XposedHelpers.getObjectField(w, "mServicePackageName"));
                    }
                } catch (Throwable t) {
                    Log.e(TAG, "network positions: no new choice", t);
                }
            }
        });
    }
}
