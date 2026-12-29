package com.compat10.config;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

import java.io.File;

// after any install, base APK copy for KitKat installer is not needed any more (BundleActivity)
public class Cleaner extends BroadcastReceiver {
    @Override public void onReceive(Context context, Intent intent) {
        delete(BundleActivity.dir(context));
    }

    static void delete(File f) {
        final File[] children = f.listFiles();
        if (children != null) for (File c : children) delete(c);
        f.delete();
    }
}
