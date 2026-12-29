package com.android.internal.compat10;

import android.app.ActivityThread;
import android.app.Application;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothProfile;
import android.bluetooth.IBluetooth;
import android.bluetooth.IBluetoothA2dp;
import android.bluetooth.IBluetoothGatt;
import android.bluetooth.IBluetoothHeadset;
import android.bluetooth.IBluetoothManager;
import android.bluetooth.IBluetoothManagerCallback;
import android.bluetooth.IBluetoothProfileServiceConnection;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.content.pm.ResolveInfo;
import android.os.Binder;
import android.os.IBinder;
import android.os.RemoteException;
import android.util.Log;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

/**
 * Bluetooth for Android 10 app on KitKat Bluetooth stack (MediaTek com.android.bluetooth)
 * manager, adapter, headset and A2DP profile: mostly only new call number (KkTables "bluetooth_manager", "bt", "bt_headset",
 * "bt_a2dp"). adapter and profile binder from KitKat is wrapped before app see it
 * not yet: Bluetooth LE (KitKat IBluetoothGatt is too different: getBluetoothGatt give null, scan report error),
 * RFCOMM/L2CAP socket (Android 10 socket manager, KitKat socket signal is 4 bytes shorter), other profiles (HID, PAN, PBAP...)
 * @hide
 */
final class KkBluetooth extends IBluetoothManager.Default {
    private static final String TAG = KkServices.TAG;
    private static final String DESCRIPTOR = "android.bluetooth.IBluetoothManager";

    private final Binder mBinder = new Binder();
    private final IBinder mRemote;
    // callback of app -> ours, KitKat get ours
    private final WeakHashMap<IBinder, IBluetoothManagerCallback.Stub> mCallbacks = new WeakHashMap<>();
    private final Map<IBinder, ServiceConnection> mProfiles = new HashMap<>();

    KkBluetooth(IBinder remote) { mRemote = remote; }

    @Override public IBinder asBinder() { return mBinder; }

    private KkCall call(int code) { return new KkCall(mRemote, DESCRIPTOR, code); }

    private static final WeakHashMap<IBinder, IBluetooth> sAdapters = new WeakHashMap<>();

    static IBluetooth adapter(IBinder kk) {
        if (kk == null) return null;
        synchronized (sAdapters) {
            IBluetooth a = sAdapters.get(kk);
            if (a == null) {
                a = IBluetooth.Stub.asInterface(KkServices.mixedBinder(new Adapter(kk), IBluetooth.class, "bt", kk));
                sAdapters.put(kk, a);
            }
            return a;
        }
    }

    @Override public IBluetooth registerAdapter(final IBluetoothManagerCallback callback) throws RemoteException {
        IBluetoothManagerCallback.Stub ours = null;
        if (callback != null) {
            synchronized (mCallbacks) {
                ours = mCallbacks.get(callback.asBinder());
                if (ours == null) {
                    ours = new IBluetoothManagerCallback.Stub() {
                        @Override public void onBluetoothServiceUp(IBluetooth kk) throws RemoteException {
                            callback.onBluetoothServiceUp(adapter(kk != null ? kk.asBinder() : null));
                        }

                        @Override public void onBluetoothServiceDown() throws RemoteException {
                            callback.onBluetoothServiceDown();
                        }

                        @Override public void onBrEdrDown() {}
                    };
                    mCallbacks.put(callback.asBinder(), ours);
                }
            }
        }
        try (KkCall c = call(1)) { return adapter(c.binder(ours).send().reply.readStrongBinder()); }
    }

    @Override public void unregisterAdapter(IBluetoothManagerCallback callback) throws RemoteException {
        if (callback == null) return;
        final IBluetoothManagerCallback.Stub ours;
        synchronized (mCallbacks) { ours = mCallbacks.remove(callback.asBinder()); }
        if (ours != null) try (KkCall c = call(2)) { c.binder(ours).send(); }
    }

    @Override public boolean disable(String packageName, boolean persist) throws RemoteException {
        try (KkCall c = call(8)) { return c.b(persist).sendBool(); }
    }

    @Override public int getState() throws RemoteException {
        try (KkCall c = call(5)) { return c.sendBool() ? 12 : 10; }  // STATE_ON : STATE_OFF
    }

    // no LE yet. no GATT = app know that LE scan is not possible, and does not send wrong call
    @Override public IBluetoothGatt getBluetoothGatt() { return null; }

    @Override public boolean isBleScanAlwaysAvailable() { return false; }
    @Override public int updateBleAppCount(IBinder b, boolean enable, String packageName) { return 0; }
    @Override public boolean isBleAppPresent() { return false; }
    @Override public boolean isHearingAidProfileSupported() { return false; }

