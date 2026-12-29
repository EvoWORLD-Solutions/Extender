package com.compat10.router;

import android.content.Context;
import android.content.res.Resources;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.os.Binder;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.Parcel;
import android.os.RemoteException;
import android.util.Log;
import android.util.LruCache;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedHelpers;

// status bar icon of Android 10 app
// app draw icon (KkIcons.java) -> system_server keep it -> SystemUI take it. memory only, same as KitKat notification list
final class StatusIcons {
    static final String SYSTEMUI = "com.android.systemui";
    private static final String TAG = "compat10router";
    private static final int HAVE = 0, PUT = 1, READY = 2, FETCH = 3;
    private static final int BASE = 0x7e000000, MAX_BYTES = 64 * 1024, MAX_SIDE = 256;

    // system_server side
    private static final LruCache<String, byte[]> KEPT = new LruCache<String, byte[]>(300);
    private static volatile IBinder sStatusBar;

    private StatusIcons() {
    }

    private static boolean ours(int number) {
        return (number & 0xff000000) == BASE;
    }

    static void call(Parcel d, Parcel reply, ConfigService service, int uid) throws RemoteException {
        final int what = d.readInt();
        final String pkg = d.readString();
        final int number = d.readInt();
        if (what == READY || what == FETCH) {
            if (!service.owns(uid, SYSTEMUI)) {
                reply.writeInt(-1);
            } else if (what == READY) {
                final IBinder token = d.readStrongBinder();
                token.linkToDeath(new IBinder.DeathRecipient() {
                    @Override public void binderDied() {
                        if (sStatusBar == token) sStatusBar = null;
                    }
                }, 0);
                sStatusBar = token;
                reply.writeInt(1);
            } else {
                final byte[] picture = KEPT.get(pkg + '/' + number);
                reply.writeInt(picture != null ? 1 : 0);
                if (picture != null) reply.writeByteArray(picture);
            }
            return;
        }
        if (sStatusBar == null || !ours(number) || !service.owns(uid, pkg)) {
            reply.writeInt(-1);
        } else if (what == HAVE) {
            reply.writeInt(KEPT.get(pkg + '/' + number) != null ? 1 : 0);
        } else if (what == PUT) {
            final byte[] picture = d.createByteArray();
            if (picture == null || picture.length == 0 || picture.length > MAX_BYTES) {
                reply.writeInt(-1);
                return;
            }
            KEPT.put(pkg + '/' + number, picture);
            reply.writeInt(1);
        } else {
            reply.writeInt(-1);
        }
    }

    // SystemUI side
    private static final LruCache<String, Bitmap> SHOWN = new LruCache<String, Bitmap>(60);
    private static final Binder TOKEN = new Binder();

    static void hook(ClassLoader loader) {
        XposedHelpers.findAndHookMethod("com.android.systemui.statusbar.StatusBarIconView", loader, "getIcon", Context.class,
                "com.android.internal.statusbar.StatusBarIcon", new XC_MethodHook() {
                    @Override protected void beforeHookedMethod(MethodHookParam param) {
                        final Object icon = param.args[1];
                        final int number = XposedHelpers.getIntField(icon, "iconId");
                        final String pkg = (String) XposedHelpers.getObjectField(icon, "iconPackage");
                        if (!ours(number) || pkg == null) return;
                        Drawable d = null;
                        try {
                            d = load(((Context) param.args[0]).getResources(), pkg, number);
                        } catch (Throwable t) {
                            Log.w(TAG, "status bar icon of " + pkg, t);
                        }
                        // must return icon always. if null, KitKat kill the app
                        param.setResult(d != null ? d
                                : Resources.getSystem().getDrawable(android.R.drawable.stat_notify_chat));
                    }
                });
        final Handler handler = new Handler(Looper.getMainLooper());
        handler.post(new Runnable() {
            private int mTries;

            @Override public void run() {
                final Parcel data = Parcel.obtain(), reply = Parcel.obtain();
                try {
                    data.writeInt(READY);
                    data.writeString(SYSTEMUI);
                    data.writeInt(0);
                    data.writeStrongBinder(TOKEN);
                    if (transact(data, reply) && reply.readInt() == 1) {
                        Log.i(TAG, "status bar: icons of Android 10 apps on");
                        return;
                    }
                } catch (Throwable t) {
                    Log.w(TAG, "status bar icons", t);
                } finally {
                    data.recycle();
                    reply.recycle();
                }
                if (++mTries < 60) handler.postDelayed(this, 2000);  // at boot, service is not ready yet. try again
            }
        });
    }

    private static Drawable load(Resources res, String pkg, int number) throws Exception {
        final String key = pkg + '/' + number;
        Bitmap b = SHOWN.get(key);
        if (b == null) {
            final Parcel data = Parcel.obtain(), reply = Parcel.obtain();
            try {
                data.writeInt(FETCH);
                data.writeString(pkg);
                data.writeInt(number);
                if (!transact(data, reply) || reply.readInt() != 1) return null;
                final byte[] picture = reply.createByteArray();
                final BitmapFactory.Options o = new BitmapFactory.Options();
                o.inJustDecodeBounds = true;
                BitmapFactory.decodeByteArray(picture, 0, picture.length, o);
                if (o.outWidth <= 0 || o.outWidth > MAX_SIDE || o.outHeight <= 0 || o.outHeight > MAX_SIDE) return null;
                b = BitmapFactory.decodeByteArray(picture, 0, picture.length);
            } finally {
                data.recycle();
                reply.recycle();
            }
            if (b == null) return null;
            b.setDensity(res.getDisplayMetrics().densityDpi);
            SHOWN.put(key, b);
        }
        return new BitmapDrawable(res, b);
    }

    private static boolean transact(Parcel data, Parcel reply) throws Exception {
        final IBinder config = (IBinder) Class.forName("android.os.ServiceManager").getMethod("checkService", String.class)
                .invoke(null, "compat10.config");
        return config != null && config.transact(ConfigService.ICON, data, reply, 0) && reply.dataAvail() >= 4;
    }
}
