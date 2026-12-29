package com.android.internal.compat10;

import android.app.ActivityManager;
import android.content.res.Configuration;
import android.content.res.Resources;
import android.graphics.Rect;
import android.os.Binder;
import android.os.Bundle;
import android.os.IBinder;
import android.os.Parcel;
import android.os.ParcelFileDescriptor;
import android.os.RemoteException;
import android.text.TextUtils;
import android.util.ArrayMap;
import android.util.DisplayMetrics;
import android.util.Log;
import android.util.MergedConfiguration;
import android.view.DisplayCutout;
import android.view.IWindow;
import android.view.WindowManager;
import android.view.WindowManager.LayoutParams;

/**
 * KitKat window manager see this as window of app (IWindow). pass KitKat message (resized, focus...)
 * to Android 10 window
 * @hide
 */
public final class KkWindow extends Binder {
    private static final String DESCRIPTOR = "android.view.IWindow";
    private static final ArrayMap<IBinder, KkWindow> sWindows = new ArrayMap<>();
    private static Configuration sConfig;
    private static KkWindow sLast;

    private final IWindow mWindow;

    private KkWindow(IWindow window) {
        mWindow = window;
        attachInterface(null, DESCRIPTOR);
    }

    static KkWindow of(IWindow window) {
        synchronized (sWindows) {
            KkWindow kk = sWindows.get(window.asBinder());
            if (kk == null) {
                kk = new KkWindow(window);
                sWindows.put(window.asBinder(), kk);
            }
            sLast = kk;
            return kk;
        }
    }

    // replace binder of Android 10 window (used as token too) by the one KitKat know
    static IBinder map(IBinder window) {
        synchronized (sWindows) {
            final KkWindow kk = sWindows.get(window);
            return kk != null ? kk : window;
        }
    }

    static void forget(IWindow window) {
        synchronized (sWindows) {
            final KkWindow kk = sWindows.remove(window.asBinder());
            if (sLast == kk) sLast = sWindows.isEmpty() ? null : sWindows.valueAt(sWindows.size() - 1);
        }
    }

    // window that user touched or opened last. for call that has no window on Android 10 any more
    static IBinder last() {
        synchronized (sWindows) { return sLast; }
    }

    // KitKat fill configuration only when it changed
    static MergedConfiguration merged(Configuration config) throws RemoteException {
        synchronized (sWindows) {
            if (config != null && !Configuration.EMPTY.equals(config)) {
                sConfig = new Configuration(config);
            } else if (sConfig == null) {
                sConfig = ActivityManager.getService().getConfiguration();
            }
            return new MergedConfiguration(sConfig, new Configuration());
        }
    }

    // part of insets that is system bars, without keyboard
    static void stable(Rect content, Rect out) {
        final DisplayMetrics m = Resources.getSystem().getDisplayMetrics();
        final int status = (int) (25 * m.density + 0.5f);
        final int navigation = KkWindowManager.hasBar() ? (int) (48 * m.density + 0.5f) : 0;
        out.set(Math.min(content.left, navigation), Math.min(content.top, status),
                Math.min(content.right, navigation), Math.min(content.bottom, navigation));
    }

    @Override
    protected boolean onTransact(int code, Parcel data, Parcel reply, int flags) throws RemoteException {
        if (code > LAST_CALL_TRANSACTION) return super.onTransact(code, data, reply, flags);
        data.enforceInterface(DESCRIPTOR);
        try {
            handle(code, data);
        } catch (RuntimeException e) {
            Log.e(KkServices.TAG, "window call " + code + " failed", e);
        }
        return true;
    }

    private static Rect rect(Parcel d) {
        return d.readInt() != 0 ? Rect.CREATOR.createFromParcel(d) : new Rect();
    }

    private void handle(int code, Parcel d) throws RemoteException {
        switch (code) {
            case 1:
                mWindow.executeCommand(d.readString(), d.readString(),
                        d.readInt() != 0 ? ParcelFileDescriptor.CREATOR.createFromParcel(d) : null);
                break;
            case 2: {
                final Rect frame = rect(d);
                final Rect overscan = rect(d);
                final Rect content = rect(d);
                final Rect visible = rect(d);
                final boolean report = d.readInt() != 0;
                final Configuration config = d.readInt() != 0 ? KkDark.read(d) : null;
                final Rect stable = new Rect();
                stable(content, stable);
                mWindow.resized(frame, overscan, content, visible, stable, new Rect(), report, merged(config),
                        new Rect(frame), false, false, 0, new DisplayCutout.ParcelableWrapper());
                break;
            }
            case 3:
                mWindow.moved(d.readInt(), d.readInt());
                break;
            case 4:
                mWindow.dispatchAppVisibility(d.readInt() != 0);
                break;
            case 5:
                mWindow.dispatchGetNewSurface();
                break;
            case 7: {
                final boolean focus = d.readInt() != 0;
                if (focus) {
                    synchronized (sWindows) {
                        if (sWindows.containsValue(this)) sLast = this;
                    }
                }
                mWindow.windowFocusChanged(focus, d.readInt() != 0);
                break;
            }
            case 8:
                mWindow.closeSystemDialogs(d.readString());
                break;
            case 9:
                mWindow.dispatchWallpaperOffsets(d.readFloat(), d.readFloat(), d.readFloat(), d.readFloat(),
                        d.readInt() != 0);
                break;
            case 10:
                mWindow.dispatchWallpaperCommand(d.readString(), d.readInt(), d.readInt(), d.readInt(),
                        d.readInt() != 0 ? Bundle.CREATOR.createFromParcel(d) : null, d.readInt() != 0);
                break;
            case 12:
                mWindow.dispatchSystemUiVisibilityChanged(d.readInt(), d.readInt(), d.readInt(), d.readInt());
                break;
            case 6:   // dispatchScreenState: Android 10 get this from display
            case 13:  // doneAnimating
            case 14:  // enableLog (MTK)
                break;
            default:
                KkServices.missing("IWindow call " + code);
        }
    }

