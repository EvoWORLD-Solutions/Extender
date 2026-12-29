package com.android.internal.compat10;

import android.app.Activity;
import android.app.ActivityThread;
import android.app.Application;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.pm.ApplicationInfo;
import android.content.res.ApkAssets;
import android.content.res.AssetManager;
import android.content.res.Configuration;
import android.content.res.Resources;
import android.content.res.TypedArray;
import android.content.res.XmlResourceParser;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.drawable.Drawable;
import android.hardware.display.DisplayManagerGlobal;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.Parcel;
import android.os.ServiceManager;
import android.util.DisplayMetrics;
import android.util.Log;

import com.android.internal.R;
import com.android.internal.os.BackgroundThread;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.zip.ZipFile;

// splash screen ("starting window"). KitKat window manager show it at tap, from theme of activity, but can not read
// drawable of newer app. so draw it here with Android 10 resources and give KitKat a picture (compat10.config
// call SPLASH, router show it, Splash.java there). two times:
//  - main(): phone/compile.sh run it after install, so first start has one too
//  - later(): few seconds after activity was opened from launcher. draw again only when something changed:
//    app or its dark/light look. it is the look app use then, also when chosen inside app
public final class KkSplash {
    private static final String TAG = "compat10";
    private static final int SPLASH = 10, QUERY = 0, STORE = 1, ROOT_QUERY = 2;
    private static final int HAVE = 1;
    private static final int MAX_BYTES = 700 * 1024;  // binder call can hold 1 MB
    private static final int DELAY_MS = 5000;  // app has shown its look by then, start is over

    // night bits of last opened activity in this process, can be other one than launcher's. main thread only
    private static int sNight = Configuration.UI_MODE_NIGHT_UNDEFINED;

    private KkSplash() {
    }

    // ActivityThread, after onCreate
    public static void later(Activity activity, ActivityInfo info, Intent intent) {
        try {
            sNight = activity.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK;
            final int theme = info.getThemeResource();
            if (theme == 0 || intent == null || !intent.hasCategory(Intent.CATEGORY_LAUNCHER)) return;
            final Application app = activity.getApplication();
            final ApplicationInfo a = info.applicationInfo;
            new Handler(Looper.getMainLooper()).postDelayed(() -> {
                final int night = sNight;
                BackgroundThread.getHandler().post(() -> {
                    try {
                        final Configuration look = new Configuration();
                        look.uiMode = night;
                        final Context c = app.createConfigurationContext(look);
                        update(a.packageName, a.sourceDir, theme, c.getResources(), night, QUERY);
                    } catch (Throwable t) {
                        Log.w(TAG, "splash of " + a.packageName + " not drawn", t);
                    }
                });
            }, DELAY_MS);
        } catch (Throwable t) {
            Log.w(TAG, "splash not prepared", t);  // never stop app for this
        }
    }

    // not negative = router has the splash
    private static int update(String pkg, String apk, int theme, Resources res, int night, int query) throws Exception {
        final DisplayMetrics m = new DisplayMetrics();
        DisplayManagerGlobal.getInstance().getRealDisplay(0).getRealMetrics(m);
        final int w = m.widthPixels, h = m.heightPixels;
        final String key = new File(apk).lastModified() + (KkSkin.active() ? "s/" : "/") + night + "/" + res.getConfiguration().densityDpi;
        final int have = call(query, pkg, theme, w, h, key, night, 0, null, null);
        if (have != 0) return have;  // it is there already, or no router
        final long start = System.nanoTime();
        final Bitmap b = draw(res, theme, w, h);
        final int[] head = new int[5];
        final byte[] picture = b != null ? pack(b, head) : null;
        final int r = call(STORE, pkg, theme, w, h, key, night, picture != null ? 1 : 0, head, picture);
        Log.i(TAG, "splash of " + pkg + " 0x" + Integer.toHexString(theme) + " " + w + "x" + h + " night " + night + ": "
                + (picture != null ? picture.length + " bytes, colour " + Integer.toHexString(head[0]) : "none in its theme")
                + ", " + (System.nanoTime() - start) / 1000000 + " ms, answer " + r);
        return r;
    }

