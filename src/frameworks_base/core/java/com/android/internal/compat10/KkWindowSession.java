package com.android.internal.compat10;

import android.content.res.Configuration;
import android.graphics.Rect;
import android.graphics.Region;
import android.os.Binder;
import android.os.Bundle;
import android.os.IBinder;
import android.os.Parcel;
import android.os.RemoteException;
import android.util.MergedConfiguration;
import android.view.DisplayCutout;
import android.view.IWindow;
import android.view.IWindowId;
import android.view.IWindowSession;
import android.view.InputChannel;
import android.view.InsetsState;
import android.view.SurfaceControl;
import android.view.WindowManager;

/**
 * Android 10 IWindowSession on KitKat one: add, size and remove window of app
 * @hide
 */
final class KkWindowSession extends IWindowSession.Default {
    private static final String DESCRIPTOR = "android.view.IWindowSession";

    private final Binder mBinder = new Binder();
    private final IBinder mRemote;

    private static volatile IBinder sRemote;

    KkWindowSession(IBinder remote) {
        mRemote = remote;
        sRemote = remote;
    }

    // only for KkSurfaceWindow. Android 10 has no such call
    static void performDeferredDestroy(IWindow window) throws RemoteException {
        try (KkCall c = new KkCall(sRemote, DESCRIPTOR, 7)) { c.binder(KkWindow.of(window)).send(); }
    }

    @Override public IBinder asBinder() { return mBinder; }

    private KkCall call(int code) { return new KkCall(mRemote, DESCRIPTOR, code); }

    private void tell(int code, IBinder window) throws RemoteException {
        try (KkCall c = call(code)) { c.binder(window).send(); }
    }

    private static void readRect(Parcel p, Rect out) {
        if (p.readInt() != 0) out.readFromParcel(p);
    }

    @Override public int addToDisplay(IWindow window, int seq, WindowManager.LayoutParams attrs, int visibility,
            int displayId, Rect outFrame, Rect outContentInsets, Rect outStableInsets, Rect outOutsets,
            DisplayCutout.ParcelableWrapper cutout, InputChannel outInputChannel, InsetsState insets)
            throws RemoteException {
        try (KkCall c = call(2)) {
            final int result = c.binder(KkWindow.of(window)).i(seq).opt(attrs).i(visibility).i(displayId).sendInt();
            readRect(c.reply, outContentInsets);
            if (c.reply.readInt() != 0 && outInputChannel != null) outInputChannel.readFromParcel(c.reply);
            KkWindow.stable(outContentInsets, outStableInsets);
            outOutsets.setEmpty();
            // KitKat tell frame in relayout(). until then use whole screen
            final android.graphics.Point size = KkWindowManager.screenSize();
            outFrame.set(0, 0, size.x, size.y);
            if (result < 0) KkWindow.forget(window);
            return result;
        }
    }

    @Override public int addToDisplayWithoutInputChannel(IWindow window, int seq, WindowManager.LayoutParams attrs,
            int visibility, int displayId, Rect outContentInsets, Rect outStableInsets, InsetsState insets)
            throws RemoteException {
        try (KkCall c = call(4)) {
            final int result = c.binder(KkWindow.of(window)).i(seq).opt(attrs).i(visibility).i(displayId).sendInt();
            readRect(c.reply, outContentInsets);
            KkWindow.stable(outContentInsets, outStableInsets);
            if (result < 0) KkWindow.forget(window);
            return result;
        }
    }

    @Override public void remove(IWindow window) throws RemoteException {
        tell(5, KkWindow.of(window));
        KkWindow.forget(window);
    }

