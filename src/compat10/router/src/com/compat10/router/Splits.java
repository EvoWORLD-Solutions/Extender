package com.compat10.router;

import android.content.pm.PackageManager;
import android.os.ParcelFileDescriptor;
import android.util.Log;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.FileReader;
import java.io.FileWriter;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.security.cert.Certificate;
import java.security.cert.X509Certificate;
import java.util.Arrays;
import java.util.Enumeration;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

// split APK (app bundle: .apkm, .apks, .xapk) for KitKat, it can install only single APK. KitKat install base as usual
// other parts are in /data/app/<package>.splits/, KitKat ignore it (not .apk file). Android 10 add them to
// ApplicationInfo (KkSplits, from manifest of files). Config app stage them (ConfigService STAGE) before it give
// base to KitKat installer. ok install with same version and signer make them live (commit)
// any other install of the package remove them, on Android 10 install replace every part too
final class Splits {
    private static final String TAG = "compat10router";
    private static final File APPS = new File("/data/app");
    private static final String LIBS = "lib/armeabi-v7a/";
    static final int OK = 0, BAD_SIGNATURE = -3, FAILED = -4;

    private Splits() {}

    static File live(String pkg) {
        return new File(APPS, pkg + ".splits");
    }

    private static File staged(String pkg) {
        return new File(APPS, pkg + ".splits.staged");
    }

    // STAGE: base first, then splits. all must have same signer. version code of base is kept for commit
    static synchronized int stage(String pkg, int versionCode, ParcelFileDescriptor[] files) {
        final File dir = staged(pkg);
        delete(dir);
        try {
            if (!dir.mkdir()) throw new IOException("cannot create " + dir);
            open(dir);
            byte[] signer = null;
            for (int i = 0; i < files.length; i++) {
                final File f = new File(dir, i == 0 ? "base.check" : "split" + i + ".apk");
                copy(files[i], f);
                final byte[] cert = signer(f);
                if (signer == null) signer = cert;
                else if (!Arrays.equals(signer, cert)) {
                    Log.e(TAG, pkg + ": part " + i + " has another signer");
                    delete(dir);
                    return BAD_SIGNATURE;
                }
            }
            new File(dir, "base.check").delete();  // only for signer check. KitKat install its own copy
            final FileWriter w = new FileWriter(new File(dir, "version"));
            try {
                w.write(versionCode + "\n" + hex(signer) + "\n");
            } finally {
                w.close();
            }
            Log.i(TAG, pkg + ": " + (files.length - 1) + " splits staged for version " + versionCode);
            return OK;
        } catch (SecurityException e) {
            Log.e(TAG, pkg + ": signature check failed", e);
            delete(dir);
            return BAD_SIGNATURE;
        } catch (Exception e) {
            Log.e(TAG, pkg + ": splits not staged", e);
            delete(dir);
            return FAILED;
        } finally {
            for (ParcelFileDescriptor f : files) {
                try {
                    f.close();
                } catch (Exception ignored) {
                }
            }
        }
    }

    // after KitKat installed pkg ok (PackageManagerService.installPackageLI)
    static synchronized void installed(String pkg, int versionCode, byte[] signer, String libDir) {
        final File staged = staged(pkg), live = live(pkg);
        boolean match = false;
        try {
            final BufferedReader r = new BufferedReader(new FileReader(new File(staged, "version")));
            try {
                match = Integer.parseInt(r.readLine().trim()) == versionCode && hex(signer).equals(r.readLine().trim());
            } finally {
                r.close();
            }
        } catch (Exception ignored) {
            // nothing staged
        }
        if (!match) {
            if (staged.exists()) Log.w(TAG, pkg + ": staged splits are for another version or signer, dropped");
            delete(staged);
            if (live.exists()) Log.i(TAG, pkg + ": installed without splits, old ones removed");
            delete(live);
            return;
        }
        new File(staged, "version").delete();
        delete(live);
        if (!staged.renameTo(live)) {
            Log.e(TAG, pkg + ": splits could not be moved in place");
            return;
        }
        Log.i(TAG, pkg + ": splits installed");
        if (libDir == null) return;
        try {
            Log.i(TAG, pkg + ": " + unpackLibraries(live, new File(libDir), false) + " native libraries unpacked to " + libDir);
        } catch (Exception e) {
            Log.e(TAG, pkg + ": native libraries not unpacked", e);
        }
    }

    // library of splits into app's library folder, same as Android 10 installer (KitKat do only base)
    // WhatsApp look there. no problem for app that load direct from APK (extractNativeLibs=false)
    // onlyMissing: file with right size stay
    static int unpackLibraries(File splits, File dir, boolean onlyMissing) throws IOException {
        int count = 0;
        final File[] apks = splits.listFiles();
        if (apks == null) return 0;
        for (File apk : apks) {
            if (!apk.getName().endsWith(".apk")) continue;
            final ZipFile zip = new ZipFile(apk);
            try {
                for (Enumeration<? extends ZipEntry> e = zip.entries(); e.hasMoreElements(); ) {
                    final ZipEntry entry = e.nextElement();
                    final String path = entry.getName();
                    if (!path.startsWith(LIBS) || !path.endsWith(".so")) continue;
                    final String name = path.substring(LIBS.length());
                    if (name.indexOf('/') >= 0) continue;
                    if (onlyMissing && new File(dir, name).length() == entry.getSize()) continue;
                    if (!dir.isDirectory()) {
                        if (!dir.mkdirs()) throw new IOException("cannot create " + dir);
                        open(dir);
                    }
                    final File part = new File(dir, name + ".part");
                    final InputStream in = zip.getInputStream(entry);
                    final FileOutputStream out = new FileOutputStream(part);
                    try {
                        final byte[] buffer = new byte[1 << 16];
                        for (int n; (n = in.read(buffer)) != -1; ) out.write(buffer, 0, n);
                        out.getFD().sync();
                    } finally {
                        out.close();
                        in.close();
                    }
                    open(part);
                    if (!part.renameTo(new File(dir, name))) throw new IOException("cannot rename " + part);
                    count++;
                }
            } finally {
                zip.close();
            }
        }
        return count;
    }

