package com.compat10.config;

import android.app.Activity;
import android.content.ComponentName;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.util.Log;
import android.view.Gravity;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Enumeration;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipInputStream;

// open app bundle (.apkm, .apks, .xapk = zip of APKs) and install by KitKat installer
// pick parts for this phone (base, armeabi-v7a, screen density, language). splits go to system_server (Keeper.stage: same signer as
// base, kept until install), base go to KitKat installer, it ask same as any APK
// when install is ok, router make splits live (Splits.installed). .obb of .xapk is copied to Android/obb/<package>
// extracted files are deleted at next bundle, or by Cleaner
public class BundleActivity extends Activity {
    private static final String TAG = "compat10config";
    private static final String[] ABIS = {"armeabi_v7a", "armeabi"};
    private static final List<String> ALL_ABIS =
            Arrays.asList("armeabi_v7a", "armeabi", "arm64_v8a", "x86", "x86_64", "mips", "mips64");
    private static final String[] DENSITIES = {"ldpi", "mdpi", "tvdpi", "hdpi", "xhdpi", "xxhdpi", "xxxhdpi"};
    private static final int[] DPI = {120, 160, 213, 240, 320, 480, 640};

    private TextView mText;
    private final Handler mMain = new Handler();

    static File dir(android.content.Context c) {
        return new File(c.getFilesDir(), "bundle");
    }

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        setTitle(R.string.bundle_title);
        final LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.setGravity(Gravity.CENTER);
        final int pad = (int) (24 * getResources().getDisplayMetrics().density);
        layout.setPadding(pad, pad, pad, pad);
        layout.addView(new ProgressBar(this));
        mText = new TextView(this);
        mText.setGravity(Gravity.CENTER);
        layout.addView(mText);
        setContentView(layout);
        final Uri uri = getIntent().getData();
        if (uri == null) {
            finish();
            return;
        }
        final String name = uri.getLastPathSegment();
        mText.setText(getString(R.string.bundle_preparing, name != null ? name : ""));
        new Thread(new Runnable() {
            @Override public void run() {
                prepare(uri);
            }
        }, "bundle").start();
    }

    private void fail(final int text) {
        mMain.post(new Runnable() {
            @Override public void run() {
                Toast.makeText(BundleActivity.this, text, Toast.LENGTH_LONG).show();
                finish();
            }
        });
    }

    private void prepare(Uri uri) {
        final File dir = dir(this);
        Cleaner.delete(dir);
        try {
            // first pass: names (zip as stream has no list, must read through)
            final List<String> names = new ArrayList<String>(), obbs = new ArrayList<String>();
            eachEntry(uri, new Entries() {
                @Override public boolean want(String name) {
                    if (name.endsWith(".apk")) names.add(name);
                    else if (name.startsWith("Android/obb/") && name.endsWith(".obb")) obbs.add(name);  // .xapk games
                    return false;
                }
                @Override public void read(String name, InputStream in) {}
            });
            if (names.isEmpty()) {
                fail(R.string.bundle_not_bundle);
                return;
            }
            final List<String> wanted = choose(names);
            if (wanted == null) {
                fail(R.string.bundle_no_parts);
                return;
            }
            Log.i(TAG, "bundle " + uri + ": " + names.size() + " APKs, taking " + wanted);

            // second pass: take the chosen ones
            if (!dir.mkdirs()) throw new IOException("cannot create " + dir);
            final List<File> files = new ArrayList<File>();
            eachEntry(uri, new Entries() {
                final byte[] buffer = new byte[1 << 16];
                @Override public boolean want(String name) {
                    return wanted.contains(name);
                }
                @Override public void read(String name, InputStream in) throws IOException {
                    final File f = new File(dir, "part" + files.size() + ".apk");
                    final FileOutputStream out = new FileOutputStream(f);
                    try {
                        for (int n; (n = in.read(buffer)) != -1; ) out.write(buffer, 0, n);
                    } finally {
                        out.close();
                    }
                    files.add(f);
                }
            });

            // which one is base? manifest without split name
            File base = null;
            Manifest baseManifest = null;
            for (File f : files) {
                final Manifest m;
                try {
                    m = Manifest.read(f);
                } catch (IOException e) {
                    Log.e(TAG, "unreadable part " + f, e);
                    fail(isZip(f) ? R.string.bundle_failed : R.string.bundle_encrypted);  // encrypted .apkm part is not a zip
                    return;
                }
                if (m.split == null) {
                    base = f;
                    baseManifest = m;
                }
            }
            if (base == null) {
                fail(R.string.bundle_not_bundle);
                return;
            }
            files.remove(base);
            files.add(0, base);
            if (files.size() > 1) {
                final int r = Keeper.stage(baseManifest.packageName, baseManifest.versionCode, files.toArray(new File[0]));
                if (r != 0) {
                    fail(r == -3 ? R.string.bundle_bad_signature : R.string.bundle_failed);
                    return;
                }
            }
            if (!obbs.isEmpty()) copyObbs(uri, obbs, baseManifest.packageName);
            // KitKat installer (and its copy service) read base itself. must be readable for all, same as file on sdcard
            getFilesDir().setExecutable(true, false);
            dir.setExecutable(true, false);
            base.setReadable(true, false);
            final File apk = new File(dir, baseManifest.packageName + ".apk");
            if (!base.renameTo(apk)) throw new IOException("cannot rename " + base);
            for (int i = 1; i < files.size(); i++) files.get(i).delete();  // system_server has them now, delete our copy
            final Intent install = new Intent(Intent.ACTION_VIEW)
                    .setDataAndType(Uri.fromFile(apk), "application/vnd.android.package-archive")
                    .setComponent(new ComponentName("com.android.packageinstaller",
                            "com.android.packageinstaller.PackageInstallerActivity"));
            mMain.post(new Runnable() {
                @Override public void run() {
                    startActivity(install);
                    finish();
                }
            });
        } catch (Exception e) {
            Log.e(TAG, "bundle " + uri + " failed", e);
            Cleaner.delete(dir);
            fail(R.string.bundle_failed);
        }
    }

    // base and feature parts, plus config parts for this phone. chosen for base and each feature by itself
    // (split_config.xhdpi.apk, split_<feature>.config.xhdpi.apk, <feature>-xhdpi.apk). feature has ABI parts but none for this phone: leave
    // it out. null when base has none
    private List<String> choose(List<String> names) {
        final Map<String, List<String>> parts = new LinkedHashMap<String, List<String>>();
        final Map<String, List<String[]>> configs = new LinkedHashMap<String, List<String[]>>();
        for (String full : names) {
            if (full.startsWith("standalones/")) continue;  // .apks for old Android: one full APK each, not part
            String n = full.substring(full.lastIndexOf('/') + 1);
            n = n.substring(0, n.length() - 4);
            if (n.startsWith("split_")) n = n.substring(6);
            String module = n, config = null;
            final int c = n.lastIndexOf(".config."), dash = n.lastIndexOf('-');
            if (n.startsWith("config.")) {
                module = "base";
                config = n.substring(7);
            } else if (c > 0) {
                module = n.substring(0, c);
                config = n.substring(c + 8);
            } else if (dash > 0) {
                module = n.substring(0, dash);
                if (!n.endsWith("-master")) config = n.substring(dash + 1);
            }
            if (!parts.containsKey(module)) {
                parts.put(module, new ArrayList<String>());
                configs.put(module, new ArrayList<String[]>());
            }
            if (config == null) parts.get(module).add(full);
            else configs.get(module).add(new String[] {full, config});
        }
        final List<String> out = new ArrayList<String>();
        for (String module : parts.keySet()) {
            final List<String> chosen = chooseConfigs(configs.get(module));
            if (chosen == null) {
                if (module.equals("base")) return null;
                Log.i(TAG, "feature " + module + " left out: not for this phone's processor");
                continue;
            }
            out.addAll(parts.get(module));
            out.addAll(chosen);
        }
        return out;
    }

    // config parts of one module ({file, configuration}) for this phone. null when it has ABI parts but none fit
    private List<String> chooseConfigs(List<String[]> configs) {
        final List<String> out = new ArrayList<String>();
        final List<String[]> abi = new ArrayList<String[]>(), density = new ArrayList<String[]>(), language = new ArrayList<String[]>();
        for (String[] entry : configs) {
            if (ALL_ABIS.contains(entry[1])) abi.add(entry);
            else if (Arrays.asList(DENSITIES).contains(entry[1])) density.add(entry);
            else language.add(entry);
        }
        if (!abi.isEmpty()) {
            String[] pick = null;
            for (String a : ABIS) for (String[] e : abi) if (pick == null && e[1].equals(a)) pick = e;
            if (pick == null) return null;
            out.add(pick[0]);
        }
        if (!density.isEmpty()) {
            final int dpi = getResources().getDisplayMetrics().densityDpi;
            String[] best = null;
            int bestDpi = 0;
            for (String[] e : density) {
                final int d = DPI[Arrays.asList(DENSITIES).indexOf(e[1])];
                // smallest one that is sharp enough for screen, else the sharpest
                final boolean better = best == null || (d >= dpi ? bestDpi < dpi || d < bestDpi : bestDpi < dpi && d > bestDpi);
                if (better) {
                    best = e;
                    bestDpi = d;
                }
            }
            out.add(best[0]);
        }
        if (!language.isEmpty()) {
            final String lang = Locale.getDefault().getLanguage();
            String[] pick = null;
            for (String[] e : language) if (e[1].equals(lang)) pick = e;
            if (pick == null) for (String[] e : language) if (e[1].equals("en")) pick = e;
            if (pick != null) out.add(pick[0]);
        }
        return out;
    }

    // .obb of .xapk (Android/obb/<pkg>/main.<version>.<pkg>.obb). app look in shared storage
    // Android/obb/<package of base>. take only file name from bundle, folder is always base's own
    private void copyObbs(Uri uri, final List<String> obbs, String pkg) throws IOException {
        final File dir = new File(android.os.Environment.getExternalStorageDirectory(), "Android/obb/" + pkg);
        if (!dir.isDirectory() && !dir.mkdirs()) throw new IOException("cannot create " + dir);
        eachEntry(uri, new Entries() {
            final byte[] buffer = new byte[1 << 16];
            @Override public boolean want(String full) {
                final String name = full.substring(full.lastIndexOf('/') + 1);
                return obbs.contains(full) && name.length() > 0 && !name.startsWith(".");
            }
            @Override public void read(String full, InputStream in) throws IOException {
                final String name = full.substring(full.lastIndexOf('/') + 1);
                final File part = new File(dir, name + ".part"), f = new File(dir, name);
                final FileOutputStream out = new FileOutputStream(part);
                long n = 0;
                try {
                    for (int r; (r = in.read(buffer)) != -1; n += r) out.write(buffer, 0, r);
                } finally {
                    out.close();
                }
                f.delete();
                if (!part.renameTo(f)) throw new IOException("cannot rename " + part);
                Log.i(TAG, "expansion file " + name + " (" + n + " bytes) -> " + dir);
            }
        });
    }

    // want() see every file name, read() get data of wanted ones
    private interface Entries {
        boolean want(String name);
        void read(String name, InputStream in) throws IOException;
    }

    // go through files of bundle. plain file: read by zip table at the end, same as KitKat installer. APKPure store
    // APK uncompressed with size written after the data, KitKat ZipInputStream can not read this ("unknown format (EXTSIG=4034b50)")
    // other link (content://) can only be read as stream
    private void eachEntry(Uri uri, Entries v) throws IOException {
        if ("file".equals(uri.getScheme()) && uri.getPath() != null) {
            final ZipFile zip = new ZipFile(uri.getPath());
            try {
                for (Enumeration<? extends ZipEntry> en = zip.entries(); en.hasMoreElements(); ) {
                    final ZipEntry e = en.nextElement();
                    if (e.isDirectory() || !v.want(e.getName())) continue;
                    final InputStream in = zip.getInputStream(e);
                    try {
                        v.read(e.getName(), in);
                    } finally {
                        in.close();
                    }
                }
            } finally {
                zip.close();
            }
            return;
        }
        final ZipInputStream zip = new ZipInputStream(getContentResolver().openInputStream(uri));
        try {
            for (ZipEntry e; (e = zip.getNextEntry()) != null; ) {
                if (!e.isDirectory() && v.want(e.getName())) v.read(e.getName(), zip);
            }
        } finally {
            zip.close();
        }
    }

    private static boolean isZip(File f) {
        try {
            final InputStream in = new java.io.FileInputStream(f);
            try {
                return in.read() == 'P' && in.read() == 'K';
            } finally {
                in.close();
            }
        } catch (IOException e) {
            return false;
        }
    }
}
