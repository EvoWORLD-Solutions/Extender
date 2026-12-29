package com.compat10.router;

import android.content.Context;
import android.content.pm.PackageManager;
import android.util.Log;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.io.FileWriter;
import java.io.IOException;
import java.util.HashMap;
import java.util.Map;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedHelpers;

// in system_server: which Android user chose for app. file /data/system/compat10_choices.txt, each line "package art" or
// "package dalvik". installer screen tell it by a question to package manager that no real app
// ask: getInstallerPackageName("compat10:art:package")
final class Choices {
    private static final String TAG = "compat10router";
    private static final File FILE = new File("/data/system/compat10_choices.txt");
    static final String PREFIX = "compat10:", ART = "art", DALVIK = "dalvik", DONE = "compat10:ok";

    private static Map<String, Boolean> sArt;

    private Choices() {}

    static void hook(ClassLoader loader) {
        XposedHelpers.findAndHookMethod(XposedHelpers.findClass("com.android.server.pm.PackageManagerService", loader),
                "getInstallerPackageName", String.class, new XC_MethodHook() {
                    @Override protected void beforeHookedMethod(MethodHookParam param) {
                        final String question = (String) param.args[0];
                        if (question == null || !question.startsWith(PREFIX)) return;
                        param.setResult(null);
                        try {
                            final Context context = (Context) XposedHelpers.getObjectField(param.thisObject, "mContext");
                            if (context.checkCallingPermission(android.Manifest.permission.INSTALL_PACKAGES)
                                    != PackageManager.PERMISSION_GRANTED) return;
                            final String[] parts = question.split(":");
                            if (parts.length != 3 || !parts[2].matches("[A-Za-z0-9_.]+")) return;
                            set(parts[2], ART.equals(parts[1]));
                            param.setResult(DONE);
                            Log.i(TAG, parts[2] + " was given to " + parts[1]);
                        } catch (Throwable t) {
                            Log.e(TAG, "choice not kept", t);
                        }
                    }
                });
    }

    // true = Android 10, false = KitKat, null = never asked
    static synchronized Boolean get(String name) {
        load();
        return sArt.get(name);
    }

    private static synchronized void set(String name, boolean art) throws IOException {
        load();
        final Map<String, Boolean> next = new HashMap<String, Boolean>(sArt);
        next.put(name, art);
        final File tmp = new File(FILE.getPath() + ".new");
        final FileWriter out = new FileWriter(tmp);
        try {
            for (Map.Entry<String, Boolean> e : next.entrySet()) {
                out.write(e.getKey() + ' ' + (e.getValue() ? ART : DALVIK) + '\n');
            }
        } finally {
            out.close();
        }
        if (!tmp.renameTo(FILE)) throw new IOException("cannot replace " + FILE);
        sArt = next;
    }

    private static void load() {
        if (sArt != null) return;
        sArt = new HashMap<String, Boolean>();
        if (!FILE.exists()) return;
        try {
            final BufferedReader in = new BufferedReader(new FileReader(FILE));
            try {
                for (String s; (s = in.readLine()) != null; ) {
                    final String[] parts = s.trim().split(" ");
                    if (parts.length == 2) sArt.put(parts[0], ART.equals(parts[1]));
                }
            } finally {
                in.close();
            }
        } catch (IOException e) {
            Log.e(TAG, "cannot read " + FILE, e);
        }
    }
}
