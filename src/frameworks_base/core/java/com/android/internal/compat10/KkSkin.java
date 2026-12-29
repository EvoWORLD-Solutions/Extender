package com.android.internal.compat10;

import android.app.Activity;
import android.content.Context;
import android.content.res.ColorStateList;
import android.content.res.Resources;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffColorFilter;
import android.graphics.Typeface;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.graphics.drawable.StateListDrawable;
import android.os.SystemClock;
import android.util.ArrayMap;
import android.util.Log;
import android.util.SparseArray;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import dalvik.system.PathClassLoader;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.PrintWriter;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.BiFunction;

// other look for single app, put over running app. APK, signature and data are never touched. skin is folder
// /system/etc/compat10_skin/<package> with pictures and skin.txt. it is for one version of app. other version or any
// error = normal look. lines of skin.txt (size in dp, id = resource number of app):
//   version N                     only for this versionCode
//   picture ID FILE WIDTH         this picture instead of drawable
//   states ID FILE WIDTH RGB RGB  first colour when selected, else second. app's own tint is ignored
//   box ID ARGB ARGB CORNER       flat box instead of drawable: fill, line (0 = none), corner
//   code FILE CLASS               rules too special for this file: dex in skin folder (see below)
//   splash ID FILE WIDTH TOP RGB  colour with picture on it
//   asset NAME FILE               this file instead of asset
//   table CLASS FIELD             static Map of app, id -> code that draw icon. take our ids out, so app load them as drawable
//   square                        window of "screen" is not cut to round shape of background (Android theme ask for it)
//   screen CLASS                  activity for "view" lines
//   view ID gone | size W H
//   above ID                      number under icon goes above it
//   italic ID PARENT              text, only inside PARENT
//   labels ID                     tab: hide label, icon goes to middle
//   debug                         log ids of loaded drawables, write views (class, id, place, no text) to app cache
// class of "code" is BiFunction<String, Object, Object>, so it need nothing hidden of Android. it get ("start", {folder, debug, helper}) before
// Application is made, and ("screen", Activity) after each onCreate. helper answer ("click", View) and ("children", ViewGroup) with listener set there
public final class KkSkin {
    private static final String TAG = "compat10", ROOT = "/system/etc/compat10_skin/";

    private static final class Picture {
        String file;
        float width, top;
        int colour, line;
        boolean splash, states, box;
        Bitmap bitmap;
    }

    private static final class Change {
        int id, parent;
        String what;
        float w, h;
    }

    // all is set before sSkin is set, never changed later. null = no skin in this process
    private static final class Skin {
        String pkg, dir, table, field, screen;
        final SparseArray<Picture> pictures = new SparseArray<>();
        final ArrayMap<String, String> assets = new ArrayMap<>();
        final List<Change> changes = new ArrayList<>();
        boolean debug, square;
        String codeFile, codeClass;
        BiFunction<String, Object, Object> code;
    }

    private static volatile Skin sSkin;
    private static Thread sTable;

    private KkSkin() {
    }

    // ActivityThread call this before Application is made
    public static void start(Context app, String process) {
        if (!process.equals(app.getPackageName()) || !new File(ROOT + process + "/skin.txt").exists()) return;
        try {
            if (!KkVideo.wanted(process, "skin")) return;
            final Skin s = read(process, app.getPackageManager().getPackageInfo(process, 0).versionCode);
            if (s == null) return;
            if (s.codeFile != null) {
                @SuppressWarnings("unchecked") final BiFunction<String, Object, Object> code = (BiFunction<String, Object, Object>)
                        new PathClassLoader(s.dir + s.codeFile, KkSkin.class.getClassLoader()).loadClass(s.codeClass).getDeclaredConstructor().newInstance();
                code.apply("start", new Object[] {s.dir, s.debug, (BiFunction<String, Object, Object>) KkSkin::help});
                s.code = code;
            }
            sSkin = s;
            if (s.table == null) return;
            final ClassLoader loader = app.getClassLoader();
            sTable = new Thread(() -> clearTable(s, loader), "compat10-skin");  // table is big, app start must not wait for it
            sTable.start();
        } catch (Exception | LinkageError e) {
            stop("not used", e);
        }
    }

    private static Object help(String what, Object o) {
        try {
            if (what.equals("children")) return get(ViewGroup.class, "mOnHierarchyChangeListener", o);
            final Object info = get(View.class, "mListenerInfo", o);
            return info != null ? get(info.getClass(), "mOnClickListener", info) : null;
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(what, e);
        }
    }

    private static Object get(Class<?> c, String field, Object o) throws ReflectiveOperationException {
        final Field f = c.getDeclaredField(field);
        f.setAccessible(true);
        return f.get(o);
    }

