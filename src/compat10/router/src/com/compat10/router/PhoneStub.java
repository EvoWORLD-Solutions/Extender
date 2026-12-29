package com.compat10.router;

import android.util.Log;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.io.IOException;
import java.lang.reflect.Field;

import dalvik.system.DexClassLoader;

// load our VoLTE code (src/compat10/phone) into KitKat phone app from a file. Xposed read module only at boot. this way
// new version need no reboot, only start phone app again
//
// off switch: no file "slot" (0 or 1, where SIM is) = do nothing. phone/volte_ui.sh write and remove it
final class PhoneStub {
    static final String PACKAGE = "com.android.phone";
    private static final File FOLDER = new File("/data/compat10/volte");

    static void load(ClassLoader loader) throws Exception {
        final File slot = new File(FOLDER, "slot"), code = new File(FOLDER, "phone.apk");
        if (!slot.exists()) return;
        // it run with phone app rights. only root can have written it
        for (File f : new File[] {FOLDER, slot, code}) checkOwner(f);
        final BufferedReader in = new BufferedReader(new FileReader(slot));
        final int number;
        try {
            number = Integer.parseInt(in.readLine().trim());
        } finally {
            in.close();
        }
        final File optimized = new File("/data/data/" + PACKAGE + "/app_compat10");
        if (!optimized.isDirectory() && !optimized.mkdir()) throw new IOException("no folder " + optimized);
        new DexClassLoader(code.getPath(), optimized.getPath(), null, PhoneStub.class.getClassLoader())
                .loadClass("com.compat10.phone.Main").getMethod("start", ClassLoader.class, int.class).invoke(null, loader, number);
        Log.i(Router.TAG, "VoLTE code loaded into the phone app");
    }

    // KitKat has no public stat()
    private static void checkOwner(File f) throws Exception {
        final Object os = Class.forName("libcore.io.Libcore").getField("os").get(null);
        final Object stat = Class.forName("libcore.io.Os").getMethod("lstat", String.class).invoke(os, f.getPath());
        if (field(stat, "st_uid") != 0 || (field(stat, "st_mode") & 0022) != 0) throw new SecurityException(f + " is not root's alone");
    }

    private static int field(Object stat, String name) throws Exception {
        final Field f = stat.getClass().getField(name);
        return f.getInt(stat);
    }
}
