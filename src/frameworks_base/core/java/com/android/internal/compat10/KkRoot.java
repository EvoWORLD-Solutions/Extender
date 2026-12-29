package com.android.internal.compat10;

import android.app.ActivityThread;
import android.os.IBinder;
import android.os.Parcel;
import android.os.ServiceManager;
import android.util.ArraySet;
import android.util.Log;

// Root setting of Config app (key "root" in compat10.config): 0 = su allowed, else clean stock device (default)
// clean app does not see root app and Xposed module in package manager (KkPackageManager), and read "USB debugging off"
// su binary is mounted only for su allowed app, zygote do it (com_android_internal_os_Zygote.cpp, compat10_su.txt)
// no compat10.config (router not active) = nothing is hidden
public final class KkRoot {
    private static final String TAG = "compat10";
    private static final int GET = 1, ALLOWED = 0;
    // root apps and Xposed installer. Xposed module is found by its meta-data (KkPackageManager.rootPackages)
    static final ArraySet<String> KNOWN = new ArraySet<>(java.util.Arrays.asList("eu.chainfire.supersu",
            "eu.chainfire.supersu.pro", "de.robv.android.xposed.installer", "com.noshufou.android.su", "com.koushikdutta.superuser",
            "com.thirdparty.superuser", "com.topjohnwu.magisk", "com.kingroot.kinguser", "com.kingo.root", "com.zhiqupk.root.global",
            "com.smedialink.oneclickroot", "com.yellowes.su", "stericson.busybox", "stericson.busybox.donate",
            "com.jrummy.busybox.installer", "com.jrummy.root.browserfree", "com.koushikdutta.rommanager",
            "com.dimonvideo.luckypatcher", "com.chelpus.lackypatch", "com.ramdroid.appquarantine", "com.devadvance.rootcloak",
            "com.devadvance.rootcloakplus", "com.saurik.substrate", "com.zachspong.temprootremovejb", "com.amphoras.hidemyroot",
            "com.formyhm.hideroot", "com.android.vending.billing.InAppBillingService.COIN"));

    private static volatile Boolean sClean;

    private KkRoot() {}

    // does this app see stock phone? ask once per process
    public static boolean clean() {
        Boolean c = sClean;
        if (c != null) return c;
        c = Boolean.FALSE;
        final String pkg = ActivityThread.currentPackageName();
        final IBinder config = pkg == null ? null : ServiceManager.getService("compat10.config");
        if (config != null) {
            final Parcel data = Parcel.obtain(), reply = Parcel.obtain();
            try {
                data.writeString(pkg);
                data.writeString("root");
                config.transact(GET, data, reply, 0);
                final int state = reply.readInt();
                c = state >= 0 && state != ALLOWED;
                sClean = c;
                if (c) Log.i(TAG, pkg + ": clean stock device");
            } catch (Exception e) {
                Log.w(TAG, "compat10.config root failed", e);
            } finally {
                data.recycle();
                reply.recycle();
            }
        }
        return c;
    }

    // Settings.Global: answer of stock phone with USB debugging off. null = real value
    public static String setting(String name) {
        if (("adb_enabled".equals(name) || "development_settings_enabled".equals(name)) && clean()) return "0";
        return null;
    }
}