    // for KkSplash.main(), it draw splash outside of app
    static void prepare(String pkg, int version) {
        try {
            if (new File(ROOT + pkg + "/skin.txt").exists() && KkVideo.wanted(pkg, "skin")) sSkin = read(pkg, version);
        } catch (Exception e) {
            stop("splash not used", e);
        }
    }

    static boolean active() { return sSkin != null; }

    private static void stop(String what, Throwable t) {
        sSkin = null;
        Log.w(TAG, "skin " + what, t);
    }

    private static Skin read(String pkg, int version) throws IOException {
        final Skin s = new Skin();
        s.pkg = pkg;
        s.dir = ROOT + pkg + "/";
        boolean fits = false;
        for (String line : Files.readAllLines(new File(s.dir + "skin.txt").toPath(), StandardCharsets.UTF_8)) {
            final int comment = line.indexOf('#');
            final String[] w = (comment >= 0 ? line.substring(0, comment) : line).trim().split("\\s+");
            switch (w[0]) {
                case "": break;
                case "version": fits = Integer.parseInt(w[1]) == version; break;
                case "box": {
                    final Picture p = new Picture();
                    p.box = true;
                    p.colour = (int) Long.parseLong(w[2], 16);
                    p.line = (int) Long.parseLong(w[3], 16);
                    p.width = Float.parseFloat(w[4]);
                    s.pictures.put(Integer.decode(w[1]), p);
                    break;
                }
                case "code": s.codeFile = w[1]; s.codeClass = w[2]; break;
                case "picture": case "splash": case "states": {
                    final Picture p = new Picture();
                    p.file = w[2];
                    p.width = Float.parseFloat(w[3]);
                    p.splash = w[0].equals("splash");
                    if (p.splash) {
                        p.top = Float.parseFloat(w[4]);
                        p.colour = (int) Long.parseLong(w[5], 16);
                    }
                    if (w[0].equals("states")) {
                        p.states = true;
                        p.colour = 0xff000000 | Integer.parseInt(w[4], 16);
                        p.line = 0xff000000 | Integer.parseInt(w[5], 16);
                    }
                    s.pictures.put(Integer.decode(w[1]), p);
                    break;
                }
                case "asset": s.assets.put(w[1], w[2]); break;
                case "table": s.table = w[1]; s.field = w[2]; break;
                case "screen": s.screen = w[1]; break;
                case "view": {
                    final Change c = new Change();
                    c.id = Integer.decode(w[1]);
                    c.what = w[2];
                    if (w.length > 4) {
                        c.w = Float.parseFloat(w[3]);
                        c.h = Float.parseFloat(w[4]);
                    }
                    s.changes.add(c);
                    break;
                }
                case "above": case "italic": case "labels": {
                    final Change c = new Change();
                    c.what = w[0];
                    c.id = Integer.decode(w[1]);
                    if (w.length > 2) c.parent = Integer.decode(w[2]);
                    s.changes.add(c);
                    break;
                }
                case "square": s.square = true; break;
                case "debug": s.debug = true; break;
                default: Log.w(TAG, "skin of " + pkg + ": unknown line " + w[0]);
            }
        }
        Log.i(TAG, "skin of " + pkg + ": " + (fits ? s.pictures.size() + " pictures" : "made for another version than " + version + ", not used"));
        return fits ? s : null;
    }

    private static void clearTable(Skin s, ClassLoader loader) {
        try {
            final long start = SystemClock.uptimeMillis();
            final Field f = Class.forName(s.table, true, loader).getDeclaredField(s.field);
            f.setAccessible(true);
            final Map<?, ?> table = (Map<?, ?>) f.get(null);
            int n = 0;
            for (int i = 0; i < s.pictures.size(); i++) if (table.remove(s.pictures.keyAt(i)) != null) n++;
            Log.i(TAG, "skin: " + n + " of " + (table.size() + n) + " drawn icons replaced, " + (SystemClock.uptimeMillis() - start) + " ms");
        } catch (Throwable t) {  // class of app, anything can happen
            Log.w(TAG, "skin: icons drawn by the app stay", t);
        }
    }