    // profiles. Android 10 ask manager, KitKat app bind profile service itself
    @Override public boolean bindBluetoothProfileService(final int profile, final IBluetoothProfileServiceConnection conn) {
        final String action;
        switch (profile) {
            case BluetoothProfile.HEADSET: action = "android.bluetooth.IBluetoothHeadset"; break;
            case BluetoothProfile.A2DP: action = "android.bluetooth.IBluetoothA2dp"; break;
            default: return false;
        }
        final Application app = ActivityThread.currentApplication();
        if (app == null || conn == null) return false;
        final List<ResolveInfo> found = app.getPackageManager().queryIntentServices(new Intent(action), 0);
        if (found == null || found.isEmpty()) {
            Log.w(TAG, "bluetooth: no service for " + action);
            return false;
        }
        final Intent intent = new Intent(action).setClassName(found.get(0).serviceInfo.packageName, found.get(0).serviceInfo.name);
        final ServiceConnection sc = new ServiceConnection() {
            @Override public void onServiceConnected(ComponentName name, IBinder service) {
                try {
                    conn.onServiceConnected(name, profile == BluetoothProfile.HEADSET
                            ? KkServices.mixedBinder(new Headset(service), IBluetoothHeadset.class, "bt_headset", service)
                            : KkServices.mixedBinder(new A2dp(service), IBluetoothA2dp.class, "bt_a2dp", service));
                } catch (RemoteException e) {
                    Log.w(TAG, "bluetooth: " + e);
                }
            }

            @Override public void onServiceDisconnected(ComponentName name) {
                try {
                    conn.onServiceDisconnected(name);
                } catch (RemoteException ignored) {
                }
            }
        };
        if (!app.bindService(intent, sc, Context.BIND_AUTO_CREATE)) return false;
        synchronized (mProfiles) { mProfiles.put(conn.asBinder(), sc); }
        return true;
    }

    @Override public void unbindBluetoothProfileService(int profile, IBluetoothProfileServiceConnection conn) {
        final ServiceConnection sc;
        synchronized (mProfiles) { sc = mProfiles.remove(conn.asBinder()); }
        final Application app = ActivityThread.currentApplication();
        if (sc != null && app != null) {
            try {
                app.unbindService(sc);
            } catch (IllegalArgumentException ignored) {
            }
        }
    }

    // adapter: calls newer than KitKat
    static final class Adapter extends IBluetooth.Default {
        private final IBinder mKk;

        Adapter(IBinder kk) { mKk = kk; }
        private final Binder mBinder = new Binder();

        @Override public IBinder asBinder() { return mBinder; }


        @Override public long getSupportedProfiles() {
            return (1L << BluetoothProfile.HEADSET) | (1L << BluetoothProfile.A2DP);
        }

        @Override public int getMaxConnectedAudioDevices() { return 1; }

        @Override public int getIoCapability() { return 1; }  // display + yes/no, same as KitKat pairing

        @Override public int getLeIoCapability() { return 1; }

        @Override public long getDiscoveryEndMillis() { return -1; }

        // Android 8: connected to anything? KitKat know it only per profile
        @Override public int getConnectionState(BluetoothDevice device) throws RemoteException {
            final IBluetooth kk = IBluetooth.Stub.asInterface(KkServices.renumbered("bt", mKk));
            for (int p : new int[] {BluetoothProfile.HEADSET, BluetoothProfile.A2DP}) {
                if (kk.getProfileConnectionState(p) == BluetoothProfile.STATE_CONNECTED) return 1;  // CONNECTION_STATE_CONNECTED
            }
            return 0;
        }
    }

    private static BluetoothDevice first(List<BluetoothDevice> l) { return l != null && !l.isEmpty() ? l.get(0) : null; }

    static final class Headset extends IBluetoothHeadset.Default {
        private final IBinder mRaw;
        private final IBluetoothHeadset mKk;
        private final Binder mBinder = new Binder();

        @Override public IBinder asBinder() { return mBinder; }


        Headset(IBinder kk) {
            mRaw = kk;
            mKk = IBluetoothHeadset.Stub.asInterface(KkServices.renumbered("bt_headset", kk));
        }

        @Override public BluetoothDevice getActiveDevice() throws RemoteException { return first(mKk.getConnectedDevices()); }

        @Override public boolean setActiveDevice(BluetoothDevice device) { return true; }

        @Override public boolean isInbandRingingEnabled() { return false; }

        @Override public boolean getAudioRouteAllowed() { return true; }

        @Override public void setAudioRouteAllowed(boolean allowed) {}

        @Override public void setForceScoAudio(boolean forced) {}

        // KitKat want the device, use connected one
        @Override public boolean startScoUsingVirtualVoiceCall() throws RemoteException {
            return virtual(19);
        }

        @Override public boolean stopScoUsingVirtualVoiceCall() throws RemoteException {
            return virtual(20);
        }

        private boolean virtual(int code) throws RemoteException {
            final BluetoothDevice d = getActiveDevice();
            if (d == null) return false;
            try (KkCall c = new KkCall(mRaw, "android.bluetooth.IBluetoothHeadset", code)) {
                return c.opt(d).sendBool();
            }
        }
    }

    static final class A2dp extends IBluetoothA2dp.Default {
        private final IBluetoothA2dp mKk;

        private final Binder mBinder = new Binder();

        @Override public IBinder asBinder() { return mBinder; }

        A2dp(IBinder kk) { mKk = IBluetoothA2dp.Stub.asInterface(KkServices.renumbered("bt_a2dp", kk)); }

        @Override public BluetoothDevice getActiveDevice() throws RemoteException { return first(mKk.getConnectedDevices()); }

        @Override public boolean setActiveDevice(BluetoothDevice device) { return true; }

        @Override public int supportsOptionalCodecs(BluetoothDevice device) { return 0; }  // OPTIONAL_CODECS_NOT_SUPPORTED

        @Override public int getOptionalCodecsEnabled(BluetoothDevice device) { return 0; }
    }
}
