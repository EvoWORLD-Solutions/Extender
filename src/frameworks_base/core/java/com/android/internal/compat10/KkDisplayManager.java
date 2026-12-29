package com.android.internal.compat10;

import android.graphics.Point;
import android.hardware.display.IDisplayManager;
import android.hardware.display.IDisplayManagerCallback;
import android.hardware.display.WifiDisplayStatus;
import android.os.Binder;
import android.os.IBinder;
import android.os.RemoteException;
import android.view.Display;
import android.view.DisplayInfo;

/**
 * Android 10 IDisplayManager on KitKat one
 * @hide
 */
final class KkDisplayManager extends IDisplayManager.Default {
    private static final String DESCRIPTOR = "android.hardware.display.IDisplayManager";

    private final Binder mBinder = new Binder();
    private final IBinder mRemote;

    KkDisplayManager(IBinder remote) { mRemote = remote; }

    @Override public IBinder asBinder() { return mBinder; }

    private KkCall call(int code) { return new KkCall(mRemote, DESCRIPTOR, code); }

    @Override public DisplayInfo getDisplayInfo(int displayId) throws RemoteException {
        try (KkCall c = call(1)) { return c.i(displayId).sendOpt(DisplayInfo.CREATOR); }
    }

    @Override public int[] getDisplayIds() throws RemoteException {
        try (KkCall c = call(2)) { return c.send().reply.createIntArray(); }
    }

    @Override public void registerCallback(IDisplayManagerCallback callback) throws RemoteException {
        try (KkCall c = call(3)) { c.binder(callback.asBinder()).send(); }
    }

    @Override public boolean isUidPresentOnDisplay(int uid, int displayId) {
        return displayId == Display.DEFAULT_DISPLAY;
    }

    @Override public WifiDisplayStatus getWifiDisplayStatus() { return new WifiDisplayStatus(); }

    @Override public Point getStableDisplaySize() throws RemoteException {
        final DisplayInfo info = getDisplayInfo(Display.DEFAULT_DISPLAY);
        return new Point(info.getNaturalWidth(), info.getNaturalHeight());
    }
}
