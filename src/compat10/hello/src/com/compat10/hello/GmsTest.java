package com.compat10.hello;

import android.content.Context;
import android.util.Log;

// am start -n com.compat10.hello/.MainActivity -e gms 1: provider installer of Google service, called same as Gmail client library. whole error to log
final class GmsTest {
    private static final String T = "compat10hello";

    static void start(final Context app) {
        new Thread(() -> {
            try {
                final Context g = app.createPackageContext("com.google.android.gms",
                        Context.CONTEXT_INCLUDE_CODE | Context.CONTEXT_IGNORE_SECURITY);
                Log.i(T, "gms: context " + g.getPackageCodePath() + " libs " + g.getApplicationInfo().nativeLibraryDir);
                g.getClassLoader().loadClass("com.google.android.gms.common.security.ProviderInstallerImpl")
                        .getMethod("insertProvider", Context.class).invoke(null, g);
                Log.i(T, "gms: insertProvider OK, first provider " + java.security.Security.getProviders()[0].getName());
            } catch (Throwable t) {
                for (Throwable c = t; c != null; c = c.getCause()) {
                    Log.i(T, "gms: cause " + c);
                    final StackTraceElement[] s = c.getStackTrace();
                    for (int i = 0; i < Math.min(14, s.length); i++) Log.i(T, "gms:     at " + s[i]);
                }
            }
        }).start();
    }
}