    // first look of theme: windowBackground, then layout background, then windowSplashscreenContent. null = theme want none
    static Bitmap draw(Resources res, int themeId, int w, int h) {
        final Resources.Theme theme = res.newTheme();
        theme.applyStyle(themeId, true);
        final TypedArray a = theme.obtainStyledAttributes(R.styleable.Window);
        // window's own layout has no background, so android:background of theme is used (WhatsApp splash)
        final TypedArray v = theme.obtainStyledAttributes(new int[] {android.R.attr.background});
        try {
            if (a.getBoolean(R.styleable.Window_windowIsTranslucent, false)
                    || a.getBoolean(R.styleable.Window_windowIsFloating, false)
                    || a.getBoolean(R.styleable.Window_windowShowWallpaper, false)
                    || a.getBoolean(R.styleable.Window_windowDisablePreview, false)) return null;
            final Drawable back = a.getDrawable(R.styleable.Window_windowBackground);
            final Drawable content = a.getDrawable(R.styleable.Window_windowSplashscreenContent);
            final Drawable layout = v.getDrawable(0);
            if (back == null && layout == null && content == null) return null;
            final Bitmap b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
            final Canvas c = new Canvas(b);
            for (Drawable d : new Drawable[] {back, layout, content}) {
                if (d == null) continue;
                d.setBounds(0, 0, w, h);
                d.draw(c);
            }
            for (int p : new int[] {b.getPixel(0, 0), b.getPixel(w - 1, 0), b.getPixel(0, h - 1), b.getPixel(w - 1, h - 1)}) {
                if (p >>> 24 != 255) return null;  // transparent, other thing would shine through
            }
            return b;
        } finally {
            a.recycle();
            v.recycle();
        }
    }

    // most splash is logo on one colour, so keep only the different part. head: colour, left, top, width, height
    private static byte[] pack(Bitmap b, int[] head) {
        final int w = b.getWidth(), h = b.getHeight(), colour = b.getPixel(0, 0);
        final int[] row = new int[w];
        int left = w, top = -1, right = -1, bottom = -1;
        for (int y = 0; y < h; y++) {
            b.getPixels(row, 0, w, 0, y, w, 1);
            int x0 = 0, x1 = w - 1;
            while (x0 < w && row[x0] == colour) x0++;
            if (x0 == w) continue;
            while (row[x1] == colour) x1--;
            if (top < 0) top = y;
            bottom = y;
            left = Math.min(left, x0);
            right = Math.max(right, x1);
        }
        head[0] = colour;
        if (top < 0) return new byte[0];  // one colour
        head[1] = left;
        head[2] = top;
        head[3] = right - left + 1;
        head[4] = bottom - top + 1;
        final Bitmap part = Bitmap.createBitmap(b, left, top, head[3], head[4]);
        final ByteArrayOutputStream out = new ByteArrayOutputStream();
        part.compress(Bitmap.CompressFormat.PNG, 100, out);
        if (out.size() > MAX_BYTES) {  // photo. it is opaque: corners are checked and background was drawn under it
            for (int q = 95; q >= 60 && out.size() > MAX_BYTES; q -= 10) {
                out.reset();
                part.compress(Bitmap.CompressFormat.JPEG, q, out);
            }
        }
        return out.size() <= MAX_BYTES ? out.toByteArray() : null;
    }

    // QUERY: 0 = please draw, 1 = have it. ROOT_QUERY: same, but any picture for this app version is ok. -1 = refused or no router
    private static int call(int what, String pkg, int theme, int w, int h, String key, int night, int has, int[] head, byte[] picture)
            throws Exception {
        final IBinder config = ServiceManager.getService("compat10.config");
        if (config == null) return -1;
        final Parcel data = Parcel.obtain(), reply = Parcel.obtain();
        try {
            data.writeInt(what);
            data.writeString(pkg);
            data.writeInt(theme);
            data.writeInt(w);
            data.writeInt(h);
            data.writeString(key);
            data.writeInt(night);
            data.writeInt(has);
            if (has != 0) {
                for (int i : head) data.writeInt(i);
                data.writeByteArray(picture);
            }
            if (!config.transact(SPLASH, data, reply, 0) || reply.dataAvail() < 4) return -1;  // old router
            return reply.readInt();
        } finally {
            data.recycle();
            reply.recycle();
        }
    }

    // last look (night bits) of app. root ask this after update, old pictures are gone then
    private static int lastNight(String pkg) throws Exception {
        final int n = call(3, pkg, 0, 0, 0, "", 0, 0, null, null);
        return n > 0 ? n : KkDark.night();
    }