    // from ResourcesImpl.loadDrawable(). null = app's own
    public static Drawable drawable(Resources res, int id) {
        final Skin s = sSkin;
        if (s == null || id >>> 24 != 0x7f) return null;
        final Picture p = s.pictures.get(id);
        if (p == null && !s.debug) return null;
        try {
            if (!s.pkg.equals(res.getResourcePackageName(id))) return null;  // code of other app in this process (GMS) has same numbers
            if (s.debug) Log.d("compat10skin", (p != null ? "ours " : "app's ") + res.getResourceTypeName(id) + "/" + res.getResourceEntryName(id));
            if (p == null) return null;
            if (p.box) {
                final float dp = res.getDisplayMetrics().density;
                final GradientDrawable b = new GradientDrawable();
                b.setColor(p.colour);
                b.setCornerRadius(p.width * dp);
                if (p.line != 0) b.setStroke(Math.round(dp), p.line);
                return b;
            }
            synchronized (p) {
                if (p.bitmap == null) {
                    final BitmapFactory.Options o = new BitmapFactory.Options();
                    o.inScaled = false;
                    p.bitmap = BitmapFactory.decodeFile(s.dir + p.file, o);
                    if (p.bitmap == null) throw new IOException(p.file);
                    p.bitmap.setDensity(Math.round(p.bitmap.getWidth() * 160 / p.width));  // full sharp, but width as skin say
                }
            }
            if (p.states) {
                final StateListDrawable both = new StateListDrawable();
                both.addState(new int[] {android.R.attr.state_selected}, new Fixed(res, p.bitmap, p.colour));
                both.addState(new int[0], new Fixed(res, p.bitmap, p.line));
                return both;
            }
            final BitmapDrawable d = new BitmapDrawable(res, p.bitmap);
            if (!p.splash) return d;
            d.setGravity(Gravity.TOP | Gravity.CENTER_HORIZONTAL);
            final LayerDrawable all = new LayerDrawable(new Drawable[] {new ColorDrawable(p.colour), d});
            all.setLayerInsetTop(1, Math.round(p.top * res.getDisplayMetrics().density));
            return all;
        } catch (Exception e) {
            stop("stopped", e);
            return null;
        }
    }

    // picture that keep colour of skin. without constant state, container keep the object itself and does not make plain copy
    private static final class Fixed extends Drawable {
        private final Bitmap mBitmap;
        private final Paint mPaint = new Paint(Paint.FILTER_BITMAP_FLAG);
        private final int mWidth, mHeight;
        Fixed(Resources res, Bitmap b, int colour) {
            mBitmap = b;
            mWidth = b.getScaledWidth(res.getDisplayMetrics());
            mHeight = b.getScaledHeight(res.getDisplayMetrics());
            mPaint.setColorFilter(new PorterDuffColorFilter(colour, PorterDuff.Mode.SRC_IN));
        }
        @Override public void draw(Canvas c) { c.drawBitmap(mBitmap, null, getBounds(), mPaint); }
        @Override public int getIntrinsicWidth() { return mWidth; }
        @Override public int getIntrinsicHeight() { return mHeight; }
        @Override public void setAlpha(int a) { mPaint.setAlpha(a); }
        @Override public int getAlpha() { return mPaint.getAlpha(); }
        @Override public void setColorFilter(ColorFilter f) { }
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }

    // from AssetManager.open()
    public static InputStream asset(String name, InputStream in) {
        final Skin s = sSkin;
        final String file = s != null ? s.assets.get(name) : null;
        if (file == null) return in;
        try {
            final InputStream ours = new FileInputStream(s.dir + file);
            in.close();
            if (s.debug) Log.d("compat10skin", "ours asset " + name);
            return ours;
        } catch (IOException e) {
            Log.w(TAG, "skin: " + name, e);
            return in;
        }
    }

    // ActivityThread, after onCreate
    public static void activity(Activity a) {
        final Skin s = sSkin;
        if (s == null) return;
        if (s.code != null) {
            try {
                s.code.apply("screen", a);
            } catch (RuntimeException | LinkageError e) {
                s.code = null;
                Log.w(TAG, "skin: its code is off", e);
            }
        }
        if (!a.getClass().getName().equals(s.screen)) return;
        try {
            if (sTable != null) sTable.join(1500);  // its icons are asked soon
            final View root = a.getWindow().getDecorView();
            if (s.debug) Log.i("compat10skin", "window cut to its background: " + root.getClipToOutline() + ", " + root.getBackground());
            if (s.square) a.getWindow().setClipToOutline(false);
            if (!s.changes.isEmpty()) {
                final long[] last = new long[1];
                final Runnable late = () -> change(s, root);
                root.getViewTreeObserver().addOnGlobalLayoutListener(() -> {
                    root.removeCallbacks(late);
                    if (SystemClock.uptimeMillis() - last[0] < 100) {  // many layouts in a row, look max ten times a second
                        root.postDelayed(late, 100);
                        return;
                    }
                    last[0] = SystemClock.uptimeMillis();
                    change(s, root);
                });
            }
            if (s.debug) for (int t : new int[] {8000, 20000}) root.postDelayed(() -> dump(root, new File(a.getCacheDir(), "compat10_skin_views.txt")), t);
        } catch (Exception e) {
            stop("of this screen not used", e);
        }
    }

    private static void change(Skin s, View root) {
        if (sSkin == null) return;
        try {
            walk(s, root);
        } catch (RuntimeException e) {
            stop("stopped", e);
        }
    }

