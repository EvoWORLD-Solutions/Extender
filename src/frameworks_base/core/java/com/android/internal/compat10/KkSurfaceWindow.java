package com.android.internal.compat10;

import android.graphics.Rect;
import android.os.RemoteException;
import android.util.Log;
import android.util.MergedConfiguration;
import android.view.DisplayCutout;
import android.view.Gravity;
import android.view.IWindowSession;
import android.view.InsetsState;
import android.view.SurfaceControl;
import android.view.SurfaceView;
import android.view.View;
import android.view.WindowManager.LayoutParams;
import android.view.WindowManagerGlobal;

import com.android.internal.view.BaseIWindow;

import java.lang.ref.WeakReference;

/**
 * window behind SurfaceView. on KitKat app can not create layer. so same as KitKat SurfaceView, window
 * manager make one: window attached to activity window, below or above it
 * @hide
 */
public final class KkSurfaceWindow extends BaseIWindow {
    private final WeakReference<SurfaceView> mView;
    private final IWindowSession mSession;
    private final LayoutParams mLayout = new LayoutParams();
    private final Rect mUnused = new Rect();
    private final InsetsState mInsets = new InsetsState();

    // sublayer: same as Android 10 SurfaceView, negative = below activity window
    public KkSurfaceWindow(SurfaceView view, int sublayer, boolean secure, boolean visible, int format, Rect place)
            throws RemoteException {
        mView = new WeakReference<>(view);
        mSession = WindowManagerGlobal.getWindowSession();
        setSession(mSession);
        mLayout.token = view.getWindowToken();
        mLayout.setTitle("SurfaceView");
        mLayout.type = sublayer >= 0 ? LayoutParams.TYPE_APPLICATION_PANEL
                : sublayer == -1 ? LayoutParams.TYPE_APPLICATION_MEDIA_OVERLAY : LayoutParams.TYPE_APPLICATION_MEDIA;
        mLayout.gravity = Gravity.START | Gravity.TOP;
        mLayout.flags = LayoutParams.FLAG_NOT_TOUCHABLE | LayoutParams.FLAG_NOT_FOCUSABLE
                | LayoutParams.FLAG_LAYOUT_NO_LIMITS | LayoutParams.FLAG_SCALED;
        if (sublayer >= 0) mLayout.flags |= LayoutParams.FLAG_ALT_FOCUSABLE_IM;
        if (secure) mLayout.flags |= LayoutParams.FLAG_SECURE;
        mLayout.privateFlags |= LayoutParams.PRIVATE_FLAG_NO_MOVE_ANIMATION;
        place(format, place);
        final int result = mSession.addToDisplayWithoutInputChannel(this, mSeq, mLayout,
                visible ? View.VISIBLE : View.GONE, view.getDisplay().getDisplayId(), mUnused, mUnused, mInsets);
        if (result < 0) throw new IllegalStateException("KitKat refused the window: " + result);
    }

    private void place(int format, Rect place) {
        mLayout.format = format;
        mLayout.x = place.left;
        mLayout.y = place.top;
        mLayout.width = place.width();
        mLayout.height = place.height();
    }

    // place: in activity window. width, height: of buffers, KitKat scale them. return WindowManagerGlobal.RELAYOUT_RES_*
    public int relayout(Rect place, int width, int height, int format, boolean visible, SurfaceControl out)
            throws RemoteException {
        place(format, place);
        return mSession.relayout(this, mSeq, mLayout, width, height, visible ? View.VISIBLE : View.GONE,
                WindowManagerGlobal.RELAYOUT_DEFER_SURFACE_DESTROY, -1, new Rect(), mUnused, mUnused, mUnused, mUnused,
                mUnused, mUnused, new DisplayCutout.ParcelableWrapper(), new MergedConfiguration(), out, mInsets);
    }

    // KitKat show the window only after this
    public void finishDrawing() {
        try {
            mSession.finishDrawing(this);
        } catch (RemoteException e) {
            throw e.rethrowFromSystemServer();
        }
    }

    // app was told, old surface can go now
    public void performDeferredDestroy() throws RemoteException { KkWindowSession.performDeferredDestroy(this); }

    public void remove() {
        try {
            mSession.remove(this);
        } catch (RemoteException e) {
            throw e.rethrowFromSystemServer();
        }
    }

    private void update(boolean report) {
        final SurfaceView view = mView.get();
        if (view == null) return;
        // do not use view handler here, it is gone when view is detached
        android.os.Handler.getMain().post(() -> {
            try {
                view.updateKitKatSurface(this, report);
            } catch (RuntimeException e) {
                Log.e(KkServices.TAG, "SurfaceView update failed", e);
            }
        });
    }

    @Override public void resized(Rect frame, Rect overscan, Rect content, Rect visible, Rect stable, Rect outsets,
            boolean reportDraw, MergedConfiguration config, Rect backDrop, boolean forceLayout,
            boolean alwaysConsumeSystemBars, int displayId, DisplayCutout.ParcelableWrapper cutout) {
        if (reportDraw) update(true);
    }

    @Override public void dispatchGetNewSurface() { update(false); }
}
