package com.android.internal.compat10;

import android.app.ActivityManager;
import android.app.IApplicationThread;
import android.content.Intent;
import android.os.Bundle;
import android.os.IBinder;
import android.os.RemoteException;

/**
 * calls to KitKat activity manager that both Android 10 managers need (activity and activity_task)
 * @hide
 */
final class KkActivityCalls {
    static final String AM = "android.app.IActivityManager";

    private KkActivityCalls() {}

    // KitKat error number is -1..-6, Android 10 is -91..-96
    static int startResult(int r) {
        if (r < 0) return r - 90;
        return r == 4 ? 100 /* START_SWITCHES_CANCELED */ : r;
    }

    private static KkCall start(KkCall c, IApplicationThread caller, String pkg, Intent intent, String type,
            IBinder resultTo, String who, int requestCode, int flags, Bundle options) {
        return c.binder(KkAppThread.of(caller)).s(pkg).raw(intent).s(type).binder(resultTo).s(who).i(requestCode)
                .i(flags & ActivityManager.START_FLAG_DEBUG)
                .s(null).i(0)  // profiler
                .opt(options(options));
    }

    static int startActivity(IBinder am, IApplicationThread caller, String pkg, Intent intent, String type,
            IBinder resultTo, String who, int requestCode, int flags, Bundle options) throws RemoteException {
        try (KkCall c = new KkCall(am, AM, 3)) {
            return startResult(start(c, caller, pkg, intent, type, resultTo, who, requestCode, flags, options)
                    .sendInt());
        }
    }

    static int startActivityAsUser(IBinder am, IApplicationThread caller, String pkg, Intent intent, String type,
            IBinder resultTo, String who, int requestCode, int flags, Bundle options, int userId)
            throws RemoteException {
        try (KkCall c = new KkCall(am, AM, 153)) {
            return startResult(start(c, caller, pkg, intent, type, resultTo, who, requestCode, flags, options)
                    .i(userId).sendInt());
        }
    }

    // ActivityOptions: KitKat has other keys, and only simple animation
    static Bundle options(Bundle o) {
        if (o == null) return null;
        final int type = o.getInt("android:activity.animType", 0);
        if (type != 1 /* ANIM_CUSTOM */ && type != 2 /* ANIM_SCALE_UP */) return null;
        final Bundle kk = new Bundle();
        kk.putString("android:packageName", o.getString("android:activity.packageName"));
        kk.putInt("android:animType", type);
        if (type == 1) {
            kk.putInt("android:animEnterRes", KkAnimations.animation(o.getInt("android:activity.animEnterRes")));
            kk.putInt("android:animExitRes", KkAnimations.animation(o.getInt("android:activity.animExitRes")));
        } else {
            kk.putInt("android:animStartX", o.getInt("android:activity.animStartX"));
            kk.putInt("android:animStartY", o.getInt("android:activity.animStartY"));
            kk.putInt("android:animStartWidth", o.getInt("android:activity.animWidth"));
            kk.putInt("android:animStartHeight", o.getInt("android:activity.animHeight"));
        }
        return kk;
    }
}