    @Override public int relayout(IWindow window, int seq, WindowManager.LayoutParams attrs, int width, int height,
            int visibility, int flags, long frameNumber, Rect outFrame, Rect outOverscanInsets,
            Rect outContentInsets, Rect outVisibleInsets, Rect outStableInsets, Rect outOutsets,
            Rect outBackdropFrame, DisplayCutout.ParcelableWrapper cutout, MergedConfiguration outConfig,
            SurfaceControl outSurface, InsetsState insets) throws RemoteException {
        try (KkCall c = call(6)) {
            final int result = c.binder(KkWindow.of(window)).i(seq).opt(attrs).i(width).i(height).i(visibility)
                    .i(flags & 3).sendInt();
            final Parcel r = c.reply;
            readRect(r, outFrame);
            readRect(r, outOverscanInsets);
            readRect(r, outContentInsets);
            readRect(r, outVisibleInsets);
            final Configuration config = r.readInt() != 0 ? KkDark.read(r) : null;
            outConfig.setTo(KkWindow.merged(config));
            if (r.readInt() != 0) {
                outSurface.readFromKitKat(r, outFrame.width(), outFrame.height());
            } else {
                outSurface.release();
            }
            KkWindow.stable(outContentInsets, outStableInsets);
            outOutsets.setEmpty();
            outBackdropFrame.set(outFrame);
            return result & 7;  // other bits mean other thing
        }
    }

    @Override public boolean outOfMemory(IWindow window) throws RemoteException {
        try (KkCall c = call(8)) { return c.binder(KkWindow.of(window)).sendBool(); }
    }

    @Override public void setTransparentRegion(IWindow window, Region region) throws RemoteException {
        try (KkCall c = call(9)) { c.binder(KkWindow.of(window)).opt(region).send(); }
    }

    @Override public void setInsets(IWindow window, int touchableInsets, Rect contentInsets, Rect visibleInsets,
            Region touchableRegion) throws RemoteException {
        try (KkCall c = call(10)) {
            c.binder(KkWindow.of(window)).i(touchableInsets).opt(contentInsets).opt(visibleInsets)
                    .opt(touchableRegion).send();
        }
    }

    @Override public void getDisplayFrame(IWindow window, Rect outFrame) throws RemoteException {
        try (KkCall c = call(11)) { readRect(c.binder(KkWindow.of(window)).send().reply, outFrame); }
    }

    @Override public void finishDrawing(IWindow window) throws RemoteException { tell(12, KkWindow.of(window)); }

    @Override public void setInTouchMode(boolean touch) throws RemoteException {
        try (KkCall c = call(13)) { c.b(touch).send(); }
    }

    @Override public boolean getInTouchMode() throws RemoteException {
        try (KkCall c = call(14)) { return c.sendBool(); }
    }

    @Override public boolean performHapticFeedback(int effect, boolean always) throws RemoteException {
        final IBinder window = KkWindow.last();
        if (window == null) return false;
        switch (effect) {
            case 0: case 1: case 3: break;  // long press, virtual key, keyboard tap
            case 4: effect = 3; break;      // clock tick
            case 6: effect = 1; break;      // context click
            default: return false;
        }
        try (KkCall c = call(15)) { return c.binder(window).i(effect).b(always).sendBool(); }
    }

    @Override public void setWallpaperPosition(IBinder window, float x, float y, float xStep, float yStep)
            throws RemoteException {
        try (KkCall c = call(21)) {
            c.binder(KkWindow.map(window));
            c.data.writeFloat(x);
            c.data.writeFloat(y);
            c.data.writeFloat(xStep);
            c.data.writeFloat(yStep);
            c.send();
        }
    }

    @Override public void wallpaperOffsetsComplete(IBinder window) throws RemoteException {
        tell(22, KkWindow.map(window));
    }

    @Override public Bundle sendWallpaperCommand(IBinder window, String action, int x, int y, int z, Bundle extras,
            boolean sync) throws RemoteException {
        try (KkCall c = call(23)) {
            return c.binder(KkWindow.map(window)).s(action).i(x).i(y).i(z).opt(extras).b(sync)
                    .sendOpt(Bundle.CREATOR);
        }
    }

    @Override public void wallpaperCommandComplete(IBinder window, Bundle result) throws RemoteException {
        try (KkCall c = call(24)) { c.binder(KkWindow.map(window)).opt(result).send(); }
    }

    @Override public void onRectangleOnScreenRequested(IBinder token, Rect rectangle) throws RemoteException {
        try (KkCall c = call(26)) { c.binder(KkWindow.map(token)).opt(rectangle).i(0).send(); }
    }

    @Override public IWindowId getWindowId(IBinder window) throws RemoteException {
        try (KkCall c = call(27)) {
            return IWindowId.Stub.asInterface(c.binder(KkWindow.map(window)).send().reply.readStrongBinder());
        }
    }
}
