package com.android.internal.compat10;

import android.graphics.Point;
import android.graphics.Rect;
import android.hardware.display.DisplayManagerGlobal;
import android.os.Binder;
import android.os.IBinder;
import android.os.RemoteException;
import android.view.Display;
import android.view.DisplayInfo;
import android.view.IOnKeyguardExitResult;
import android.view.IRotationWatcher;
import android.view.IWindowManager;
import android.view.IWindowSession;
import android.view.IWindowSessionCallback;

import com.android.internal.policy.IKeyguardDismissCallback;

/**
 * Android 10 IWindowManager on KitKat one
 * @hide
 */
final class KkWindowManager extends IWindowManager.Default {
    private static final String DESCRIPTOR = "android.view.IWindowManager";

    private final Binder mBinder = new Binder();
    private final IBinder mRemote;
    private static volatile boolean sNavigationBar;

    KkWindowManager(IBinder remote) { mRemote = remote; }

    @Override public IBinder asBinder() { return mBinder; }

    // false until first window session
    static boolean hasBar() { return sNavigationBar; }

    private KkCall call(int code) { return new KkCall(mRemote, DESCRIPTOR, code); }

    static Point screenSize() {
        final DisplayInfo info = DisplayManagerGlobal.getInstance().getDisplayInfo(Display.DEFAULT_DISPLAY);
        return info != null ? new Point(info.logicalWidth, info.logicalHeight) : new Point();
    }

    @Override public IWindowSession openSession(IWindowSessionCallback callback) throws RemoteException {
        sNavigationBar = hasNavigationBar(Display.DEFAULT_DISPLAY);
        try (KkCall c = call(4)) {  // KitKat want keyboard connection of app here
            final IBinder session = c.binder(KkInput.CLIENT).binder(KkInputMethodManager.DEFAULT_CONTEXT).send().reply.readStrongBinder();
            return (IWindowSession) KkServices.traced(new KkWindowSession(session), IWindowSession.class);
        }
    }

    // display
    private void size(int code, int displayId, Point out) throws RemoteException {
        try (KkCall c = call(code)) {
            if (c.i(displayId).sendInt() != 0) out.readFromParcel(c.reply);
        }
    }

    @Override public void getInitialDisplaySize(int displayId, Point out) throws RemoteException {
        size(6, displayId, out);
    }

    @Override public void getBaseDisplaySize(int displayId, Point out) throws RemoteException {
        size(7, displayId, out);
    }

    @Override public int getInitialDisplayDensity(int displayId) throws RemoteException {
        try (KkCall c = call(10)) { return c.i(displayId).sendInt(); }
    }

    @Override public int getBaseDisplayDensity(int displayId) throws RemoteException {
        try (KkCall c = call(11)) { return c.i(displayId).sendInt(); }
    }

    @Override public boolean hasNavigationBar(int displayId) throws RemoteException {
        try (KkCall c = call(67)) { return c.sendBool(); }
    }

    @Override public void getStableInsets(int displayId, Rect out) throws RemoteException {
        KkWindow.stable(new Rect(0, 1000, 0, hasNavigationBar(displayId) ? 1000 : 0), out);
    }

    @Override public int getPreferredOptionsPanelGravity(int displayId) throws RemoteException {
        try (KkCall c = call(60)) { return c.sendInt(); }
    }

    // rotation
    @Override public int getDefaultDisplayRotation() throws RemoteException {
        try (KkCall c = call(57)) { return c.sendInt(); }
    }

    @Override public int watchRotation(IRotationWatcher watcher, int displayId) throws RemoteException {
        try (KkCall c = call(58)) { return c.binder(watcher.asBinder()).sendInt(); }
    }

    @Override public void removeRotationWatcher(IRotationWatcher watcher) throws RemoteException {
        try (KkCall c = call(59)) { c.binder(watcher.asBinder()).send(); }
    }

    // animation speed
    @Override public float getAnimationScale(int which) throws RemoteException {
        try (KkCall c = call(49)) { return c.i(which).send().reply.readFloat(); }
    }

    @Override public float[] getAnimationScales() throws RemoteException {
        try (KkCall c = call(50)) { return c.send().reply.createFloatArray(); }
    }

    @Override public float getCurrentAnimatorScale() throws RemoteException {
        final float[] scales = getAnimationScales();
        return scales != null && scales.length > 2 ? scales[2] : 1;
    }

    // lock screen
    @Override public boolean isKeyguardLocked() throws RemoteException {
        try (KkCall c = call(44)) { return c.sendBool(); }
    }

    @Override public boolean isKeyguardSecure(int userId) throws RemoteException {
        try (KkCall c = call(45)) { return c.sendBool(); }
    }

    @Override public void disableKeyguard(IBinder token, String tag, int userId) throws RemoteException {
        try (KkCall c = call(41)) { c.binder(token).s(tag).send(); }
    }

    @Override public void reenableKeyguard(IBinder token, int userId) throws RemoteException {
        try (KkCall c = call(42)) { c.binder(token).send(); }
    }

    @Override public void exitKeyguardSecurely(IOnKeyguardExitResult callback) throws RemoteException {
        try (KkCall c = call(43)) { c.binder(callback.asBinder()).send(); }
    }

    @Override public void dismissKeyguard(IKeyguardDismissCallback callback, CharSequence message)
            throws RemoteException {
        try (KkCall c = call(47)) { c.send(); }
        if (callback == null) return;
        if (isKeyguardLocked()) callback.onDismissCancelled(); else callback.onDismissSucceeded();
    }

    @Override public boolean isSafeModeEnabled() throws RemoteException {
        try (KkCall c = call(72)) { return c.sendBool(); }
    }

    // Android 10 feature that screen has anyway
    @Override public int getWindowingMode(int displayId) { return 1; /* full screen */ }

    @Override public boolean shouldShowSystemDecors(int displayId) { return true; }

    @Override public boolean shouldShowIme(int displayId) { return true; }
}