    // framework animation style has other number on KitKat, so use only standard ones
    private static int animations(int id) {
        if (id == 0) return 0;
        if ((id >>> 24) != 1) return KkAnimations.style(id);  // app's own
        String name;
        try {
            name = Resources.getSystem().getResourceEntryName(id);
        } catch (Resources.NotFoundException e) {
            return 0;
        }
        if (name.contains("Dialog")) return 0x01030002;
        if (name.contains("Toast")) return 0x01030004;
        if (name.contains("Popup") || name.contains("DropDown")) return 0;
        return 0x01030001;  // Animation.Activity
    }

    private static int type(int type) {
        switch (type) {
            case LayoutParams.TYPE_APPLICATION_ABOVE_SUB_PANEL: return LayoutParams.TYPE_APPLICATION_SUB_PANEL;
            case LayoutParams.TYPE_DRAWN_APPLICATION: return LayoutParams.TYPE_APPLICATION;
            case LayoutParams.TYPE_APPLICATION_OVERLAY: return LayoutParams.TYPE_SYSTEM_ALERT;
            default: return type;
        }
    }

    // our mark in privateFlags (free in Android 10): this window get KitKat shadow behind status bar icons
    private static final int SHADOW_BAR = 0x40000000;

    // status bar switch of Config app (compat10.config: key "statusbar", 1 = always black). read once per process
    private static Boolean sClearBar;

    private static synchronized boolean clearBar() {
        if (sClearBar == null) {
            final String pkg = android.app.ActivityThread.currentPackageName();
            if (pkg == null) return true;  // no app yet, ask again later
            sClearBar = KkVideo.wanted(pkg, "statusbar");
        }
        return sClearBar;
    }

    // KitKat has no status bar colour, bar is black or has soft shadow. shadow is for window that draw under the bar and
    // ask transparent one (or light black veil, same idea). bar with colour stay as before
    // return true when mark changed. DecorView.updateColorViews() call this
    public static boolean shadowBar(LayoutParams lp, int color, int systemUi) {
        final int alpha = color >>> 24;
        final boolean wanted = (lp.flags & LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS) != 0
                && (systemUi & android.view.View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN) != 0
                && (alpha == 0 || (alpha < 0x80 && (color & 0xffffff) == 0))
                && clearBar();
        if (wanted == ((lp.privateFlags & SHADOW_BAR) != 0)) return false;
        lp.privateFlags ^= SHADOW_BAR;
        return true;
    }

    // WindowManager.LayoutParams in KitKat (MTK) format. LayoutParams.writeToParcel() call this
    public static void writeLayoutParams(LayoutParams lp, CharSequence title, Parcel out, int flags) {
        out.writeInt(lp.width);
        out.writeInt(lp.height);
        out.writeInt(lp.x);
        out.writeInt(lp.y);
        out.writeInt(type(lp.type));
        // older app ask see-through bar by its own flag
        final boolean black = (lp.flags & LayoutParams.FLAG_TRANSLUCENT_STATUS) != 0 && !clearBar();
        // highest two flags are newer, KitKat use these bits for other thing
        out.writeInt((lp.flags & ~(LayoutParams.FLAG_LAYOUT_ATTACHED_IN_DECOR
                | LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS
                | (black ? LayoutParams.FLAG_TRANSLUCENT_STATUS : 0)))
                | ((lp.privateFlags & SHADOW_BAR) != 0 ? LayoutParams.FLAG_TRANSLUCENT_STATUS : 0));
        out.writeInt(lp.privateFlags & 0x47);
        out.writeInt(lp.softInputMode);
        out.writeInt(lp.gravity);
        out.writeFloat(lp.horizontalMargin);
        out.writeFloat(lp.verticalMargin);
        out.writeInt(lp.format);
        out.writeInt(animations(lp.windowAnimations));
        out.writeFloat(lp.alpha);
        out.writeFloat(lp.dimAmount);
        out.writeFloat(lp.screenBrightness);
        out.writeFloat(lp.buttonBrightness);
        out.writeInt(lp.rotationAnimation <= LayoutParams.ROTATION_ANIMATION_JUMPCUT ? lp.rotationAnimation : 0);
        out.writeStrongBinder(lp.token != null ? map(lp.token) : null);
        out.writeString(lp.packageName);
        TextUtils.writeToParcel(title, out, flags);
        out.writeInt(lp.screenOrientation);
        out.writeInt(lp.systemUiVisibility & ~0x2010 & 0x1fff);
        out.writeInt(lp.subtreeSystemUiVisibility & ~0x2010 & 0x1fff);
        out.writeInt(lp.hasSystemUiListeners ? 1 : 0);
        out.writeInt(lp.inputFeatures & 7);
        out.writeLong(lp.userActivityTimeout);
        out.writeInt(0);  // MTK flagsEx
    }
}
