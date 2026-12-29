package com.android.internal.compat10;

import android.os.Binder;
import android.os.CoolingDevice;
import android.os.IBinder;
import android.os.IThermalEventListener;
import android.os.IThermalService;
import android.os.IThermalStatusListener;
import android.os.PowerManager;
import android.os.RemoteException;
import android.os.Temperature;

import java.util.Collections;
import java.util.List;

/**
 * KitKat has no thermal service, and Android 10 PowerManager does not expect it is missing
 * answer is always "not throttled". limit of kernel is not told to app
 * @hide
 */
final class KkThermal extends IThermalService.Default {
    private final Binder mBinder = new Binder();

    @Override public IBinder asBinder() { return mBinder; }

    @Override public int getCurrentThermalStatus() { return PowerManager.THERMAL_STATUS_NONE; }

    // same as Android 10: tell new listener the state once
    @Override public boolean registerThermalStatusListener(IThermalStatusListener listener) throws RemoteException {
        listener.onStatusChange(PowerManager.THERMAL_STATUS_NONE);
        return true;
    }

    @Override public boolean unregisterThermalStatusListener(IThermalStatusListener listener) { return true; }

    @Override public boolean registerThermalEventListener(IThermalEventListener listener) { return true; }

    @Override public boolean registerThermalEventListenerWithType(IThermalEventListener listener, int type) {
        return true;
    }

    @Override public boolean unregisterThermalEventListener(IThermalEventListener listener) { return true; }

    @Override public List<Temperature> getCurrentTemperatures() { return Collections.emptyList(); }

    @Override public List<Temperature> getCurrentTemperaturesWithType(int type) { return Collections.emptyList(); }

    @Override public List<CoolingDevice> getCurrentCoolingDevices() { return Collections.emptyList(); }

    @Override public List<CoolingDevice> getCurrentCoolingDevicesWithType(int type) { return Collections.emptyList(); }
}
