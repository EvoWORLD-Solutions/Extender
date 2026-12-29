package com.android.internal.compat10;

import android.content.pm.ApplicationInfo;
import android.content.pm.PackageParser;
import android.util.ArrayMap;
import android.util.Log;

import java.io.File;
import java.util.Arrays;

// split APK of app bundle. KitKat know only base APK. other parts are in /data/app/<package>.splits (router Splits put them there
// after bundle install of Config app, signer is checked there). every ApplicationInfo from KitKat get them
// here (patch_wire.py), same as Android 10 package manager: name from manifest of part, sorted by name
public final class KkSplits {
    private static final String TAG = "compat10";

    private static final class Entry {
        long modified;
        String[] names, paths;
    }

    private static final ArrayMap<String, Entry> sCache = new ArrayMap<>();

    private KkSplits() {}

    public static void fill(ApplicationInfo info) {
        if (info.packageName == null || info.sourceDir == null || !info.sourceDir.startsWith("/data/app/")) return;
        final File dir = new File("/data/app", info.packageName + ".splits");
        final long modified = dir.lastModified();  // 0 = there is none
        if (modified == 0) return;
        Entry e;
        synchronized (sCache) {
            e = sCache.get(info.packageName);
        }
        if (e == null || e.modified != modified) {
            e = read(info.packageName, dir, modified);
            synchronized (sCache) {
                sCache.put(info.packageName, e);
            }
        }
        if (e.names.length == 0) return;
        info.splitNames = e.names.clone();
        info.splitSourceDirs = e.paths.clone();
        info.splitPublicSourceDirs = e.paths.clone();
    }

    private static Entry read(String pkg, File dir, long modified) {
        final Entry e = new Entry();
        e.modified = modified;
        final File[] files = dir.listFiles((d, name) -> name.endsWith(".apk"));
        final ArrayMap<String, String> found = new ArrayMap<>();
        if (files != null) {
            for (File f : files) {
                try {
                    final PackageParser.ApkLite apk = PackageParser.parseApkLite(f, 0);
                    if (pkg.equals(apk.packageName) && apk.splitName != null) found.put(apk.splitName, f.getPath());
                    else Log.w(TAG, f + " is not a split of " + pkg);
                } catch (Exception ex) {
                    Log.w(TAG, "split " + f + " unreadable", ex);
                }
            }
        }
        e.names = found.keySet().toArray(new String[0]);
        Arrays.sort(e.names);
        e.paths = new String[e.names.length];
        for (int i = 0; i < e.names.length; i++) e.paths[i] = found.get(e.names[i]);
        return e;
    }
}
