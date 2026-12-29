package com.compat10.config;

import android.os.IBinder;
import android.os.Parcel;
import android.util.Log;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

// client of compat10.config (router module, in system_server). plain call, see ConfigService there
final class Keeper {
    static final int GET = 1, SET = 2, APPS = 4, SET_SERVICE = 6, STOP = 7, STAGE = 8;
    static final int ALLOWED = 0, DENIED = 1, ASK = 2;
    private static final String TAG = "compat10config";

    // Android permission -> our key (string id perm_<key>). must be same table as KkRuntimePermissions
    static final Map<String, String> KEYS = new LinkedHashMap<String, String>();
    static {
        KEYS.put("android.permission.READ_EXTERNAL_STORAGE", "storage");
        KEYS.put("android.permission.WRITE_EXTERNAL_STORAGE", "storage");
        KEYS.put("android.permission.ACCESS_MEDIA_LOCATION", "media_location");
        KEYS.put("android.permission.ACCESS_BACKGROUND_LOCATION", "background_location");
        KEYS.put("android.permission.ACTIVITY_RECOGNITION", "activity");
        KEYS.put("android.permission.BODY_SENSORS", "body_sensors");
        KEYS.put("android.permission.READ_CALENDAR", "calendar");
        KEYS.put("android.permission.WRITE_CALENDAR", "calendar");
        KEYS.put("android.permission.GET_ACCOUNTS", "accounts");
        KEYS.put("android.permission.READ_PHONE_NUMBERS", "phone_numbers");
        KEYS.put("android.permission.ANSWER_PHONE_CALLS", "answer_calls");
        KEYS.put("android.permission.RECEIVE_SMS", "receive_sms");
        KEYS.put("android.permission.RECEIVE_MMS", "receive_sms");
        KEYS.put("android.permission.RECEIVE_WAP_PUSH", "receive_sms");
        KEYS.put("android.permission.PROCESS_OUTGOING_CALLS", "outgoing_calls");
        KEYS.put("com.android.voicemail.permission.ADD_VOICEMAIL", "voicemail");
        KEYS.put("android.permission.USE_SIP", "sip");
        KEYS.put("android.permission.SYSTEM_ALERT_WINDOW", "overlay");
        KEYS.put("android.permission.WRITE_SETTINGS", "write_settings");
        KEYS.put("android.permission.REQUEST_INSTALL_PACKAGES", "install_apps");
    }

    private Keeper() {}

    private static IBinder service() throws Exception {
        return (IBinder) Class.forName("android.os.ServiceManager").getMethod("getService", String.class)
                .invoke(null, "compat10.config");
    }

    // Android 10 apps. null = no service (router is not active)
    static List<String> apps() {
        final Parcel data = Parcel.obtain(), reply = Parcel.obtain();
        try {
            final IBinder s = service();
            if (s == null) return null;
            s.transact(APPS, data, reply, 0);
            final int n = reply.readInt();
            if (n < 0) return null;
            final List<String> out = new ArrayList<String>(n);
            for (int i = 0; i < n; i++) out.add(reply.readString());
            return out;
        } catch (Exception e) {
            Log.e(TAG, "no app list", e);
            return null;
        } finally {
            data.recycle();
            reply.recycle();
        }
    }

    static int get(String pkg, String key) {
        return call(GET, pkg, key, -1);
    }

    static boolean set(String pkg, String key, int state) {
        return call(SET, pkg, key, state) == 0;
    }

    // app service on or off (KitKat component switch, system_server set it)
    static boolean setService(String pkg, String cls, boolean on) {
        return raw(SET_SERVICE, pkg, cls, on ? 1 : 0) == 0;
    }

    // bundle parts (base first) to system_server. it check same signer for all and keep splits
    // until KitKat installed the base. 0 = staged, -3 = different signer, other = failed
    static int stage(String pkg, int versionCode, java.io.File[] files) {
        final Parcel data = Parcel.obtain(), reply = Parcel.obtain();
        final android.os.ParcelFileDescriptor[] fds = new android.os.ParcelFileDescriptor[files.length];
        try {
            final IBinder s = service();
            if (s == null) return -1;
            data.writeString(pkg);
            data.writeInt(versionCode);
            data.writeInt(files.length);
            for (int i = 0; i < files.length; i++) {
                fds[i] = android.os.ParcelFileDescriptor.open(files[i], android.os.ParcelFileDescriptor.MODE_READ_ONLY);
                data.writeFileDescriptor(fds[i].getFileDescriptor());
            }
            s.transact(STAGE, data, reply, 0);
            return reply.readInt();
        } catch (Exception e) {
            Log.e(TAG, "bundle not staged", e);
            return -1;
        } finally {
            for (android.os.ParcelFileDescriptor f : fds) {
                try {
                    if (f != null) f.close();
                } catch (Exception ignored) {
                }
            }
            data.recycle();
            reply.recycle();
        }
    }

    // force stop, system_server do it
    static boolean stop(String pkg) {
        return raw(STOP, pkg, null, 0) == 0;
    }

    private static int raw(int code, String pkg, String text, int value) {
        final Parcel data = Parcel.obtain(), reply = Parcel.obtain();
        try {
            final IBinder s = service();
            if (s == null) return -1;
            data.writeString(pkg);
            if (text != null) {
                data.writeString(text);
                data.writeInt(value);
            }
            s.transact(code, data, reply, 0);
            return reply.readInt();
        } catch (Exception e) {
            Log.e(TAG, "call " + code + " failed", e);
            return -1;
        } finally {
            data.recycle();
            reply.recycle();
        }
    }

    private static int call(int code, String pkg, String key, int state) {
        final Parcel data = Parcel.obtain(), reply = Parcel.obtain();
        try {
            final IBinder s = service();
            if (s == null) return -1;
            data.writeString(pkg);
            data.writeString(key);
            if (code == SET) data.writeInt(state);
            s.transact(code, data, reply, 0);
            return reply.readInt();
        } catch (Exception e) {
            Log.e(TAG, "call " + code + " failed", e);
            return -1;
        } finally {
            data.recycle();
            reply.recycle();
        }
    }
}