    private static void walk(Skin s, View v) {
        if (v.getVisibility() == View.GONE) return;
        for (int i = 0; i < s.changes.size(); i++) if (s.changes.get(i).id == v.getId()) apply(s.changes.get(i), v);
        if (!(v instanceof ViewGroup)) return;
        final ViewGroup g = (ViewGroup) v;
        for (int i = g.getChildCount() - 1; i >= 0; i--) if (i < g.getChildCount()) walk(s, g.getChildAt(i));
    }

    // do nothing if done already. app reuse its views and can set them again
    private static void apply(Change c, View v) {
        final float dp = v.getResources().getDisplayMetrics().density;
        switch (c.what) {
            case "gone":
                v.setVisibility(View.GONE);
                break;
            case "italic":
                if (v instanceof TextView && inside(v, c.parent)) {
                    final TextView t = (TextView) v;
                    if (t.getTypeface() == null || !t.getTypeface().isItalic()) t.setTypeface(Typeface.create(Typeface.SANS_SERIF, Typeface.ITALIC));
                }
                break;
            case "above":
                if (v.getParent() instanceof android.widget.LinearLayout && ((ViewGroup) v.getParent()).indexOfChild(v) > 0) {
                    final ViewGroup p = (ViewGroup) v.getParent();
                    p.removeView(v);
                    // space below number separate the buttons, must stay between them
                    v.setPadding(v.getPaddingLeft(), v.getPaddingBottom(), v.getPaddingRight(), v.getPaddingTop());
                    final ViewGroup.MarginLayoutParams m = (ViewGroup.MarginLayoutParams) v.getLayoutParams();
                    final int top = m.topMargin;
                    m.topMargin = m.bottomMargin;
                    m.bottomMargin = top;
                    p.addView(v, 0, m);
                }
                break;
            case "labels":
                if (v instanceof ViewGroup && v.getHeight() > 0) label((ViewGroup) v);
                break;
            case "size": {
                final ViewGroup.LayoutParams l = v.getLayoutParams();
                final int w = Math.round(c.w * dp), h = Math.round(c.h * dp);
                if (l != null && (l.width != w || l.height != h)) {
                    l.width = w;
                    l.height = h;
                    v.setLayoutParams(l);
                }
                break;
            }
        }
    }

    private static boolean inside(View v, int parent) {
        if (parent == 0) return true;
        for (Object p = v.getParent(); p instanceof View; p = ((View) p).getParent()) if (((View) p).getId() == parent) return true;
        return false;
    }

    // label = text as wide as tab. counter on icon is small text, it stay
    private static void label(ViewGroup tab) {
        View label = null, icon = null;
        for (int i = 0; i < tab.getChildCount(); i++) {
            final View c = tab.getChildAt(i);
            if (c instanceof TextView && c.getWidth() >= tab.getWidth()) label = c;
            else if (icon == null && c instanceof android.widget.ImageView) icon = c;
        }
        if (label == null || icon == null) return;
        if (label.getVisibility() == View.VISIBLE) label.setVisibility(View.INVISIBLE);
        final float down = (tab.getHeight() - icon.getHeight()) / 2f - icon.getTop();
        for (int i = 0; i < tab.getChildCount(); i++) if (tab.getChildAt(i) != label) tab.getChildAt(i).setTranslationY(down);
    }

    private static void dump(View root, File to) {
        try (PrintWriter out = new PrintWriter(to)) {
            line(root, 0, out);
            Log.i("compat10skin", "views written to " + to);
        } catch (IOException | RuntimeException e) {
            Log.w("compat10skin", "views", e);
        }
    }

    private static void line(View v, int depth, PrintWriter out) {
        if (v.getVisibility() == View.GONE) return;
        final int[] at = new int[2];
        v.getLocationInWindow(at);
        String id = "-";
        try {
            if (v.getId() != View.NO_ID) id = v.getResources().getResourceEntryName(v.getId()) + " 0x" + Integer.toHexString(v.getId());
        } catch (Resources.NotFoundException e) {
            id = "0x" + Integer.toHexString(v.getId());  // made by code
        }
        for (int i = 0; i < depth; i++) out.print(' ');
        out.println(v.getClass().getName() + " " + id + " " + at[0] + "," + at[1] + " " + v.getWidth() + "x" + v.getHeight()
                + (v.getVisibility() != View.VISIBLE ? " invisible" : "") + (v.getAlpha() < 1 ? " alpha " + v.getAlpha() : "")
                + (v.getClipToOutline() ? " cut to its outline" : ""));
        if (v instanceof ViewGroup) for (int i = 0; i < ((ViewGroup) v).getChildCount(); i++) line(((ViewGroup) v).getChildAt(i), depth + 1, out);
    }
}
