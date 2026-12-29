package com.android.internal.compat10;

import android.os.Binder;
import android.os.IBinder;
import android.os.RemoteException;
import android.os.ResultReceiver;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodInfo;
import android.view.inputmethod.InputMethodSubtype;

import com.android.internal.inputmethod.StartInputFlags;
import com.android.internal.inputmethod.StartInputReason;
import com.android.internal.view.IInputContext;
import com.android.internal.view.IInputMethodClient;
import com.android.internal.view.IInputMethodManager;
import com.android.internal.view.InputBindResult;

import java.util.ArrayList;
import java.util.List;

/**
 * Android 10 IInputMethodManager on KitKat one. phone's own keyboard type into Android 10 app
 * @hide
 */
final class KkInputMethodManager extends IInputMethodManager.Default {
    private static final String DESCRIPTOR = "com.android.internal.view.IInputMethodManager";

    // KitKat get this with window session, when there is no text field yet
    static final KkInput.Context DEFAULT_CONTEXT = new KkInput.Context(null);

    private final Binder mBinder = new Binder();
    private final IBinder mRemote;

    KkInputMethodManager(IBinder remote) { mRemote = remote; }

    @Override public IBinder asBinder() { return mBinder; }

    private KkCall call(int code) { return new KkCall(mRemote, DESCRIPTOR, code); }

    // KitKat window manager register client itself when window session is opened
    @Override public void addClient(IInputMethodClient client, IInputContext context, int displayId) {
        DEFAULT_CONTEXT.set(context);
        KkInput.CLIENT.set(client);
    }

    @Override public InputBindResult startInputOrWindowGainedFocus(int reason, IInputMethodClient client,
            IBinder window, int startFlags, int softInputMode, int windowFlags, EditorInfo attribute,
            IInputContext context, int missingMethods, int targetSdk) throws RemoteException {
        int flags = startFlags & 7;
        if ((startFlags & StartInputFlags.INITIAL_CONNECTION) != 0) flags |= 0x100;
        final IBinder kkContext = context != null ? new KkInput.Context(context) : null;
        final boolean focus = reason == StartInputReason.WINDOW_FOCUS_GAIN
                || reason == StartInputReason.WINDOW_FOCUS_GAIN_REPORT_ONLY;
        final InputBindResult result;
        try (KkCall c = call(focus ? 12 : 8)) {
            c.binder(KkInput.CLIENT);
            if (focus) {
                c.binder(KkWindow.map(window)).i(flags).i(softInputMode).i(windowFlags).opt(attribute).binder(kkContext);
            } else {
                c.binder(kkContext).opt(attribute).i(flags);
            }
            result = KkInput.read(c.send().reply);
        }
        if (result != null) return result;
        // KitKat say null for both: "only noted the focus" and "this window has no focus"
        return attribute != null ? InputBindResult.NOT_IME_TARGET_WINDOW : new InputBindResult(
                InputBindResult.ResultCode.SUCCESS_REPORT_WINDOW_FOCUS_ONLY, null, null, null, -1, null);
    }

    @Override public boolean showSoftInput(IInputMethodClient client, int flags, ResultReceiver receiver)
            throws RemoteException {
        try (KkCall c = call(10)) { return c.binder(KkInput.CLIENT).i(flags).opt(receiver).sendBool(); }
    }

    @Override public boolean hideSoftInput(IInputMethodClient client, int flags, ResultReceiver receiver)
            throws RemoteException {
        try (KkCall c = call(11)) { return c.binder(KkInput.CLIENT).i(flags).opt(receiver).sendBool(); }
    }

    @Override public void showInputMethodPickerFromClient(IInputMethodClient client, int mode) throws RemoteException {
        try (KkCall c = call(13)) { c.binder(KkInput.CLIENT).send(); }
    }

    @Override public void showInputMethodAndSubtypeEnablerFromClient(IInputMethodClient client, String id)
            throws RemoteException {
        try (KkCall c = call(14)) { c.binder(KkInput.CLIENT).s(id).send(); }
    }

    // which keyboards are there
    private List<InputMethodInfo> methods(int code) throws RemoteException {
        try (KkCall c = call(code)) {
            final List<InputMethodInfo> list = c.send().reply.createTypedArrayList(InputMethodInfo.CREATOR);
            return list != null ? list : new ArrayList<>();
        }
    }

    @Override public List<InputMethodInfo> getInputMethodList(int userId) throws RemoteException { return methods(1); }

    @Override public List<InputMethodInfo> getEnabledInputMethodList(int userId) throws RemoteException {
        return methods(2);
    }

    @Override public List<InputMethodSubtype> getEnabledInputMethodSubtypeList(String id, boolean implicit)
            throws RemoteException {
        try (KkCall c = call(3)) {
            final List<InputMethodSubtype> list =
                    c.s(id).b(implicit).send().reply.createTypedArrayList(InputMethodSubtype.CREATOR);
            return list != null ? list : new ArrayList<>();
        }
    }

    private InputMethodSubtype subtype(int code) throws RemoteException {
        try (KkCall c = call(code)) {
            return c.sendInt() != 0 ? InputMethodSubtype.CREATOR.createFromParcel(c.reply) : null;
        }
    }

    @Override public InputMethodSubtype getLastInputMethodSubtype() throws RemoteException { return subtype(4); }

    @Override public InputMethodSubtype getCurrentInputMethodSubtype() throws RemoteException { return subtype(23); }
}
