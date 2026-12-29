package com.android.internal.compat10;

import dalvik.system.PathClassLoader;

import java.io.File;

/**
 * class loader for code of KitKat Google service inside Android 10 app (GmsCore provider installer, dynamite module)
 * their build is for Android 4.4 and 5. to load native library it add folder to
 * classLoader.pathList.nativeLibraryDirectories and cast it to array (Android 5 layout, Android 6 made it a List)
 * with Android 10 loader this is ClassCastException, provider installer fail and Gmail can not reach Google
 * field is searched from most derived class first, so it find our array below, and findLibrary look there too
 * both fields are on hidden API grey list (patch_zygote.py), else search skip them
 * @hide
 */
public final class KkGmsLoader extends PathClassLoader {
    // only shape is important: field name and array type of its member
    public static final class Folders {
        File[] nativeLibraryDirectories = new File[0];
    }

    private final Folders pathList = new Folders();

    private KkGmsLoader(String dexPath, String librarySearchPath, ClassLoader parent, ClassLoader[] shared) {
        super(dexPath, librarySearchPath, parent, shared);
    }

    // KitKat install Google service as /data/app/com.google.android.gms-<n>.apk (or /system/priv-app before update)
    public static boolean wanted(String dexPath) {
        if (dexPath == null) return false;
        // path can have library from <uses-library> too (KkInfo.asked)
        for (String p : dexPath.split(File.pathSeparator)) {
            final String n = new File(p).getName();
            if (n.startsWith("com.google.android.gms-") && n.endsWith(".apk") || p.equals("/system/priv-app/GmsCore.apk")) return true;
        }
        return false;
    }

    public static ClassLoader create(String dexPath, String librarySearchPath, ClassLoader parent, ClassLoader[] shared) {
        return new KkGmsLoader(dexPath, librarySearchPath, parent, shared);
    }

    @Override
    public String findLibrary(String name) {
        final String found = super.findLibrary(name);
        if (found != null) return found;
        final String file = System.mapLibraryName(name);
        final File[] folders = pathList.nativeLibraryDirectories;
        if (folders != null) {
            for (File d : folders) {
                final File f = new File(d, file);
                if (f.isFile() && f.canRead()) return f.getPath();
            }
        }
        return null;
    }
}
