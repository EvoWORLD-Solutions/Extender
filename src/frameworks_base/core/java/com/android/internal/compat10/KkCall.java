package com.android.internal.compat10;

import android.os.IBinder;
import android.os.Parcel;
import android.os.Parcelable;
import android.os.RemoteException;

import java.util.ArrayList;
import java.util.List;

/**
 * one binder call to KitKat service, in KitKat format. use: try (KkCall c = new KkCall(remote, name, code)) { ... }
 * @hide
 */
public final class KkCall implements AutoCloseable {
    private final IBinder mRemote;
    private final int mCode;
    public final Parcel data = Parcel.obtain();
    public final Parcel reply = Parcel.obtain();

    public KkCall(IBinder remote, String descriptor, int code) {
        mRemote = remote;
        mCode = code;
        data.writeInterfaceToken(descriptor);
    }

    public KkCall i(int v) { data.writeInt(v); return this; }
    public KkCall b(boolean v) { data.writeInt(v ? 1 : 0); return this; }
    public KkCall s(String v) { data.writeString(v); return this; }
    public KkCall binder(IBinder v) { data.writeStrongBinder(v); return this; }

    // 1 and value, or 0 for null
    public KkCall opt(Parcelable v) {
        if (v == null) {
            data.writeInt(0);
        } else {
            data.writeInt(1);
            v.writeToParcel(data, 0);
        }
        return this;
    }

    // only value, never null
    public KkCall raw(Parcelable v) { v.writeToParcel(data, 0); return this; }

    // two-way call. throw exception that KitKat returned
    public KkCall send() throws RemoteException {
        mRemote.transact(mCode, data, reply, 0);
        reply.readException();
        return this;
    }

    public void sendOneway() throws RemoteException {
        mRemote.transact(mCode, data, null, IBinder.FLAG_ONEWAY);
    }

    public int sendInt() throws RemoteException { return send().reply.readInt(); }
    public boolean sendBool() throws RemoteException { return sendInt() != 0; }
    public String sendString() throws RemoteException { return send().reply.readString(); }

    // read 1 and value, or 0 for null
    public <T> T readOpt(Parcelable.Creator<T> creator) {
        return reply.readInt() != 0 ? creator.createFromParcel(reply) : null;
    }

    public <T> T sendOpt(Parcelable.Creator<T> creator) throws RemoteException { return send().readOpt(creator); }

    public <T> List<T> sendList(Parcelable.Creator<T> creator) throws RemoteException {
        final ArrayList<T> list = send().reply.createTypedArrayList(creator);
        return list != null ? list : new ArrayList<T>();
    }

    @Override
    public void close() {
        data.recycle();
        reply.recycle();
    }
}
