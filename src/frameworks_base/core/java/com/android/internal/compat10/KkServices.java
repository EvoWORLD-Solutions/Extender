package com.android.internal.compat10;

import android.os.Binder;
import android.os.IBinder;
import android.os.IInterface;
import android.os.Parcel;
import android.os.RemoteException;
import android.os.SystemProperties;
import android.util.ArrayMap;
import android.util.ArraySet;
import android.util.Log;

import java.io.FileDescriptor;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.concurrent.ConcurrentHashMap;

/**
 * find translator for KitKat service. ServiceManager.getService() return what wrap() make from KitKat binder:
 * local object with Android 10 interface, or binder that only change call number
 * @hide
 */
public final class KkServices {
    static final String TAG = "compat10";
    private static final String KEYSTORE = "android.security.keystore";
    private static final ArrayMap<String, IBinder> sWrapped = new ArrayMap<>();
    private static final ArraySet<String> sMissing = new ArraySet<>();

    private KkServices() {}

    // compat10.trace=1 in compat10.prop: log every call without translation, once
    static boolean trace() { return SystemProperties.getInt("compat10.trace", 0) != 0; }

    // KitKat service behind Android 10 name, null = no translator
    public static String source(String name) {
        if (name == null) return null;
        switch (name) {
            case "activity":
            case "activity_task":
                return "activity";
            case "window":
            case "display":
            case "package":
            case "input":
            case "input_method":
            case "location":
            case "notification":
            case "account":
            case "netpolicy":
            case "media.camera":
                return name;
            case "phone":
            case "isub":
            case "telephony.registry":
                return "phone";
            case KEYSTORE:  // Android 10's own keystore process (patch_keystore.py), not KitKat service with this name
                return "compat10.keystore";
            case "batteryproperties":
            case "batterystats":
            case "jobscheduler":
            case "media_session":
            case "thermalservice":
            case "webviewupdate":  // we answer without KitKat. any of its services is ok as remote side
                return "activity";
            default:
                if (KkEmpty.has(name)) return "activity";
                return KkTables.find(name) != null ? name : null;
        }
    }

    public static IBinder wrap(String name, IBinder remote) {
        if (remote == null) return null;
        if (KEYSTORE.equals(name)) return Binder.allowBlocking(remote);  // it speak Android 10. do not keep it, it can restart
        synchronized (sWrapped) {
            IBinder b = sWrapped.get(name);
            if (b == null) {
                b = make(name, Binder.allowBlocking(remote));
                sWrapped.put(name, b);
            }
            return b;
        }
    }

    private static IBinder make(String name, IBinder remote) {
        switch (name) {  // hand made ones
            case "activity":
                return local(new KkActivityManager(remote), android.app.IActivityManager.class);
            case "activity_task":
                return local(new KkActivityTaskManager(remote), android.app.IActivityTaskManager.class);
            case "window":
                return local(new KkWindowManager(remote), android.view.IWindowManager.class);
            case "display":
                return local(new KkDisplayManager(remote), android.hardware.display.IDisplayManager.class);
            case "package":
                return local(new KkPackageManager(remote), android.content.pm.IPackageManager.class);
            case "input":
                return local(new KkInputManager(remote), android.hardware.input.IInputManager.class);
            case "input_method":
                return local(new KkInputMethodManager(remote), com.android.internal.view.IInputMethodManager.class);
            case "location":
                return local(new KkLocation(remote), android.location.ILocationManager.class);
            case "notification":
                return local(new KkNotification(remote), android.app.INotificationManager.class);
            case "account":
                return local(new KkAccounts(remote), android.accounts.IAccountManager.class);
            case "netpolicy":
                return local(new KkConnectivity.Policy(), android.net.INetworkPolicyManager.class);
            case "media.camera":
                return local(new KkCamera(), android.hardware.ICameraService.class);
            case "phone":
                return local(new KkTelephony(), com.android.internal.telephony.ITelephony.class);
            case "isub":
                return local(new KkTelephony.Sub(), com.android.internal.telephony.ISub.class);
            case "telephony.registry":
                return local(new KkTelephony.Registry(), com.android.internal.telephony.ITelephonyRegistry.class);
            case "batteryproperties":
                return local(new KkBattery.Properties(), android.os.IBatteryPropertiesRegistrar.class);
            case "batterystats":
                return local(new KkBattery.Stats(), com.android.internal.app.IBatteryStats.class);
            case "media_session":
                return local(new KkMediaSession(), android.media.session.ISessionManager.class);
            case "jobscheduler":
                return local(KkJobs.get(), android.app.job.IJobScheduler.class);
            case "thermalservice":
                return local(new KkThermal(), android.os.IThermalService.class);
            case "webviewupdate":
                return local(new KkWebView(), android.webkit.IWebViewUpdateService.class);
        }
        if (KkEmpty.has(name)) return KkEmpty.make(name);
        final IBinder renumbered = new KkRenumber(name, remote, KkTables.find(name));
        switch (name) {
            case "connectivity":
                return mixed(new KkConnectivity(remote), android.net.IConnectivityManager.class, renumbered);
            case "power":
                return mixed(new KkSmallServices.Power(remote), android.os.IPowerManager.class, renumbered);
            case "alarm":
                return mixed(new KkSmallServices.Alarm(remote), android.app.IAlarmManager.class, renumbered);
            case "vibrator":
                return mixed(new KkSmallServices.Vibrator(remote), android.os.IVibratorService.class, renumbered);
            case "audio":
                return mixed(new KkSmallServices.Audio(remote), android.media.IAudioService.class, renumbered);
            case "content":
                return mixed(new KkSmallServices.Content(remote), android.content.IContentService.class, renumbered);
            case "user":
                return mixed(new KkSmallServices.User(remote), android.os.IUserManager.class, renumbered);
            case "appops":
                return mixed(new KkSmallServices.AppOps(remote), com.android.internal.app.IAppOpsService.class,
                        renumbered);
            case "nfc":
                return mixed(new KkNfc(remote), android.nfc.INfcAdapter.class, renumbered);
            case "bluetooth_manager":
                return mixed(new KkBluetooth(remote), android.bluetooth.IBluetoothManager.class, renumbered);
            default:
                return renumbered;
        }
    }

