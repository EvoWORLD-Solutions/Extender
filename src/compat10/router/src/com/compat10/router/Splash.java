package com.compat10.router;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.PixelFormat;
import android.os.IBinder;
import android.os.Parcel;
import android.util.DisplayMetrics;
import android.util.Log;
import android.view.Display;
import android.view.View;
import android.view.WindowManager;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedHelpers;

// splash screen of Android 10 app. KitKat can not read most drawables, so Android 10 draw it (KkSplash.java there) and
// give picture here: /data/system/compat10_splash/<package>/<theme>-<width>x<height>. file "night" = last look
// picture file: key (UTF), 1 or 0 (0 = theme want none), colour, left, top, width, height, length, PNG or JPEG of that part
final class Splash {
    private static final String TAG = "compat10router";
    private static final File DIR = new File("/data/system/compat10_splash");
    private static final int MAX_BYTES = 750 * 1024, MAX_SIDE = 4096, MAX_FILES = 16;
    private static final int TYPE_APPLICATION_STARTING = 3, FAKE_HARDWARE_ACCELERATED = 1, SHOW_FOR_ALL_USERS = 0x10;

    private Splash() {
    }

    // ConfigService call SPLASH. mayWrite: caller own the package, or is root
    static int call(Parcel d, ConfigService service, int uid) throws IOException {
        final int what = d.readInt();
        final String pkg = d.readString();
        if (pkg == null || !ConfigService.name(pkg) || pkg.startsWith(".") || !(uid == 0 || service.owns(uid, pkg))) return -1;
        final File dir = new File(DIR, pkg);
        final int theme = d.readInt(), w = d.readInt(), h = d.readInt();
        final String key = d.readString();
        final int night = d.readInt() & 0x30;
        if (what == 3) return number(new File(dir, "night"));
        if (theme == 0 || w <= 0 || h <= 0 || w > MAX_SIDE || h > MAX_SIDE || key == null || key.length() > 200) return -1;
        final File file = file(pkg, theme, w, h);
        if (what == 0 || what == 2) {
            if (!file.exists()) return 0;
            if (what == 2) return key.startsWith(key(file).split("/")[0] + '/') ? 1 : 0;
            return key.equals(key(file)) ? 1 : 0;
        }
        if (what != 1) return -1;
        final int[] head = new int[5];
        byte[] picture = null;
        final boolean has = d.readInt() != 0;
        if (has) {
            for (int i = 0; i < 5; i++) head[i] = d.readInt();
            picture = d.createByteArray();
            if (picture == null || picture.length > MAX_BYTES) return -1;
            if (picture.length > 0) {
                final BitmapFactory.Options o = new BitmapFactory.Options();
                o.inJustDecodeBounds = true;
                BitmapFactory.decodeByteArray(picture, 0, picture.length, o);
                if (o.outWidth <= 0 || o.outWidth != head[3] || o.outHeight != head[4] || o.outWidth > w || o.outHeight > h) return -1;
            }
        }
        dir.mkdirs();
        final String[] old = dir.list();
        if (old != null && old.length > MAX_FILES) delete(dir, true);
        dir.mkdirs();
        final File temp = new File(dir, "new");
        final DataOutputStream out = new DataOutputStream(new FileOutputStream(temp));
        try {
            out.writeUTF(key);
            out.writeInt(has ? 1 : 0);
            for (int i : head) out.writeInt(i);
            out.writeInt(has ? picture.length : 0);
            if (has) out.write(picture);
        } finally {
            out.close();
        }
        if (!temp.renameTo(file)) return -1;
        final FileOutputStream n = new FileOutputStream(new File(dir, "night"));
        try {
            n.write(Integer.toString(night).getBytes());
        } finally {
            n.close();
        }
        Log.i(TAG, "splash of " + pkg + " kept: " + file.getName() + (has ? ", " + picture.length + " bytes" : ", none"));
        return 0;
    }

    // app removed or data cleared. update keep only last look (theme number change)
    static void removed(String pkg, boolean update) {
        if (ConfigService.name(pkg) && !pkg.startsWith(".")) delete(new File(DIR, pkg), update);
    }

    private static void delete(File dir, boolean keepNight) {
        final File[] files = dir.listFiles();
        if (files != null) for (File f : files) if (!keepNight || !f.getName().equals("night")) f.delete();
        if (!keepNight) dir.delete();
    }

    private static File file(String pkg, int theme, int w, int h) {
        return new File(new File(DIR, pkg), Integer.toHexString(theme) + '-' + w + 'x' + h);
    }

