package com.android.internal.compat10;

import android.graphics.Rect;
import android.os.Binder;
import android.os.Bundle;
import android.os.IBinder;
import android.os.Parcel;
import android.os.RemoteException;
import android.view.InputChannel;
import android.view.inputmethod.CompletionInfo;
import android.view.inputmethod.ExtractedText;

import com.android.internal.view.IInputContext;
import com.android.internal.view.IInputMethodClient;
import com.android.internal.view.IInputMethodSession;
import com.android.internal.view.InputBindResult;

/**
 * app side of KitKat keyboard: called by keyboard service (Client) and by keyboard itself (Context), and
 * keyboard as app see it (Session). only some numbers differ, data is KitKat format already (patch_wire.py)
 * @hide
 */
final class KkInput {
    private KkInput() {}

    // one for whole process. KitKat check focus with client that window session was opened with
    static final Client CLIENT = new Client();

    static final class Client extends Binder {
        static final String DESCRIPTOR = "com.android.internal.view.IInputMethodClient";
        private volatile IInputMethodClient mApp;

        private Client() { attachInterface(null, DESCRIPTOR); }

        void set(IInputMethodClient app) { mApp = app; }

        @Override
        protected boolean onTransact(int code, Parcel d, Parcel reply, int flags) throws RemoteException {
            if (code > LAST_CALL_TRANSACTION) return super.onTransact(code, d, reply, flags);
            d.enforceInterface(DESCRIPTOR);
            final IInputMethodClient app = mApp;
            if (app == null) return true;
            switch (code) {
                case 1:  // setUsingInputMethod
                    break;
                case 2: {
                    final InputBindResult result = read(d);
                    if (result != null) app.onBindMethod(result);
                    break;
                }
                case 3:
                    app.onUnbindMethod(d.readInt(), 0 /* unspecified */);
                    break;
                case 4:
                    app.setActive(d.readInt() != 0, false);
                    break;
                default:
                    KkServices.missing("IInputMethodClient call " + code);
            }
            return true;
        }
    }

    // KitKat InputBindResult, or null
    static InputBindResult read(Parcel p) {
        if (p.readInt() == 0) return null;
        final IBinder method = p.readStrongBinder();
        final InputChannel channel = p.readInt() != 0 ? InputChannel.CREATOR.createFromParcel(p) : null;
        final String id = p.readString();
        final int sequence = p.readInt();
        if (method == null && id == null) return InputBindResult.NO_IME;
        return new InputBindResult(method != null ? InputBindResult.ResultCode.SUCCESS_WITH_IME_SESSION
                : InputBindResult.ResultCode.SUCCESS_WAITING_IME_SESSION,
                method != null ? new Session(method) : null, channel, id, sequence, null);
    }

    // text field, for keyboard
    static final class Context extends Binder {
        static final String DESCRIPTOR = "com.android.internal.view.IInputContext";
        private volatile IInputContext mApp;

        Context(IInputContext app) {
            mApp = app;
            attachInterface(null, DESCRIPTOR);
        }

        void set(IInputContext app) { mApp = app; }

        @Override
        protected boolean onTransact(int code, Parcel d, Parcel reply, int flags) throws RemoteException {
            if (code > LAST_CALL_TRANSACTION) return super.onTransact(code, d, reply, flags);
            final IInputContext app = mApp;
            if (app == null) return true;
            if (code == 16) {  // reportFullscreenMode: on Android 10 goes to client
                d.enforceInterface(DESCRIPTOR);
                final IInputMethodClient client = CLIENT.mApp;
                if (client != null) client.reportFullscreenMode(d.readInt() != 0);
                return true;
            }
            // Android 10 added deleteSurroundingTextInCodePoints as number 6. from 17 same again
            return app.asBinder().transact(code >= 6 && code <= 15 ? code + 1 : code, d, reply, flags);
        }
    }

    // KitKat keyboard, for app
    static final class Session extends IInputMethodSession.Default {
        private static final String DESCRIPTOR = "com.android.internal.view.IInputMethodSession";
        private final IBinder mRemote;

        Session(IBinder remote) { mRemote = Binder.allowBlocking(remote); }

        @Override public IBinder asBinder() { return mRemote; }

        private KkCall call(int code) { return new KkCall(mRemote, DESCRIPTOR, code); }

        @Override public void updateExtractedText(int token, ExtractedText text) throws RemoteException {
            try (KkCall c = call(2)) { c.i(token).opt(text).sendOneway(); }
        }

        @Override public void updateSelection(int oldStart, int oldEnd, int newStart, int newEnd, int candidatesStart,
                int candidatesEnd) throws RemoteException {
            try (KkCall c = call(3)) {
                c.i(oldStart).i(oldEnd).i(newStart).i(newEnd).i(candidatesStart).i(candidatesEnd).sendOneway();
            }
        }

        @Override public void viewClicked(boolean focusChanged) throws RemoteException {
            try (KkCall c = call(4)) { c.b(focusChanged).sendOneway(); }
        }

        @Override public void updateCursor(Rect cursor) throws RemoteException {
            try (KkCall c = call(5)) { c.opt(cursor).sendOneway(); }
        }

        @Override public void displayCompletions(CompletionInfo[] completions) throws RemoteException {
            try (KkCall c = call(6)) {
                c.data.writeTypedArray(completions, 0);
                c.sendOneway();
            }
        }

        @Override public void appPrivateCommand(String action, Bundle data) throws RemoteException {
            try (KkCall c = call(7)) { c.s(action).opt(data).sendOneway(); }
        }

        @Override public void toggleSoftInput(int showFlags, int hideFlags) throws RemoteException {
            try (KkCall c = call(8)) { c.i(showFlags).i(hideFlags).sendOneway(); }
        }

        @Override public void finishSession() throws RemoteException {
            try (KkCall c = call(9)) { c.sendOneway(); }
        }
    }
}
