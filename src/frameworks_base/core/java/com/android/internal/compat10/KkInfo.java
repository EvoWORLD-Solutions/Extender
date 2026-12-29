package com.android.internal.compat10;

import android.content.pm.ApplicationInfo;
import android.content.res.ApkAssets;
import android.content.res.XmlResourceParser;
import android.os.Build;
import android.util.ArrayMap;
import android.util.Log;

import com.android.internal.util.ArrayUtils;

import org.xmlpull.v1.XmlPullParser;

import java.io.File;

/**
 * fix package data from KitKat before app code is loaded with it
 * @hide
 */
final class KkInfo {
    private static final String HTTP = "/system/framework/org.apache.http.legacy.jar";
    private static final boolean HTTP_EXISTS = new File(HTTP).exists();

    private static final ArrayMap<String, Manifest> sManifests = new ArrayMap<>();  // by APK path

    // what manifest say, but KitKat package manager does not know
    private static final class Manifest {
        String[] libraries = new String[0];  // files of <uses-library> lines that this tree has
        String factory;                      // android:appComponentFactory (Android 9). Instagram can not start without it
        int network;                         // android:networkSecurityConfig (Android 7)
        Boolean cleartext;                   // android:usesCleartextTraffic (Android 6)
        boolean noExtract;                   // android:extractNativeLibs="false" (Android 6): library is mapped from APK
    }

    private KkInfo() {}

    private static Manifest read(String apk) {
        if (apk == null || !apk.startsWith("/data/app/")) return new Manifest();
        synchronized (sManifests) {
            final Manifest known = sManifests.get(apk);
            if (known != null) return known;
        }
        final Manifest m = new Manifest();
        ApkAssets assets = null;
        try {
            assets = ApkAssets.loadFromPath(apk);
            try (XmlResourceParser xml = assets.openXml("AndroidManifest.xml")) {
                for (int type; (type = xml.next()) != XmlPullParser.END_DOCUMENT; ) {
                    if (type != XmlPullParser.START_TAG) continue;
                    if ("application".equals(xml.getName())) {
                        for (int i = 0; i < xml.getAttributeCount(); i++) {
                            switch (xml.getAttributeNameResource(i)) {
                                case android.R.attr.appComponentFactory:
                                    m.factory = xml.getAttributeValue(i);
                                    break;
                                case android.R.attr.networkSecurityConfig:
                                    m.network = xml.getAttributeResourceValue(i, 0);
                                    break;
                                case android.R.attr.usesCleartextTraffic:
                                    m.cleartext = xml.getAttributeBooleanValue(i, true);
                                    break;
                                case android.R.attr.extractNativeLibs:
                                    m.noExtract = !xml.getAttributeBooleanValue(i, true);
                                    break;
                            }
                        }
                        continue;
                    }
                    if (!"uses-library".equals(xml.getName())) continue;
                    final String name = xml.getAttributeValue("http://schemas.android.com/apk/res/android", "name");
                    if (name == null || name.indexOf('/') >= 0) continue;
                    final String file = "/system/framework/" + name + ".jar";
                    if (new File("/system/etc/permissions/" + name + ".xml").exists() && new File(file).exists()) {
                        m.libraries = ArrayUtils.appendElement(String.class, m.libraries, file);
                    } else {
                        Log.i("compat10", apk + " asks for library " + name + ", not here");
                    }
                }
            }
        } catch (Exception e) {
            Log.w("compat10", "manifest of " + apk, e);
        } finally {
            try {
                if (assets != null) assets.close();
            } catch (Throwable t) {
                Log.w("compat10", "closing " + apk, t);
            }
        }
        synchronized (sManifests) {
            sManifests.put(apk, m);
        }
        return m;
    }

    private static boolean hasLibraries(String dir) {
        final String[] names = dir != null ? new File(dir).list() : null;
        if (names == null) return false;
        for (String n : names) {
            if (n.endsWith(".so")) return true;
        }
        return false;
    }

    static void prepare(ApplicationInfo info) {
        if (info == null) return;
        String[] libs = info.sharedLibraryFiles;
        if (libs != null) {
            // KitKat path, keep what exist in this tree
            for (String lib : libs) {
                if (!new File(lib).exists()) libs = ArrayUtils.removeElement(String.class, libs, lib);
            }
        }
        // for app of older version it is part of framework, since Android 9 separate library
        if (info.targetSdkVersion < Build.VERSION_CODES.P && HTTP_EXISTS
                && !ArrayUtils.contains(libs, HTTP)) {
            libs = ArrayUtils.appendElement(String.class, libs, HTTP);
        }
        final Manifest m = read(info.sourceDir);
        for (String file : m.libraries) {
            if (!ArrayUtils.contains(libs, file)) libs = ArrayUtils.appendElement(String.class, libs, file);
        }
        info.sharedLibraryFiles = libs;
        if (m.factory != null && !m.factory.isEmpty()) {
            info.appComponentFactory = m.factory.charAt(0) == '.' ? info.packageName + m.factory
                    : m.factory.indexOf('.') < 0 ? info.packageName + '.' + m.factory : m.factory;
        }
        if (m.network != 0) info.networkSecurityConfigRes = m.network;
        // same as PackageParser: unencrypted connection is ok if app does not say no. from target SDK 28 only if app say yes
        if (m.cleartext != null ? m.cleartext : info.targetSdkVersion < Build.VERSION_CODES.P) {
            info.flags |= ApplicationInfo.FLAG_USES_CLEARTEXT_TRAFFIC;
        } else {
            info.flags &= ~ApplicationInfo.FLAG_USES_CLEARTEXT_TRAFFIC;
        }
        // FLAG_EXTRACT_NATIVE_LIBS same as manifest, like Android 10. KitKat always unpack. for this app router empty the
        // folder (ApkLibs), then linker take it from "base.apk!/lib/armeabi-v7a". until then library is unpacked
        // and we say so to app (if app look in APK, unaligned or compressed one can be refused)
        if (m.noExtract && !hasLibraries(info.nativeLibraryDir)) {
            info.flags &= ~ApplicationInfo.FLAG_EXTRACT_NATIVE_LIBS;
        } else {
            info.flags |= ApplicationInfo.FLAG_EXTRACT_NATIVE_LIBS;
        }
        // KitKat name theme package that Android 10 can not load
        info.resourceDirs = null;
    }
}
