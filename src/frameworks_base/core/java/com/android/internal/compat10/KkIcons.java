package com.android.internal.compat10;

import android.app.Notification;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.PorterDuff;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.Icon;
import android.os.Build;
import android.os.IBinder;
import android.os.Parcel;
import android.os.ServiceManager;
import android.util.ArrayMap;
import android.util.Log;

import java.io.ByteArrayOutputStream;
import java.util.Arrays;

/**
 * status bar icon. KitKat status bar load icon by number from first APK of app, and can not read vector drawable. so
 * draw it here, router keep the picture (compat10.config call ICON, StatusIcons.java there) under number made
 * from its pixels. router hook in KitKat status bar know this number
 * @hide
 */
final class KkIcons {
    private static final int ICON = 11, HAVE = 0, PUT = 1;
    private static final int BASE = 0x7e000000;
    // drawn already in this process: resource number and level
    private static final ArrayMap<String, Integer> sKnown = new ArrayMap<>();

    private KkIcons() {
    }

    // 0 = not possible (router has no such call, or KitKat status bar run without hook)
    static synchronized int number(Context context, Notification n) {
        final Icon icon = n.getSmallIcon();
        if (icon == null || context == null) return 0;
        try {
            final String key = icon.getType() == Icon.TYPE_RESOURCE
                    ? icon.getResPackage() + '/' + icon.getResId() + '/' + n.iconLevel : null;
            final Integer known = key != null ? sKnown.get(key) : null;
            if (known != null && call(HAVE, context, known, null) == 1) return known;
            if (call(HAVE, context, BASE, null) < 0) return 0;  // nobody show it, so do not draw

            Drawable d = icon.loadDrawable(context);
            if (d == null) return 0;
            d = d.mutate();
            final int size = Math.round(24 * context.getResources().getDisplayMetrics().density);
            final int w = Math.max(1, d.getIntrinsicWidth()), h = Math.max(1, d.getIntrinsicHeight()), side = Math.max(w, h);
            final int dw = size * w / side, dh = size * h / side;
            // Android 10 show icon in one colour. app for older version keep its own
            if (context.getApplicationInfo().targetSdkVersion >= Build.VERSION_CODES.LOLLIPOP) {
                d.setColorFilter(0xffffffff, PorterDuff.Mode.SRC_IN);
            }
            d.setLevel(n.iconLevel);
            d.setBounds((size - dw) / 2, (size - dh) / 2, (size + dw) / 2, (size + dh) / 2);
            final Bitmap b = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
            d.draw(new Canvas(b));
            final int[] pixels = new int[size * size];
            b.getPixels(pixels, 0, size, 0, 0, size, size);
            boolean empty = true;
            for (int p : pixels) if (p >>> 24 != 0) { empty = false; break; }
            if (empty) return 0;
            final int number = BASE | Math.max(1, Arrays.hashCode(pixels) & 0xffffff);
            if (call(HAVE, context, number, null) != 1) {
                final ByteArrayOutputStream out = new ByteArrayOutputStream();
                b.compress(Bitmap.CompressFormat.PNG, 100, out);
                if (call(PUT, context, number, out.toByteArray()) != 1) return 0;
            }
            if (key != null) {
                if (sKnown.size() > 50) sKnown.clear();
                sKnown.put(key, number);
            }
            return number;
        } catch (Exception | OutOfMemoryError e) {
            Log.w(KkServices.TAG, "status bar icon", e);
            return 0;
        }
    }

    // 1 = router has it, 0 = not yet, -1 = refused or not possible now
    private static int call(int what, Context context, int number, byte[] picture) throws Exception {
        final IBinder config = ServiceManager.getService("compat10.config");
        if (config == null) return -1;
        final Parcel data = Parcel.obtain(), reply = Parcel.obtain();
        try {
            data.writeInt(what);
            data.writeString(context.getPackageName());
            data.writeInt(number);
            if (what == PUT) data.writeByteArray(picture);
            if (!config.transact(ICON, data, reply, 0) || reply.dataAvail() < 4) return -1;  // old router
            return reply.readInt();
        } finally {
            data.recycle();
            reply.recycle();
        }
    }
}
