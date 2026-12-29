package com.compat10.hello;

import android.app.Service;
import android.content.Intent;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.Message;
import android.os.Messenger;
import android.os.Process;
import android.os.RemoteException;
import android.util.Log;

// run in second process of app
public class RemoteService extends Service {
    private final Messenger mMessenger = new Messenger(new Handler(Looper.getMainLooper(), m -> {
        final Message answer = Message.obtain(null, m.what, Process.myPid(), Build.VERSION.SDK_INT);
        try {
            m.replyTo.send(answer);
        } catch (RemoteException e) {
            Log.w(App.TAG, "service: the app is gone", e);
        }
        return true;
    }));

    @Override public IBinder onBind(Intent intent) {
        return mMessenger.getBinder();
    }
}
