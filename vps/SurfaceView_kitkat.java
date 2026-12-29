    // compat10: on KitKat window manager give the surface (see KkSurfaceWindow)
    private com.android.internal.compat10.KkSurfaceWindow mKitKatWindow;

    /** KkSurfaceWindow call this when KitKat want new surface or new drawing. @hide */
    public void updateKitKatSurface(com.android.internal.compat10.KkSurfaceWindow from, boolean report) {
        if (from == mKitKatWindow && from != null) updateKitKatSurface(true, report);
    }

    private void updateKitKatSurface(boolean force, boolean report) {
        final ViewRootImpl viewRoot = getViewRootImpl();
        if (!mHaveFrame || viewRoot == null) return;
        if (mKitKatWindow == null
                && (!mRequestedVisible || viewRoot.mSurface == null || !viewRoot.mSurface.isValid())) {
            return;
        }
        mTranslator = viewRoot.mTranslator;
        if (mTranslator != null) mSurface.setCompatibilityTranslator(mTranslator);

        final int myWidth = mRequestedWidth > 0 ? mRequestedWidth : getWidth();
        final int myHeight = mRequestedHeight > 0 ? mRequestedHeight : getHeight();
        getLocationInWindow(mLocation);
        final Rect place = new Rect(mLocation[0], mLocation[1], mLocation[0] + getWidth(), mLocation[1] + getHeight());
        if (mTranslator != null) mTranslator.translateRectInAppWindowToScreen(place);

        final boolean creating = mKitKatWindow == null;
        final boolean formatChanged = mFormat != mRequestedFormat;
        final boolean sizeChanged = mSurfaceWidth != myWidth || mSurfaceHeight != myHeight;
        final boolean visibleChanged = mVisible != mRequestedVisible;
        if (!force && !creating && !formatChanged && !sizeChanged && !visibleChanged && place.equals(mScreenRect)) return;

        final boolean visible = mVisible = mRequestedVisible;
        mWindowSpaceLeft = mLocation[0];
        mWindowSpaceTop = mLocation[1];
        mSurfaceWidth = myWidth;
        mSurfaceHeight = myHeight;
        mFormat = mRequestedFormat;
        mLastWindowVisibility = mWindowVisibility;
        mScreenRect.set(place);

        final SurfaceControl control = new SurfaceControl();
        final int result;
        final boolean realSizeChanged;
        try {
            mSurfaceLock.lock();
            try {
                mDrawingStopped = !visible;
                if (creating) {
                    mKitKatWindow = new com.android.internal.compat10.KkSurfaceWindow(this, mSubLayer,
                            (mSurfaceFlags & SurfaceControl.SECURE) != 0, visible, mFormat, place);
                }
                result = mKitKatWindow.relayout(place, myWidth, myHeight, mFormat, visible, control);
                mSurfaceFrame.set(0, 0, myWidth, myHeight);
                if (mTranslator != null) {
                    final float scale = mTranslator.applicationInvertedScale;
                    mSurfaceFrame.right = (int) (myWidth * scale + 0.5f);
                    mSurfaceFrame.bottom = (int) (myHeight * scale + 0.5f);
                }
                realSizeChanged = mLastSurfaceWidth != mSurfaceFrame.right
                        || mLastSurfaceHeight != mSurfaceFrame.bottom;
                mLastSurfaceWidth = mSurfaceFrame.right;
                mLastSurfaceHeight = mSurfaceFrame.bottom;
            } finally {
                mSurfaceLock.unlock();
            }
        } catch (Exception ex) {
            Log.e(TAG, "Exception configuring surface", ex);
            return;
        }

        final boolean surfaceChanged = (result & WindowManagerGlobal.RELAYOUT_RES_SURFACE_CHANGED) != 0;
        boolean redrawNeeded = creating || report || sizeChanged || surfaceChanged
                || (result & WindowManagerGlobal.RELAYOUT_RES_FIRST_TIME) != 0 || (visible && !mDrawFinished);
        boolean reporting = false;
        final com.android.internal.compat10.KkSurfaceWindow window = mKitKatWindow;
        try {
            if (mSurfaceCreated && (surfaceChanged || (!visible && visibleChanged))) {
                mSurfaceCreated = false;
                if (mSurface.isValid()) {
                    for (SurfaceHolder.Callback c : getSurfaceCallbacks()) c.surfaceDestroyed(mSurfaceHolder);
                }
            }
            if (!visible || !control.isValid()) {
                mSurface.release();
            } else {
                mSurface.copyFrom(control);
                if (sizeChanged && getContext().getApplicationInfo().targetSdkVersion < Build.VERSION_CODES.O) {
                    mSurface.createFrom(control);
                }
            }
            if (visible && mSurface.isValid()) {
                final SurfaceHolder.Callback[] callbacks = getSurfaceCallbacks();
                final boolean created = !mSurfaceCreated;
                if (created) {
                    mSurfaceCreated = true;
                    mIsCreating = true;
                    for (SurfaceHolder.Callback c : callbacks) c.surfaceCreated(mSurfaceHolder);
                }
                if (created || formatChanged || sizeChanged || visibleChanged || realSizeChanged) {
                    for (SurfaceHolder.Callback c : callbacks) {
                        c.surfaceChanged(mSurfaceHolder, mFormat, myWidth, myHeight);
                    }
                }
                if (redrawNeeded && mKitKatWindow == window) {
                    reporting = true;
                    mPendingReportDraws++;
                    viewRoot.drawPending();
                    new SurfaceCallbackHelper(() -> {
                        window.finishDrawing();
                        onDrawFinished();
                    }).dispatchSurfaceRedrawNeededAsync(mSurfaceHolder, callbacks);
                }
            }
        } finally {
            mIsCreating = false;
            control.release();
            if (mKitKatWindow == window) {
                try {
                    if (redrawNeeded && !reporting) window.finishDrawing();
                    window.performDeferredDestroy();
                } catch (android.os.RemoteException ex) {
                    throw ex.rethrowFromSystemServer();
                }
            }
        }
    }

