package com.android.internal.compat10;

import android.app.ActivityThread;
import android.app.Application;
import android.content.pm.PackageManager;
import android.os.IBinder;
import android.os.Parcel;
import android.os.Process;
import android.os.ServiceManager;
import android.util.ArrayMap;
import android.util.ArraySet;
import android.util.Log;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.function.Consumer;

// Android 10 runtime permission on MediaTek permission manager (MoMS, service "mobile")
//
// AOSP KitKat give every permission at install. MediaTek add manager (app com.mediatek.security). for each app and
// each "sub-permission" it keep allowed / denied / ask, and show its own prompt when guarded call is made. Android 10 app
// (target SDK 23 or newer) expect dangerous permission is not granted at start, and ask for it. so:
// - check of app's own uid say "not granted" for MediaTek permission, until app asked once and got "allowed"
// - requestPermissions() goes to MoMS checkPermission (call 16): "allowed" or "denied" answer at once, "ask" show MediaTek prompt
// - granted answer is kept in app data folder (.compat10_permissions), so clear data = ask again
// KitKat install grant is still needed. real guard stay where it is (KitKat location service, our camera and
// microphone client ask MoMS at every use), so later "denied" in MediaTek manager is stronger than kept answer
public final class KkRuntimePermissions {
    private static final String TAG = "compat10";
    private static final String MOMS = "com.mediatek.common.mom.IMobileManagerService";
    private static final int CHECK_PERMISSION = 16;
    private static final String FILE = ".compat10_permissions";

    // Android permission -> MediaTek sub-permission (from MediaTek table in com.mediatek.mom.a)
    private static final ArrayMap<String, String> SUB = new ArrayMap<>();
    static {
        SUB.put("android.permission.READ_CONTACTS", "sub-permission.QUERY_CONTACTS");
        SUB.put("android.permission.WRITE_CONTACTS", "sub-permission.MODIFY_CONTACTS");
        SUB.put("android.permission.READ_CALL_LOG", "sub-permission.QUERY_CALL_LOG");
        SUB.put("android.permission.WRITE_CALL_LOG", "sub-permission.MODIFY_CALL_LOG");
        SUB.put("android.permission.ACCESS_FINE_LOCATION", "sub-permission.ACCESS_LOCATION");
        SUB.put("android.permission.ACCESS_COARSE_LOCATION", "sub-permission.ACCESS_LOCATION");
        SUB.put("android.permission.RECORD_AUDIO", "sub-permission.RECORD_MIC");
        SUB.put("android.permission.CAMERA", "sub-permission.OPEN_CAMERA");
        SUB.put("android.permission.CALL_PHONE", "sub-permission.MAKE_CALL");
        SUB.put("android.permission.READ_PHONE_STATE", "sub-permission.READ_PHONE_IMEI");
        SUB.put("android.permission.SEND_SMS", "sub-permission.SEND_SMS");
        SUB.put("android.permission.READ_SMS", "sub-permission.QUERY_SMS");
    }

    // newer permission, MediaTek does not know it. compat10.config in system_server keep it (router module, ConfigService), Config app
    // change it, system_server show prompt in MediaTek style. must be same table as Keeper.java of Config app
    private static final ArrayMap<String, String> NEW = new ArrayMap<>();
    static {
        NEW.put("android.permission.READ_EXTERNAL_STORAGE", "storage");
        NEW.put("android.permission.WRITE_EXTERNAL_STORAGE", "storage");
        NEW.put("android.permission.ACCESS_MEDIA_LOCATION", "media_location");
        NEW.put("android.permission.ACCESS_BACKGROUND_LOCATION", "background_location");
        NEW.put("android.permission.ACTIVITY_RECOGNITION", "activity");
        NEW.put("android.permission.BODY_SENSORS", "body_sensors");
        NEW.put("android.permission.READ_CALENDAR", "calendar");
        NEW.put("android.permission.WRITE_CALENDAR", "calendar");
        NEW.put("android.permission.GET_ACCOUNTS", "accounts");
        NEW.put("android.permission.READ_PHONE_NUMBERS", "phone_numbers");
        NEW.put("android.permission.ANSWER_PHONE_CALLS", "answer_calls");
        NEW.put("android.permission.RECEIVE_SMS", "receive_sms");
        NEW.put("android.permission.RECEIVE_MMS", "receive_sms");
        NEW.put("android.permission.RECEIVE_WAP_PUSH", "receive_sms");
        NEW.put("android.permission.PROCESS_OUTGOING_CALLS", "outgoing_calls");
        NEW.put("com.android.voicemail.permission.ADD_VOICEMAIL", "voicemail");
        NEW.put("android.permission.USE_SIP", "sip");
        NEW.put("android.permission.SYSTEM_ALERT_WINDOW", "overlay");
        NEW.put("android.permission.WRITE_SETTINGS", "write_settings");
        NEW.put("android.permission.REQUEST_INSTALL_PACKAGES", "install_apps");
    }
    // Android 10 give these in its settings, never by requestPermissions. so no prompt, only setting in Config app
    private static final ArraySet<String> SPECIAL = new ArraySet<>(java.util.Arrays.asList("overlay", "write_settings", "install_apps"));
    private static final String CONFIG = "compat10.config";
    private static final int GET = 1, REQUEST = 3, ALLOWED = 0, NO_KEEPER = -2;
    private static final long CACHE_MS = 2000;
    private static final ArrayMap<String, long[]> sStates = new ArrayMap<>();  // key -> {state, time}
    private static final ArraySet<String> sSession = new ArraySet<>();          // allowed once, until process end

