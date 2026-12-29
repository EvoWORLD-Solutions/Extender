package com.android.internal.compat10;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.IBinder;
import android.os.Parcel;
import android.os.ServiceManager;
import android.util.Log;

// "Prefer H.264 video" of Config app (compat10.config: key "h264", 1 = off, else on). VP9 run on CPU, H.264 on MediaTek
// decoder. hide VP9 from codec list is not enough for Instagram: server send VP9 anyway and only sound play. its own
// developer setting make it play plain file, that is H.264. must be there before app code run
public final class KkVideo {
    private static final int GET = 1, OFF = 1;

    private KkVideo() {
    }

    // ActivityThread call this before Application is made
    public static void start(Context app, String process) {
        if (!"com.instagram.android".equals(process)) return;
        try {
            final SharedPreferences prefs = app.getSharedPreferences("devprefs", Context.MODE_PRIVATE);
            final String key = "enable_force_progressive_videos";
            final boolean on = wanted(process, "h264");
            if (prefs.getBoolean(key, false) != on) {
                if (on) prefs.edit().putBoolean(key, true).commit();
                else prefs.edit().remove(key).commit();
            }
            Log.i("compat10", process + ": prefers " + (on ? "H.264" : "its own choice of video"));
        } catch (RuntimeException e) {
            Log.w("compat10", "video setting of " + process, e);
        }
    }

    // from AssetManager.open. TikTok decode on CPU, except its server say other (for this phone: H.264 0, H.265 0) or phone
    // model is in its own list of good decoders, player/hwdec.json. MediaTek decoder play both, so add our model
    public static java.io.InputStream asset(String name, java.io.InputStream in) throws java.io.IOException {
        if (!"player/hwdec.json".equals(name)) return KkSkin.asset(name, in);
        final java.io.ByteArrayOutputStream all = new java.io.ByteArrayOutputStream();
        try {
            final byte[] part = new byte[8192];
            for (int n; (n = in.read(part)) > 0; ) all.write(part, 0, n);
        } finally {
            in.close();
        }
        String list = new String(all.toByteArray(), "UTF-8");
        final String model = "\"" + android.os.Build.MODEL.toLowerCase(java.util.Locale.ROOT) + "\"";
        final int start = list.indexOf("[\"");
        if (start >= 0 && !list.contains(model)) {
            list = list.substring(0, start + 1) + model + "," + list.substring(start + 1);
            Log.i("compat10", "video decoders: this phone added to the app's list");
        }
        return new java.io.ByteArrayInputStream(list.getBytes("UTF-8"));
    }

    // switch of Config app. true if not off (not set, no router = on)
    static boolean wanted(String pkg, String key) {
        final IBinder config = ServiceManager.getService("compat10.config");
        if (config == null) return true;
        final Parcel data = Parcel.obtain(), reply = Parcel.obtain();
        try {
            data.writeString(pkg);
            data.writeString(key);
            config.transact(GET, data, reply, 0);
            return reply.dataAvail() < 4 || reply.readInt() != OFF;
        } catch (android.os.RemoteException e) {
            return true;
        } finally {
            data.recycle();
            reply.recycle();
        }
    }
}