    private static String key(File file) throws IOException {
        final DataInputStream in = new DataInputStream(new FileInputStream(file));
        try {
            return in.readUTF();
        } finally {
            in.close();
        }
    }

    private static int number(File file) throws IOException {
        if (!file.exists()) return 0;
        final FileInputStream in = new FileInputStream(file);
        try {
            final byte[] b = new byte[8];
            final int n = in.read(b);
            return n > 0 ? Integer.parseInt(new String(b, 0, n).trim()) : 0;
        } catch (NumberFormatException e) {
            return 0;
        } finally {
            in.close();
        }
    }

    // PhoneWindowManager.addStartingWindow run on window manager's own thread, without its lock. no picture = KitKat way
    static void hook(ClassLoader loader, final Router router) {
        XposedHelpers.findAndHookMethod(XposedHelpers.findClass("com.android.internal.policy.impl.PhoneWindowManager", loader),
                "addStartingWindow", IBinder.class, String.class, int.class,
                XposedHelpers.findClass("android.content.res.CompatibilityInfo", loader), CharSequence.class, int.class, int.class,
                int.class, int.class, new XC_MethodHook() {
                    @Override protected void beforeHookedMethod(MethodHookParam param) {
                        final String pkg = (String) param.args[1];
                        try {
                            if (pkg == null || !new File(DIR, pkg).isDirectory() || !router.isRouted(pkg)) return;
                            show(param, pkg);
                        } catch (Throwable t) {
                            // token can be gone already (app was faster). then no splash, same as KitKat
                            Log.w(TAG, "splash of " + pkg + " not shown: " + t);
                            param.setResult(null);
                        }
                    }
                });
    }

    private static void show(XC_MethodHook.MethodHookParam param, String pkg) throws Exception {
        final long start = android.os.SystemClock.uptimeMillis();
        final Context context = (Context) XposedHelpers.getObjectField(param.thisObject, "mContext");
        final WindowManager wm = (WindowManager) context.getSystemService(Context.WINDOW_SERVICE);
        final DisplayMetrics m = new DisplayMetrics();
        final Display display = wm.getDefaultDisplay();
        display.getRealMetrics(m);
        final File file = file(pkg, (Integer) param.args[2], m.widthPixels, m.heightPixels);
        if (!file.exists()) return;
        final int[] head = new int[5];
        Bitmap picture = null;
        final DataInputStream in = new DataInputStream(new java.io.BufferedInputStream(new FileInputStream(file), 65536));
        try {
            in.readUTF();
            if (in.readInt() == 0) {
                param.setResult(null);
                return;
            }
            for (int i = 0; i < 5; i++) head[i] = in.readInt();
            final int length = in.readInt();
            if (length < 0 || length > MAX_BYTES) throw new IOException("bad length");
            if (length > 0) {
                final byte[] b = new byte[length];
                in.readFully(b);
                picture = BitmapFactory.decodeByteArray(b, 0, length);
                if (picture == null) throw new IOException("unreadable picture");
                picture.setDensity(Bitmap.DENSITY_NONE);
            }
        } finally {
            in.close();
        }
        final View view = new Picture(context, head[0], head[1], head[2], picture);
        final int flags = (Integer) param.args[8] | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                | WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM
                | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN | WindowManager.LayoutParams.FLAG_LAYOUT_INSET_DECOR;
        final WindowManager.LayoutParams p = new WindowManager.LayoutParams(WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT, TYPE_APPLICATION_STARTING, flags, PixelFormat.OPAQUE);
        p.token = (IBinder) param.args[0];
        p.packageName = pkg;
        p.windowAnimations = android.R.style.Animation_Activity;
        XposedHelpers.setIntField(p, "privateFlags", XposedHelpers.getIntField(p, "privateFlags")
                | FAKE_HARDWARE_ACCELERATED | SHOW_FOR_ALL_USERS);
        p.setTitle("Starting " + pkg);
        wm.addView(view, p);
        param.setResult(view.getParent() != null ? view : null);
        Log.i(TAG, "splash of " + pkg + " shown in " + (android.os.SystemClock.uptimeMillis() - start) + " ms");
    }

    // colour and picture on it. draw from top left of screen, status bar does not matter
    private static final class Picture extends View {
        private final int mColour, mLeft, mTop;
        private final Bitmap mPicture;

        Picture(Context context, int colour, int left, int top, Bitmap picture) {
            super(context);
            mColour = colour;
            mLeft = left;
            mTop = top;
            mPicture = picture;
        }

        @Override protected void onDraw(Canvas canvas) {
            canvas.drawColor(mColour);
            if (mPicture != null) canvas.drawBitmap(mPicture, mLeft, mTop, null);
        }
    }
}
