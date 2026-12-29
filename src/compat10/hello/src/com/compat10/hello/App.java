package com.compat10.hello;

import android.app.Application;
import android.os.Build;
import android.os.Process;
import android.util.Log;

public class App extends Application {
    static final String TAG = "compat10hello";

    @Override public void onCreate() {
        super.onCreate();
        Log.i(TAG, "application started: SDK " + Build.VERSION.SDK_INT + ", pid " + Process.myPid() + ", uid " + Process.myUid()
                + ", VM " + System.getProperty("java.vm.version"));
    }
}
