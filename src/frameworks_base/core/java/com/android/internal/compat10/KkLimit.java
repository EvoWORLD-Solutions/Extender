package com.android.internal.compat10;

import android.os.RemoteException;
import android.os.SystemClock;
import android.util.ArrayMap;
import android.util.Log;

import com.android.internal.os.BackgroundThread;

/**
 * slow down fast update of same notification. app send dozens per second (upload progress). Android 10 system drop most
 * of them, but here each one is drawn in app itself, often on main thread. so first goes out now, later
 * ones max every 200 ms from other thread, last one always
 * @hide
 */
final class KkLimit {
    interface Send { void run() throws RemoteException; }

    private static final long GAP = 200;
    private final ArrayMap<Object, Long> mLast = new ArrayMap<>();
    private final ArrayMap<Object, Send> mWaiting = new ArrayMap<>();

    // send inside lock to keep the order. nothing old can come after drop()
    synchronized void send(Object key, Send send) throws RemoteException {
        final long now = SystemClock.uptimeMillis();
        final Long last = mLast.get(key);
        if (last != null && now - last < GAP) {
            if (mWaiting.put(key, send) == null) {
                BackgroundThread.getHandler().postDelayed(() -> flush(key), GAP - (now - last));
            }
            return;
        }
        mWaiting.remove(key);
        if (mLast.size() > 100) mLast.clear();
        mLast.put(key, now);
        send.run();
    }

    synchronized void flush(Object key) {
        final Send send = mWaiting.remove(key);
        if (send == null) return;
        mLast.put(key, SystemClock.uptimeMillis());
        try {
            send.run();
        } catch (RemoteException | RuntimeException e) {
            Log.w(KkServices.TAG, "notification update", e);
        }
    }

    synchronized void drop(Object key) {
        mWaiting.remove(key);
        mLast.remove(key);
    }

    synchronized void clear() {
        mWaiting.clear();
        mLast.clear();
    }
}
