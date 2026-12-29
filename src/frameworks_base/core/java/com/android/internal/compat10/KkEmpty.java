package com.android.internal.compat10;

import android.content.pm.ParceledListSlice;
import android.content.res.Configuration;
import android.os.Binder;
import android.os.Bundle;
import android.os.Environment;
import android.os.IBinder;
import android.os.IInterface;
import android.os.UserHandle;
import android.os.storage.StorageVolume;
import android.util.ArrayMap;

import java.io.File;
import java.lang.reflect.Array;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * service without translator yet. on Android 10 app expect it and crash if missing, so it is here
 * but empty: empty list, false, 0. what app store or start by it is lost (shortcuts)
 * when real translator is made, remove line in this table. service whose manager is ok with missing one is not listed
 * @hide
 */
final class KkEmpty {
    private static final ArrayMap<String, String> sTypes = new ArrayMap<>();
    private static final ArrayMap<String, Object> sAnswers = new ArrayMap<>();

    static {
        sTypes.put("appwidget", "com.android.internal.appwidget.IAppWidgetService");
        sTypes.put("deviceidle", "android.os.IDeviceIdleController");
        sTypes.put("device_policy", "android.app.admin.IDevicePolicyManager");
        sTypes.put("dropbox", "com.android.internal.os.IDropBoxManagerService");
        sTypes.put("launcherapps", "android.content.pm.ILauncherApps");
        sTypes.put("media_router", "android.media.IMediaRouterService");
        sTypes.put("mount", "android.os.storage.IStorageManager");
        sTypes.put("netstats", "android.net.INetworkStatsService");
        sTypes.put("restrictions", "android.content.IRestrictionsManager");
        sTypes.put("role", "android.app.role.IRoleManager");
        sTypes.put("search", "android.app.ISearchManager");
        sTypes.put("shortcut", "android.content.pm.IShortcutService");
        sTypes.put("textservices", "com.android.internal.textservice.ITextServicesManager");
        sTypes.put("trust", "android.app.trust.ITrustManager");
        sTypes.put("uimode", "android.app.IUiModeManager");
        sTypes.put("uri_grants", "android.app.IUriGrantsManager");
        sTypes.put("usagestats", "android.app.usage.IUsageStatsManager");
        sTypes.put("usb", "android.hardware.usb.IUsbManager");

        sAnswers.put("uimode.getCurrentModeType", Configuration.UI_MODE_TYPE_NORMAL);
        // KitKat has no Doze, so every app is like exempt from battery optimisation (Instagram ask this, crashed on null)
        sAnswers.put("deviceidle.isPowerSaveWhitelistApp", true);
        sAnswers.put("deviceidle.isPowerSaveWhitelistExceptIdleApp", true);
    }

    private KkEmpty() {}

    static boolean has(String name) { return sTypes.containsKey(name); }

    static IBinder make(String name) {
        final Class<?> type;
        try {
            type = Class.forName(sTypes.get(name));
        } catch (ClassNotFoundException e) {
            throw new IllegalStateException(e);
        }
        final Binder binder = new Binder();
        binder.attachInterface((IInterface) Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[] {type},
                (proxy, method, args) -> {
                    if (method.getDeclaringClass() == Object.class) return object(proxy, name, method, args);
                    if (method.getName().equals("asBinder")) return binder;
                    if (KkServices.trace()) KkServices.missing(name + "." + method.getName());
                    if (method.getName().equals("getVolumeList")) return volumes();
                    if (method.getName().equals("getNightMode")) return KkDark.mode();
                    final Object answer = sAnswers.get(name + '.' + method.getName());
                    return answer != null ? answer : nothing(method.getReturnType());
                }), type.getName());
        return binder;
    }

    private static Object object(Object proxy, String name, Method method, Object[] args) {
        switch (method.getName()) {
            case "equals": return proxy == args[0];
            case "hashCode": return System.identityHashCode(proxy);
            default: return "empty " + name;
        }
    }

    private static Object nothing(Class<?> type) {
        if (type == boolean.class) return false;
        if (type == int.class) return 0;
        if (type == long.class) return 0L;
        if (type == float.class) return 0f;
        if (type == double.class) return 0d;
        if (type == byte.class) return (byte) 0;
        if (type == char.class) return (char) 0;
        if (type.isArray()) return Array.newInstance(type.getComponentType(), 0);
        if (type == List.class) return new ArrayList<Object>();
        if (type == Map.class) return new HashMap<Object, Object>();
        if (type == ParceledListSlice.class) return ParceledListSlice.emptyList();
        if (type == Bundle.class) return new Bundle();
        return null;
    }

    // internal storage of phone, at KitKat place
    private static StorageVolume[] volumes() {
        final String path = System.getenv("EXTERNAL_STORAGE");
        final File dir = new File(path != null ? path : "/storage/sdcard0");
        return new StorageVolume[] {new StorageVolume("emulated;0", dir, dir, "Internal storage", true, false, true, false,
                0, UserHandle.of(UserHandle.myUserId()), null, Environment.MEDIA_MOUNTED)};
    }
}