    private static final Object sLock = new Object();
    private static final Object sAskLock = new Object();   // one prompt at a time
    private static final ThreadLocal<Boolean> sRaw = new ThreadLocal<>();
    private static ArraySet<String> sGranted;                // null = not read yet
    private static File sFile;

    private KkRuntimePermissions() {}

    // permission check call this with KitKat answer, get Android 10 answer
    public static int adjust(String permission, int uid, int kitkat) {
        if (kitkat != PackageManager.PERMISSION_GRANTED || sRaw.get() != null) return kitkat;
        if (uid != Process.myUid() || !runtimeApp()) return kitkat;
        final String key = NEW.get(permission);
        if (key != null) {
            final int state = state(key);
            if (state == NO_KEEPER) return kitkat;  // router not active: KitKat grant, as before
            synchronized (sSession) {
                return state == ALLOWED || sSession.contains(key) ? kitkat : PackageManager.PERMISSION_DENIED;
            }
        }
        if (!SUB.containsKey(permission)) return kitkat;
        return granted(permission) ? kitkat : PackageManager.PERMISSION_DENIED;
    }

    // for checkPermission(name, package). change only app's own package
    public static int adjust(String permission, String pkg, int kitkat) {
        final String own = ActivityThread.currentPackageName();
        return own != null && own.equals(pkg) ? adjust(permission, Process.myUid(), kitkat) : kitkat;
    }

    // Activity.requestPermissions without permission screen. ask on own thread (MediaTek prompt block caller
    // up to 35 s), {@code done} get result there
    public static void request(android.content.Context context, String[] names, Consumer<int[]> done) {
        final int[] results = new int[names.length];
        new Thread(() -> {
            synchronized (sAskLock) {
                final ArrayMap<String, Boolean> asked = new ArrayMap<>();  // sub-permission -> allowed
                for (int i = 0; i < names.length; i++) {
                    final String name = names[i];
                    sRaw.set(Boolean.TRUE);
                    final int kitkat;
                    try {
                        kitkat = context.checkPermission(name, Process.myPid(), Process.myUid());
                    } finally {
                        sRaw.remove();
                    }
                    final String key = NEW.get(name);
                    if (key != null && kitkat == PackageManager.PERMISSION_GRANTED && runtimeApp()) {
                        Boolean ok = asked.get(key);
                        if (ok == null) {
                            ok = SPECIAL.contains(key) ? adjust(name, Process.myUid(), kitkat) == PackageManager.PERMISSION_GRANTED
                                    : askConfig(key);
                            asked.put(key, ok);
                        }
                        results[i] = ok ? PackageManager.PERMISSION_GRANTED : PackageManager.PERMISSION_DENIED;
                        Log.i(TAG, "permission " + name + " (" + key + "): " + (ok ? "allowed" : "denied"));
                        continue;
                    }
                    final String sub = SUB.get(name);
                    if (kitkat != PackageManager.PERMISSION_GRANTED || sub == null || !runtimeApp()) {
                        results[i] = kitkat;
                        continue;
                    }
                    Boolean ok = asked.get(sub);
                    if (ok == null) {
                        ok = ask(sub);
                        asked.put(sub, ok);
                    }
                    results[i] = ok ? PackageManager.PERMISSION_GRANTED : PackageManager.PERMISSION_DENIED;
                    if (ok) remember(name);
                    Log.i(TAG, "permission " + name + " (" + sub + "): " + (ok ? "allowed" : "denied"));
                }
            }
            done.accept(results);
        }, "compat10 permissions").start();
    }

