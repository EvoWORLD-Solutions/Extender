package com.android.internal.compat10;

import android.app.ActivityThread;
import android.app.Application;
import android.app.PendingIntent;
import android.location.Criteria;
import android.location.ILocationListener;
import android.location.ILocationManager;
import android.location.Location;
import android.location.LocationRequest;
import android.os.Binder;
import android.os.Bundle;
import android.os.IBinder;
import android.os.Parcel;
import android.os.RemoteException;
import android.provider.Settings;
import android.text.TextUtils;
import android.util.ArrayMap;

import com.android.internal.location.ProviderProperties;

import java.util.ArrayList;
import java.util.List;

/**
 * Android 10 ILocationManager on KitKat one. not translated: satellite details, geofence, address (Geocoder)
 * @hide
 */
final class KkLocation extends ILocationManager.Default {
    private static final String DESCRIPTOR = "android.location.ILocationManager";

    private final Binder mBinder = new Binder();
    private final IBinder mRemote;
    private final ArrayMap<IBinder, Listener> mListeners = new ArrayMap<>();

    KkLocation(IBinder remote) { mRemote = remote; }

    @Override public IBinder asBinder() { return mBinder; }

    private KkCall call(int code) { return new KkCall(mRemote, DESCRIPTOR, code); }

    // KitKat call this. same four messages, other numbers
    private static final class Listener extends Binder {
        private static final String DESCRIPTOR = "android.location.ILocationListener";
        private final ILocationListener mApp;

        Listener(ILocationListener app) {
            mApp = app;
            attachInterface(null, DESCRIPTOR);
        }

        @Override
        protected boolean onTransact(int code, Parcel d, Parcel reply, int flags) throws RemoteException {
            if (code > LAST_CALL_TRANSACTION) return super.onTransact(code, d, reply, flags);
            d.enforceInterface(DESCRIPTOR);
            switch (code) {
                case 1:
                    mApp.onLocationChanged(d.readInt() != 0 ? Location.CREATOR.createFromParcel(d) : null);
                    break;
                case 2:
                    mApp.onStatusChanged(d.readString(), d.readInt(),
                            d.readInt() != 0 ? Bundle.CREATOR.createFromParcel(d) : null);
                    break;
                case 3:
                    mApp.onProviderEnabled(d.readString());
                    break;
                case 4:
                    mApp.onProviderDisabled(d.readString());
                    break;
            }
            return true;
        }
    }

    private IBinder wrap(ILocationListener listener) {
        if (listener == null) return null;
        synchronized (mListeners) {
            Listener l = mListeners.get(listener.asBinder());
            if (l == null) mListeners.put(listener.asBinder(), l = new Listener(listener));
            return l;
        }
    }

    @Override public void requestLocationUpdates(LocationRequest request, ILocationListener listener,
            PendingIntent intent, String pkg) throws RemoteException {
        try (KkCall c = call(1)) { c.opt(request).binder(wrap(listener)).opt(intent).s(pkg).send(); }
    }

    @Override public void removeUpdates(ILocationListener listener, PendingIntent intent, String pkg)
            throws RemoteException {
        final IBinder kk = wrap(listener);
        if (listener != null) {
            synchronized (mListeners) { mListeners.remove(listener.asBinder()); }
        }
        try (KkCall c = call(2)) { c.binder(kk).opt(intent).s(pkg).send(); }
    }

    // KitKat keep phone awake until app say this
    @Override public void locationCallbackFinished(ILocationListener listener) throws RemoteException {
        final IBinder kk;
        synchronized (mListeners) { kk = mListeners.get(listener.asBinder()); }
        if (kk == null) return;
        try (KkCall c = call(28)) { c.binder(kk).send(); }
    }

    @Override public Location getLastLocation(LocationRequest request, String pkg) throws RemoteException {
        try (KkCall c = call(5)) { return c.opt(request).s(pkg).sendOpt(Location.CREATOR); }
    }

    // providers
    private static List<String> list(KkCall c) throws RemoteException {
        final List<String> l = c.send().reply.createStringArrayList();
        return l != null ? l : new ArrayList<>();
    }

    @Override public List<String> getAllProviders() throws RemoteException {
        try (KkCall c = call(12)) { return list(c); }
    }

    @Override public List<String> getProviders(Criteria criteria, boolean enabledOnly) throws RemoteException {
        try (KkCall c = call(13)) { return list(c.opt(criteria).b(enabledOnly)); }
    }

    @Override public String getBestProvider(Criteria criteria, boolean enabledOnly) throws RemoteException {
        try (KkCall c = call(14)) { return c.opt(criteria).b(enabledOnly).send().reply.readString(); }
    }

    @Override public ProviderProperties getProviderProperties(String provider) throws RemoteException {
        try (KkCall c = call(16)) { return c.s(provider).sendOpt(ProviderProperties.CREATOR); }
    }

    @Override public boolean isProviderEnabledForUser(String provider, int userId) throws RemoteException {
        try (KkCall c = call(17)) { return c.s(provider).sendBool(); }
    }

    @Override public boolean isLocationEnabledForUser(int userId) {
        final Application app = ActivityThread.currentApplication();
        return app == null || !TextUtils.isEmpty(Settings.Secure.getString(app.getContentResolver(),
                Settings.Secure.LOCATION_PROVIDERS_ALLOWED));
    }

    @Override public boolean sendExtraCommand(String provider, String command, Bundle extras) throws RemoteException {
        try (KkCall c = call(26)) { return c.s(provider).s(command).opt(extras).sendBool(); }
    }

    // list that can not be null
    @Override public String[] getBackgroundThrottlingWhitelist() { return new String[0]; }

    @Override public String[] getIgnoreSettingsWhitelist() { return new String[0]; }
}
