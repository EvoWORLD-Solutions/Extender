package com.android.internal.compat10;

import android.os.Binder;
import android.os.IBinder;
import android.os.Parcel;
import android.os.RemoteException;

// is this object of other app on Android 10? Binder.onTransact() answer the question there, KitKat one does not
public final class KkBinders {
    public static final int WHICH = 0x00c10a10;

    public static boolean isAndroid10(IBinder b) {
        if (b instanceof Binder) return true;
        final Parcel data = Parcel.obtain(), reply = Parcel.obtain();
        try {
            return b.transact(WHICH, data, reply, 0) && reply.readInt() == WHICH;
        } catch (RemoteException | RuntimeException e) {
            return false;
        } finally {
            data.recycle();
            reply.recycle();
        }
    }
}