    // compat10.config GET, short cache because app check often: ALLOWED, DENIED, ASK or NO_KEEPER
    private static int state(String key) {
        final long now = android.os.SystemClock.uptimeMillis();
        synchronized (sStates) {
            final long[] c = sStates.get(key);
            if (c != null && now - c[1] < CACHE_MS) return (int) c[0];
        }
        int state = NO_KEEPER;
        final IBinder config = ServiceManager.getService(CONFIG);
        if (config != null) {
            final Parcel data = Parcel.obtain(), reply = Parcel.obtain();
            try {
                data.writeString(ActivityThread.currentPackageName());
                data.writeString(key);
                config.transact(GET, data, reply, 0);
                state = reply.readInt();
                if (state < 0) state = NO_KEEPER;
            } catch (Exception e) {
                Log.w(TAG, "compat10.config GET " + key + " failed", e);
            } finally {
                data.recycle();
                reply.recycle();
            }
        }
        synchronized (sStates) {
            sStates.put(key, new long[] {state, now});
        }
        return state;
    }

    // compat10.config REQUEST: the setting, or prompt when it is "ask". allowed once = until process end
    private static boolean askConfig(String key) {
        final IBinder config = ServiceManager.getService(CONFIG);
        if (config == null) return true;  // router not active: KitKat grant count, as before
        final Parcel data = Parcel.obtain(), reply = Parcel.obtain();
        try {
            data.writeString(ActivityThread.currentPackageName());
            data.writeString(key);
            config.transact(REQUEST, data, reply, 0);
            final boolean ok = reply.readInt() == ALLOWED;
            synchronized (sSession) {
                if (ok) sSession.add(key); else sSession.remove(key);
            }
            synchronized (sStates) {
                sStates.remove(key);
            }
            return ok;
        } catch (Exception e) {
            Log.w(TAG, "compat10.config REQUEST " + key + " failed", e);
            return false;
        } finally {
            data.recycle();
            reply.recycle();
        }
    }

    // MoMS checkPermission: 0 = allowed. show MediaTek prompt when setting is "ask"
    private static boolean ask(String sub) {
        final IBinder moms = ServiceManager.getKitKatService("mobile");
        if (moms == null) return true;  // no manager: KitKat install grant count
        final Parcel data = Parcel.obtain(), reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(MOMS);
            data.writeString(sub);
            data.writeInt(Process.myUid());
            moms.transact(CHECK_PERMISSION, data, reply, 0);
            reply.readException();
            return reply.readInt() == 0;
        } catch (Exception e) {
            Log.w(TAG, "MediaTek permission check " + sub + " failed", e);
            return false;
        } finally {
            data.recycle();
            reply.recycle();
        }
    }

    // app for Android 6+ ask at run time. older one keep all from install, same as Android 10
    private static boolean runtimeApp() {
        final Application app = ActivityThread.currentApplication();
        return app != null && app.getApplicationInfo().targetSdkVersion >= 23;
    }

    private static boolean granted(String permission) {
        synchronized (sLock) {
            return load().contains(permission);
        }
    }

    private static void remember(String permission) {
        synchronized (sLock) {
            if (!load().add(permission) || sFile == null) return;
            try (FileOutputStream out = new FileOutputStream(sFile)) {
                out.write(String.join("\n", sGranted).getBytes(StandardCharsets.UTF_8));
            } catch (Exception e) {
                Log.w(TAG, "cannot keep permission answers in " + sFile, e);
            }
        }
    }

    private static ArraySet<String> load() {
        if (sGranted != null) return sGranted;
        final Application app = ActivityThread.currentApplication();
        if (app == null) return new ArraySet<>();  // too early. nothing granted yet, read again later
        sGranted = new ArraySet<>();
        sFile = new File(app.getDataDir(), FILE);
        try {
            if (sFile.exists()) {
                for (String line : Files.readAllLines(sFile.toPath(), StandardCharsets.UTF_8)) {
                    if (!line.isEmpty()) sGranted.add(line);
                }
            }
        } catch (Exception e) {
            Log.w(TAG, "cannot read " + sFile, e);
        }
        return sGranted;
    }
}
