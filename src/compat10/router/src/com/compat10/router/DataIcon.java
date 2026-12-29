package com.compat10.router;

import android.util.Log;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedHelpers;

// KitKat status bar hide mobile data icon and arrows in every call, except 3G. on 2G call really stop data
// but VoLTE call stay on 4G. so say 4G is 3G while bar decide, icon itself is still "4G"
// normal call leave 4G first, then it is shown as before
final class DataIcon {
    private static final String CONTROLLER = "com.android.systemui.statusbar.policy.NetworkController", TYPE = "com.mediatek.systemui.ext.NetworkType";

    static void hook(ClassLoader loader) {
        final Class<?> type = XposedHelpers.findClass(TYPE, loader);
        final Object lte = XposedHelpers.getStaticObjectField(type, "Type_4G"), umts = XposedHelpers.getStaticObjectField(type, "Type_3G");
        XposedHelpers.findAndHookMethod(CONTROLLER, loader, "updateDataIcon", int.class, new XC_MethodHook() {
            private boolean mChanged;  // status bar do this on one thread

            @Override protected void beforeHookedMethod(MethodHookParam p) {
                final Object[] types = (Object[]) XposedHelpers.getObjectField(p.thisObject, "mNetworkType");
                final int slot = (Integer) p.args[0];
                mChanged = types[slot] == lte;
                if (mChanged) types[slot] = umts;
            }

            @Override protected void afterHookedMethod(MethodHookParam p) {
                if (mChanged) ((Object[]) XposedHelpers.getObjectField(p.thisObject, "mNetworkType"))[(Integer) p.args[0]] = lte;
                mChanged = false;
            }
        });
        Log.i(Router.TAG, "status bar: 4G stays visible in calls");
    }

    private DataIcon() { }
}
