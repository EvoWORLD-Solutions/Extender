package com.android.internal.compat10;

import android.hardware.input.IInputDevicesChangedListener;
import android.hardware.input.IInputManager;
import android.hardware.input.KeyboardLayout;
import android.os.Binder;
import android.os.IBinder;
import android.os.RemoteException;
import android.view.InputDevice;

/**
 * Android 10 IInputManager (list of touch screens and keys) on KitKat one. touch itself does not come
 * here, it come on input channel of each window, see InputTransport.cpp
 * @hide
 */
final class KkInputManager extends IInputManager.Default {
    private static final String DESCRIPTOR = "android.hardware.input.IInputManager";

    private final Binder mBinder = new Binder();
    private final IBinder mRemote;

    KkInputManager(IBinder remote) { mRemote = remote; }

    @Override public IBinder asBinder() { return mBinder; }

    private KkCall call(int code) { return new KkCall(mRemote, DESCRIPTOR, code); }

    @Override public InputDevice getInputDevice(int id) throws RemoteException {
        try (KkCall c = call(1)) { return c.i(id).sendOpt(InputDevice.CREATOR); }
    }

    @Override public int[] getInputDeviceIds() throws RemoteException {
        try (KkCall c = call(2)) { return c.send().reply.createIntArray(); }
    }

    @Override public boolean isInputDeviceEnabled(int id) { return true; }

    @Override public boolean hasKeys(int id, int sources, int[] keyCodes, boolean[] exists) throws RemoteException {
        try (KkCall c = call(3)) {
            c.i(id).i(sources);
            c.data.writeIntArray(keyCodes);
            final boolean ok = c.i(exists == null ? -1 : exists.length).sendBool();
            if (exists != null) c.reply.readBooleanArray(exists);
            return ok;
        }
    }

    @Override public void registerInputDevicesChangedListener(IInputDevicesChangedListener listener)
            throws RemoteException {
        try (KkCall c = call(13)) { c.binder(listener.asBinder()).send(); }
    }

    @Override public KeyboardLayout[] getKeyboardLayouts() { return new KeyboardLayout[0]; }

    @Override public int isInTabletMode() { return -1; /* unknown */ }

    @Override public void vibrate(int id, long[] pattern, int repeat, IBinder token) throws RemoteException {
        try (KkCall c = call(14)) {
            c.i(id);
            c.data.writeLongArray(pattern);
            c.i(repeat).binder(token).send();
        }
    }

    @Override public void cancelVibrate(int id, IBinder token) throws RemoteException {
        try (KkCall c = call(15)) { c.i(id).binder(token).send(); }
    }
}