    // test on phone: CLASSPATH=router.apk app_process / com.compat10.router.Splits <splits folder> <output folder> [missing]
    public static void main(String[] args) throws Exception {
        System.out.println("UNPACKED " + unpackLibraries(new File(args[0]), new File(args[1]), args.length > 2));
    }

    // at boot, own thread: put back missing library (app from before router did this, lost file)
    static void repair(final PackageManager pm) {
        new Thread("compat10 libraries") {
            @Override public void run() {
                final String[] names = APPS.list();
                if (names == null) return;
                for (String n : names) {
                    if (!n.endsWith(".splits")) continue;
                    final String pkg = n.substring(0, n.length() - 7);
                    try {
                        synchronized (Splits.class) {  // not while install move them
                            final android.content.pm.ApplicationInfo info = pm.getApplicationInfo(pkg, 0);
                            final String dir = info.nativeLibraryDir;
                            if (dir == null || !dir.startsWith("/data/app-lib/")) continue;
                            // extractNativeLibs="false": folder stay empty, linker map them from APK (ApkLibs)
                            final File base = new File(info.sourceDir);
                            if (pkg.equals(ApkLibs.noExtract(base)) && ApkLibs.mappable(base, new File(APPS, n))) {
                                final int removed = ApkLibs.clear(new File(dir));
                                if (removed > 0) Log.i(TAG, pkg + ": libraries load from the APKs, " + removed + " unpacked copies removed");
                                continue;
                            }
                            final int count = unpackLibraries(new File(APPS, n), new File(dir), true);
                            if (count > 0) Log.i(TAG, pkg + ": " + count + " missing native libraries put back");
                        }
                    } catch (Exception e) {
                        Log.e(TAG, pkg + ": native libraries not checked", e);
                    }
                }
            }
        }.start();
    }

    // app was uninstalled, remove its parts too. except it is back already. parts staged for new install stay
    static synchronized void removed(PackageManager pm, String pkg) {
        final File dir = live(pkg);
        if (!dir.exists()) return;
        try {
            pm.getApplicationInfo(pkg, 0);
        } catch (PackageManager.NameNotFoundException e) {
            delete(dir);
            Log.i(TAG, pkg + " uninstalled: its splits removed");
        }
    }

    // at boot: remove parts of gone apps and everything staged
    static void cleanup(PackageManager pm) {
        final String[] names = APPS.list();
        if (names == null) return;
        for (String n : names) {
            final File f = new File(APPS, n);
            if (n.endsWith(".splits.staged")) {
                delete(f);
            } else if (n.endsWith(".splits")) {
                final String pkg = n.substring(0, n.length() - 7);
                try {
                    pm.getApplicationInfo(pkg, 0);
                } catch (PackageManager.NameNotFoundException e) {
                    Log.i(TAG, pkg + " is not installed: its splits removed");
                    delete(f);
                }
            }
        }
    }

    // certificate of first signer. v2/v3 if there (Android 10 check that), else v1
    static byte[] signer(File apk) throws Exception {
        if (ApkSignatureV2.has(apk)) return ApkSignatureV2.verify(apk)[0].getEncoded();
        final JarFile jar = new JarFile(apk, true);
        try {
            Certificate[] certs = null;
            final byte[] buffer = new byte[65536];
            for (Enumeration<JarEntry> e = jar.entries(); e.hasMoreElements(); ) {
                final JarEntry entry = e.nextElement();
                if (entry.isDirectory() || entry.getName().startsWith("META-INF/")) continue;
                final InputStream in = jar.getInputStream(entry);
                try {
                    while (in.read(buffer) != -1) {
                        // read to the end, this check digest of entry
                    }
                } finally {
                    in.close();
                }
                final Certificate[] c = entry.getCertificates();
                if (c == null || c.length == 0) throw new SecurityException(entry.getName() + " is not signed");
                if (certs == null) certs = c;
                else if (!Arrays.equals(certs, c)) throw new SecurityException(entry.getName() + " has another signer");
            }
            if (certs == null) throw new SecurityException("no signed entries");
            return ((X509Certificate) certs[0]).getEncoded();
        } finally {
            jar.close();
        }
    }

    private static void copy(ParcelFileDescriptor from, File to) throws IOException {
        final FileInputStream in = new ParcelFileDescriptor.AutoCloseInputStream(ParcelFileDescriptor.dup(from.getFileDescriptor()));
        final FileOutputStream out = new FileOutputStream(to);
        try {
            final byte[] buffer = new byte[1 << 16];
            for (int n; (n = in.read(buffer)) != -1; ) out.write(buffer, 0, n);
            out.getFD().sync();
        } finally {
            out.close();
            in.close();
        }
        to.setReadable(true, false);  // same as KitKat APK: 0644, app read its code here
    }

    private static void open(File dir) {
        dir.setReadable(true, false);
        dir.setExecutable(true, false);
    }

    static void delete(File f) {
        final File[] children = f.listFiles();
        if (children != null) for (File c : children) delete(c);
        f.delete();
    }

    static String hex(byte[] b) {
        final StringBuilder s = new StringBuilder();
        for (byte x : b) s.append(String.format("%02x", x));
        return s.toString();
    }
}