    // publish impl (its asBinder() is plain Binder), so Stub.asInterface() return it direct
    static IBinder local(IInterface impl, Class<?> type) {
        final Binder b = (Binder) impl.asBinder();
        b.attachInterface(traced(impl, type), type.getName());
        return b;
    }

    // binder that KitKat gave (not service by name), new call number from table: Bluetooth adapter and profiles
    static IBinder renumbered(String table, IBinder remote) {
        return new KkRenumber(table, remote, KkTables.find(table));
    }

    // true = binder of other process (KitKat), false = our wrapper or local object
    static boolean fromKitKat(IBinder b) {
        return !(b instanceof KkRenumber) && !(b instanceof Binder);
    }

    // our wrapper -> KitKat binder inside. others stay same
    static IBinder unwrap(IBinder b) {
        return b instanceof KkRenumber ? ((KkRenumber) b).mRemote : b;
    }

    // mixed() for such binder
    static IBinder mixedBinder(IInterface impl, Class<?> type, String table, IBinder remote) {
        return mixed(impl, type, renumbered(table, remote));
    }

    // call that impl translate goes to impl, others go to KitKat with KitKat number
    private static IBinder mixed(IInterface impl, Class<?> type, IBinder renumbered) {
        final Object rest;
        try {
            rest = Class.forName(type.getName() + "$Stub").getMethod("asInterface", IBinder.class)
                    .invoke(null, renumbered);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
        final Binder b = (Binder) impl.asBinder();
        b.attachInterface(proxy(impl, type, rest), type.getName());
        return b;
    }

    // trace on: log call that end in generated empty class (IFoo.Default)
    static IInterface traced(IInterface impl, Class<?> type) {
        return trace() ? proxy(impl, type, null) : impl;
    }

    private static IInterface proxy(IInterface impl, Class<?> type, Object rest) {
        final ConcurrentHashMap<Method, Method> known = new ConcurrentHashMap<>();
        return (IInterface) Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[] {type},
                (proxy, method, args) -> {
                    Method real = known.get(method);
                    if (real == null) {
                        real = impl.getClass().getMethod(method.getName(), method.getParameterTypes());
                        real.setAccessible(true);
                        if (real.getDeclaringClass().getName().endsWith("$Default")) {
                            if (rest != null) real = method; else missing(type.getSimpleName() + "." + method.getName());
                        }
                        known.put(method, real);
                    }
                    try {
                        // must be equals, not ==. ART make new Method object for every call. with == only first call reached KitKat
                        return real.invoke(rest != null && real.equals(method) ? rest : impl, args);
                    } catch (InvocationTargetException e) {
                        throw e.getCause();
                    }
                });
    }

    static void missing(String what) {
        synchronized (sMissing) {
            if (sMissing.add(what)) Log.w(TAG, "not translated: " + what);
        }
    }

    // for service with same arguments on both sides, only call number change
    private static final class KkRenumber implements IBinder {
        private final String mName;
        private final IBinder mRemote;
        private final short[] mCodes;  // index = Android 10 number, value = KitKat number (0 = KitKat has none)

        KkRenumber(String name, IBinder remote, short[] codes) {
            mName = name;
            mRemote = remote;
            mCodes = codes;
        }

        @Override public boolean transact(int code, Parcel data, Parcel reply, int flags) throws RemoteException {
            if (code > LAST_CALL_TRANSACTION) return mRemote.transact(code, data, reply, flags);
            final int kk = code < mCodes.length ? mCodes[code] : 0;
            if (kk != 0) return mRemote.transact(kk, data, reply, flags);
            // empty reply is read as: no exception, then 0, false or null
            missing(mName + " call " + code);
            return true;
        }

        @Override public String getInterfaceDescriptor() throws RemoteException {
            return mRemote.getInterfaceDescriptor();
        }

        @Override public boolean pingBinder() { return mRemote.pingBinder(); }

        @Override public boolean isBinderAlive() { return mRemote.isBinderAlive(); }

        @Override public IInterface queryLocalInterface(String descriptor) { return null; }

        @Override public void dump(FileDescriptor fd, String[] args) throws RemoteException {
            mRemote.dump(fd, args);
        }

        @Override public void dumpAsync(FileDescriptor fd, String[] args) throws RemoteException {
            mRemote.dumpAsync(fd, args);
        }

        @Override public void shellCommand(FileDescriptor in, FileDescriptor out, FileDescriptor err, String[] args,
                android.os.ShellCallback callback, android.os.ResultReceiver result) {}

        @Override public void linkToDeath(DeathRecipient r, int flags) throws RemoteException {
            mRemote.linkToDeath(r, flags);
        }

        @Override public boolean unlinkToDeath(DeathRecipient r, int flags) {
            return mRemote.unlinkToDeath(r, flags);
        }
    }
}