    // as root: main(package, apk[, more apks: splits]) draw splash of each launcher activity
    // main("test", png, "0x<theme>", "day"|"night", apk...) only write a picture
    public static void main(String[] args) throws Exception {
        if (args[0].equals("libs")) {  // for compile.sh: libraries before app code, same order as LoadedApk
            final android.content.pm.ApplicationInfo info = android.app.AppGlobals.getPackageManager().getApplicationInfo(args[1],
                    android.content.pm.PackageManager.GET_SHARED_LIBRARY_FILES, 0);
            final String[] files = info.sharedLibraryFiles;
            System.out.println("libs " + (files != null ? String.join(":", files) : "") + " end");
            System.exit(0);
        }
        final boolean test = args[0].equals("test");
        final int first = test ? 4 : 1;
        if (!test) {
            KkSkin.prepare(args[0], android.app.AppGlobals.getPackageManager().getPackageInfo(args[0], 0, 0).versionCode);
        }
        final AssetManager.Builder builder = new AssetManager.Builder();
        for (int i = first; i < args.length; i++) {
            try (ZipFile z = new ZipFile(args[i])) {
                if (z.getEntry("resources.arsc") == null) continue;
            }
            builder.addApkAssets(ApkAssets.loadFromPath(args[i]));
        }
        final AssetManager assets = builder.build();
        final DisplayMetrics m = new DisplayMetrics();
        DisplayManagerGlobal.getInstance().getRealDisplay(0).getRealMetrics(m);
        final int night = test ? args[3].equals("night") ? Configuration.UI_MODE_NIGHT_YES : Configuration.UI_MODE_NIGHT_NO
                : lastNight(args[0]);
        final Configuration config = new Configuration();
        config.setToDefaults();
        config.densityDpi = m.densityDpi;
        config.uiMode = Configuration.UI_MODE_TYPE_NORMAL | night;
        config.orientation = Configuration.ORIENTATION_PORTRAIT;
        config.screenWidthDp = config.smallestScreenWidthDp = m.widthPixels * 160 / m.densityDpi;
        config.screenHeightDp = m.heightPixels * 160 / m.densityDpi;
        final Resources res = new Resources(assets, m, config);
        if (test) {
            final Bitmap b = draw(res, Integer.decode(args[2]), m.widthPixels, m.heightPixels);
            if (b != null) {
                try (java.io.FileOutputStream out = new java.io.FileOutputStream(args[1])) {
                    b.compress(Bitmap.CompressFormat.PNG, 100, out);
                }
                System.out.println("part " + pack(b, new int[5]).length + " bytes");
            }
            System.out.println(b != null ? "SPLASH_DRAWN" : "SPLASH_NONE");
            System.exit(0);
        }
        // only base. with splits, first manifest found would be of a split
        final AssetManager base = new AssetManager.Builder().addApkAssets(ApkAssets.loadFromPath(args[first])).build();
        for (int theme : themes(base)) {
            try {
                final int r = update(args[0], args[first], theme, res, night, ROOT_QUERY);
                System.out.println("splash 0x" + Integer.toHexString(theme) + (r >= 0 ? " done" : " refused (old router?)"));
            } catch (Throwable t) {
                System.out.println("splash 0x" + Integer.toHexString(theme) + " failed: " + t);
            }
        }
        System.exit(0);
    }

    // theme of every activity that launcher can open, from manifest
    private static Set<Integer> themes(AssetManager assets) throws Exception {
        final Set<Integer> found = new LinkedHashSet<>();
        final java.util.HashMap<String, Integer> byName = new java.util.HashMap<>();
        final String ns = "http://schemas.android.com/apk/res/android";
        int appTheme = 0, theme = 0;
        try (XmlResourceParser x = assets.openXmlResourceParser(0, "AndroidManifest.xml")) {
            for (int e; (e = x.next()) != XmlResourceParser.END_DOCUMENT; ) {
                if (e != XmlResourceParser.START_TAG) continue;
                switch (x.getName()) {
                    case "application":
                        appTheme = x.getAttributeResourceValue(ns, "theme", 0);
                        break;
                    case "activity":
                        theme = x.getAttributeResourceValue(ns, "theme", appTheme);
                        byName.put(x.getAttributeValue(ns, "name"), theme);
                        break;
                    case "activity-alias": {  // always come after its activity
                        final Integer t = byName.get(x.getAttributeValue(ns, "targetActivity"));
                        theme = t != null ? t : 0;
                        break;
                    }
                    case "category":
                        if (Intent.CATEGORY_LAUNCHER.equals(x.getAttributeValue(ns, "name")) && theme != 0) found.add(theme);
                        break;
                    case "service": case "receiver": case "provider":
                        theme = 0;
                        break;
                }
            }
        }
        return found;
    }
}
