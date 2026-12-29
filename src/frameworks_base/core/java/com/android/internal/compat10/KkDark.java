package com.android.internal.compat10;

import android.app.UiModeManager;
import android.content.res.Configuration;
import android.os.IBinder;
import android.os.Parcel;
import android.os.Process;
import android.os.ServiceManager;
import android.util.Log;

// dark or light for all Android 10 apps, from Config app (compat10.config: "android", key "dark", 0 = dark, else light)
// KitKat has no dark theme, so put night bits in every configuration it send. app that follow system use it. look
// chosen inside app is still stronger. read once per process, so change need app restart
public final class KkDark {
    private static final int GET = 1, DARK = 0;
    private static Boolean sDark;
    private static volatile int sKitKatNight = Configuration.UI_MODE_NIGHT_NO;

    private KkDark() {
    }

    static synchronized boolean on() {
        if (sDark == null) sDark = ask();
        return sDark;
    }

    static int night() {
        return on() ? Configuration.UI_MODE_NIGHT_YES : Configuration.UI_MODE_NIGHT_NO;
    }

    static int mode() {
        return on() ? UiModeManager.MODE_NIGHT_YES : UiModeManager.MODE_NIGHT_NO;
    }

    // configuration from KitKat
    static Configuration read(Parcel in) {
        final Configuration c = Configuration.CREATOR.createFromParcel(in);
        if ((c.uiMode & Configuration.UI_MODE_TYPE_MASK) != 0) {  // 0 = empty one, "nothing changed"
            sKitKatNight = c.uiMode & Configuration.UI_MODE_NIGHT_MASK;
            c.uiMode = c.uiMode & ~Configuration.UI_MODE_NIGHT_MASK | night();
        }
        return c;
    }

    // other direction. KitKat keep configuration that activity report, and start activity again if it is not same as its own
    // with our night bits this never end (flicker, 2026-12-21). so give back its own bits
    static Configuration forKitKat(Configuration config) {
        if (config == null) return null;
        final Configuration c = new Configuration(config);
        c.uiMode = c.uiMode & ~Configuration.UI_MODE_NIGHT_MASK | sKitKatNight;
        return c;
    }

    private static boolean ask() {
        if (Process.isIsolated()) return false;  // can not look up service, and has no window
        final Parcel data = Parcel.obtain(), reply = Parcel.obtain();
        try {
            final IBinder config = ServiceManager.getService("compat10.config");
            if (config == null) return false;
            data.writeString("android");
            data.writeString("dark");
            config.transact(GET, data, reply, 0);
            return reply.dataAvail() >= 4 && reply.readInt() == DARK;
        } catch (Exception e) {
            Log.w("compat10", "dark setting not read", e);
            return false;
        } finally {
            data.recycle();
            reply.recycle();
        }
    }
}
