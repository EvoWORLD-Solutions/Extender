package com.android.internal.compat10;

import android.app.ActivityThread;
import android.app.AppOpsManager;
import android.app.Application;
import android.app.INotificationManager;
import android.app.ITransientNotification;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationChannelGroup;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.pm.ParceledListSlice;
import android.content.res.Resources;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.PorterDuff;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.Icon;
import android.net.Uri;
import android.os.Binder;
import android.os.Bundle;
import android.os.IBinder;
import android.os.Parcel;
import android.os.Parcelable;
import android.os.Process;
import android.os.RemoteException;
import android.os.SystemClock;
import android.provider.Settings;
import android.text.TextUtils;
import android.util.ArrayMap;
import android.util.Log;
import android.util.TypedValue;

import java.util.ArrayList;

/**
 * Android 10 INotificationManager on KitKat one: notification, toast, channel. KitKat status bar draw notification
 * from views that app describe, so write() describe KitKat's own layout. channel (KkChannels) decide
 * sound, vibration and priority here, user can not change it
 * not translated: app's own notification view, reply typed in notification, picture of action button
 * @hide
 */
final class KkNotification extends INotificationManager.Default {
    private static final String DESCRIPTOR = "android.app.INotificationManager";

    // KitKat framework resource number on this phone
    private static final int LAYOUT_BASE = 0x1090064, LAYOUT_BIG = 0x1090065, LAYOUT_PICTURE = 0x1090066,
            LAYOUT_TEXT = 0x1090067, LAYOUT_ACTION = 0x1090060, LAYOUT_ACTION_OFF = 0x1090062;
    private static final int ICON = 0x1020006, RIGHT_ICON = 0x1020253, TITLE = 0x1020016, TEXT = 0x1020046,
            TEXT2 = 0x1020015, INFO = 0x10202dd, TIME = 0x1020064, CHRONOMETER = 0x10202d8,
            LINE3 = 0x10202dc, DIVIDER = 0x10202e2, PROGRESS = 0x102000d, ACTIONS = 0x10202d3,
            ACTION_DIVIDER = 0x10202e0, ACTION0 = 0x10202d2, BIG_TEXT = 0x10202df, BIG_PICTURE = 0x10202e1;
    private static final int VISIBLE = 0, GONE = 8;

    private final Binder mBinder = new Binder();
    private final IBinder mRemote;
    // what this process has shown: tag and number, group
    private final ArrayMap<String, String> mGroups = new ArrayMap<>();
    private final KkLimit mLimit = new KkLimit();

    KkNotification(IBinder remote) { mRemote = remote; }

    @Override public IBinder asBinder() { return mBinder; }

    private KkCall call(int code) { return new KkCall(mRemote, DESCRIPTOR, code); }

    // toast. KitKat call to app has same number, Android 10 only add window token (read as null)
    @Override public void enqueueToast(String pkg, ITransientNotification callback, int duration, int displayId)
            throws RemoteException {
        try (KkCall c = call(2)) { c.s(pkg).binder(callback.asBinder()).i(duration).send(); }
    }

    @Override public void cancelToast(String pkg, ITransientNotification callback) throws RemoteException {
        try (KkCall c = call(3)) { c.s(pkg).binder(callback.asBinder()).send(); }
    }

    // notifications
    @Override public void enqueueNotificationWithTag(String pkg, String opPkg, String tag, int id, Notification n,
            int userId) throws RemoteException {
        final NotificationChannel channel = KkChannels.get(n.getChannelId());
        if (channel != null && channel.getImportance() == NotificationManager.IMPORTANCE_NONE) return;
        synchronized (mGroups) {
            // KitKat show group summary beside its members. so skip it when members are shown
            if (n.isGroupSummary() && mGroups.containsValue(n.getGroup())) return;
            if (n.getGroup() != null && !n.isGroupSummary()) mGroups.put(tag + '|' + id, n.getGroup());
        }
        final Notification copy = n.clone();  // app can change its own later
        mLimit.send(tag + '|' + id, () -> {
            try (KkCall c = call(4)) {
                c.s(pkg).s(opPkg).s(tag).i(id).i(1);
                write(copy, c.data, tag, id);
                c.data.writeIntArray(new int[1]);
                c.i(userId).send();
            }
        });
    }

    @Override public void cancelNotificationWithTag(String pkg, String tag, int id, int userId) throws RemoteException {
        synchronized (mGroups) { mGroups.remove(tag + '|' + id); }
        mLimit.drop(tag + '|' + id);
        forget(tag, id);
        try (KkCall c = call(5)) { c.s(pkg).s(tag).i(id).i(userId).send(); }
    }

    @Override public void cancelAllNotifications(String pkg, int userId) throws RemoteException {
        synchronized (mGroups) { mGroups.clear(); }
        mLimit.clear();
        synchronized (sTickers) { sTickers.clear(); }
        try (KkCall c = call(1)) { c.s(pkg).i(userId).send(); }
    }

    // KitKat answer this only for system app, but same setting is "app op" too
    @Override public boolean areNotificationsEnabled(String pkg) {
        final Application app = ActivityThread.currentApplication();
        return app == null || app.getSystemService(AppOpsManager.class)
                .checkOpNoThrow(11 /* OP_POST_NOTIFICATION */, Process.myUid(), pkg) == AppOpsManager.MODE_ALLOWED;
    }

    @Override public boolean areNotificationsEnabledForPackage(String pkg, int uid) {
        return areNotificationsEnabled(pkg);
    }

    @Override public int getPackageImportance(String pkg) { return NotificationManager.IMPORTANCE_DEFAULT; }

    @Override public ParceledListSlice getAppActiveNotifications(String pkg, int userId) {
        return ParceledListSlice.emptyList();
    }

    @Override public NotificationManager.Policy getNotificationPolicy(String pkg) {
        return new NotificationManager.Policy(0, 0, 0);
    }

    @Override public NotificationManager.Policy getConsolidatedNotificationPolicy() { return getNotificationPolicy(null); }

    // channels
    @Override public void createNotificationChannels(String pkg, ParceledListSlice list) {
        KkChannels.add(list.getList());
    }

    @Override public NotificationChannel getNotificationChannel(String callingPkg, int userId, String pkg, String id) {
        return KkChannels.get(id);
    }

    @Override public ParceledListSlice getNotificationChannels(String callingPkg, String pkg, int userId) {
        return new ParceledListSlice<>(KkChannels.all());
    }

    @Override public void deleteNotificationChannel(String pkg, String id) { KkChannels.remove(id); }

    @Override public void createNotificationChannelGroups(String pkg, ParceledListSlice list) {
        KkChannels.addGroups(list.getList());
    }

    @Override public NotificationChannelGroup getNotificationChannelGroup(String pkg, String id) {
        return KkChannels.group(id);
    }

    @Override public ParceledListSlice getNotificationChannelGroups(String pkg) {
        return new ParceledListSlice<>(KkChannels.allGroups());
    }

    @Override public void deleteNotificationChannelGroup(String pkg, String id) { KkChannels.removeGroup(id); }

    // KitKat format
    private static void opt(Parcel p, Parcelable v) {
        p.writeInt(v != null ? 1 : 0);
        if (v != null) v.writeToParcel(p, 0);
    }

    // last scroll text for status bar, by tag and number
    private static final ArrayMap<String, String> sTickers = new ArrayMap<>();

    static void forget(String tag, int id) {
        synchronized (sTickers) { sTickers.remove(tag + '|' + id); }
    }

    // KitKat scroll the text again when it is different from last one. Android 10 has no such text, so app change it all the time
    // (download progress). ongoing one scroll only once. new message or "download finished" still scroll
    private static String ticker(Notification n, Bundle extras, CharSequence title, CharSequence text, String tag, int id) {
        final CharSequence own = n.tickerText != null ? n.tickerText : text != null ? title + ": " + text : title;
        final boolean goingOn = (n.flags & (Notification.FLAG_ONGOING_EVENT | Notification.FLAG_FOREGROUND_SERVICE
                | Notification.FLAG_ONLY_ALERT_ONCE)) != 0 || extras.getInt(Notification.EXTRA_PROGRESS_MAX) > 0
                || extras.getBoolean(Notification.EXTRA_PROGRESS_INDETERMINATE);
        synchronized (sTickers) {
            final String key = tag + '|' + id, last = sTickers.get(key);
            if (last != null && goingOn) return last;
            if (sTickers.size() > 200) sTickers.clear();
            sTickers.put(key, own.toString());
            return own.toString();
        }
    }

    // for IActivityManager.setServiceForeground() too
    static void write(Notification n, Parcel p, String tag, int id) {
        final Context context = ActivityThread.currentApplication();
        final Bundle extras = n.extras != null ? n.extras : new Bundle();
        final NotificationChannel channel = KkChannels.get(n.getChannelId());
        final CharSequence title = title(context, extras);
        final CharSequence text = extras.getCharSequence(Notification.EXTRA_TEXT);

        int priority = n.priority;
        int defaults = n.defaults;
        Uri sound = n.sound;
        long[] vibrate = n.vibrate;
        if (channel != null) {
            priority = Math.max(-2, Math.min(2, channel.getImportance() - NotificationManager.IMPORTANCE_DEFAULT));
            final boolean loud = channel.getImportance() >= NotificationManager.IMPORTANCE_DEFAULT;
            final boolean shake = loud && channel.shouldVibrate();
            sound = loud ? channel.getSound() : null;
            vibrate = shake ? channel.getVibrationPattern() : null;
            defaults = (Settings.System.DEFAULT_NOTIFICATION_URI.equals(sound) ? Notification.DEFAULT_SOUND : 0)
                    | (shake && vibrate == null ? Notification.DEFAULT_VIBRATE : 0);
        }

        p.writeInt(1);
        p.writeLong(n.when);
        p.writeInt(smallIcon(context, n));
        p.writeInt(n.number);
        opt(p, n.contentIntent);
        opt(p, n.deleteIntent);
        p.writeInt(1);
        TextUtils.writeToParcel(ticker(n, extras, title, text, tag, id), p, 0);
        p.writeInt(0);  // tickerView
        final Bitmap icon = largeIcon(context, n);
        p.writeInt(1);
        views(n, extras, title, text, icon, LAYOUT_BASE).write(p, true);
        p.writeInt(0);  // largeIcon: in the views already
        p.writeInt(0);  // MTK: for which SIM card
        p.writeLong(0);
        p.writeInt(defaults);
        p.writeInt(n.flags & 0xff);
        opt(p, sound);
        p.writeInt(n.audioStreamType);
        p.writeLongArray(vibrate);
        p.writeInt(n.ledARGB);
        p.writeInt(n.ledOnMS);
        p.writeInt(n.ledOffMS);
        p.writeInt(n.iconLevel);
        opt(p, n.fullScreenIntent);
        p.writeInt(priority);
        p.writeStringArray(null);
        final Bundle kk = new Bundle();  // only what KitKat know, it can not load newer class
        kk.putCharSequence(Notification.EXTRA_TITLE, title.toString());
        if (text != null) kk.putCharSequence(Notification.EXTRA_TEXT, text.toString());
        p.writeBundle(kk);
        p.writeInt(0);  // no action here, they are in the views
        writeBig(n, extras, title, text, icon, p);
    }

    // big version: buttons, long text or picture
    private static void writeBig(Notification n, Bundle extras, CharSequence title, CharSequence text, Bitmap icon,
            Parcel p) {
        final CharSequence more = longText(extras);
        final Bitmap picture = scaled(extras.getParcelable(Notification.EXTRA_PICTURE), 400, 200);
        final boolean actions = n.actions != null && n.actions.length > 0;
        if (more == null && picture == null && !actions) {
            p.writeInt(0);
            return;
        }
        final Views v = views(n, extras, title, picture == null && more != null ? null : text, icon,
                picture != null ? LAYOUT_PICTURE : more != null ? LAYOUT_TEXT : LAYOUT_BIG);
        if (picture != null) {
            v.bitmap(BIG_PICTURE, picture);
        } else if (more != null) {
            v.text(BIG_TEXT, more).show(BIG_TEXT, true);
        }
        // KitKat put update on views that are shown already. without this, old buttons stay and new ones are added
        v.clear(ACTIONS).show(ACTIONS, actions).show(ACTION_DIVIDER, actions);
        if (actions) {
            for (int i = 0; i < Math.min(3, n.actions.length); i++) {
                final Notification.Action a = n.actions[i];
                final Views button = new Views(a.actionIntent != null ? LAYOUT_ACTION : LAYOUT_ACTION_OFF);
                button.text(ACTION0, a.title);
                if (a.actionIntent != null) button.click(ACTION0, a.actionIntent);
                v.add(ACTIONS, button);
            }
        }
        p.writeInt(1);
        v.write(p, true);
    }

    private static CharSequence title(Context context, Bundle extras) {
        CharSequence t = extras.getCharSequence(Notification.EXTRA_CONVERSATION_TITLE);
        if (TextUtils.isEmpty(t)) t = extras.getCharSequence(Notification.EXTRA_TITLE);
        if (TextUtils.isEmpty(t) && context != null) {
            t = context.getApplicationInfo().loadLabel(context.getPackageManager());
        }
        return t != null ? t : "";
    }

    private static CharSequence longText(Bundle extras) {
        final CharSequence big = extras.getCharSequence(Notification.EXTRA_BIG_TEXT);
        if (big != null) return big;
        final StringBuilder lines = new StringBuilder();
        final CharSequence[] inbox = extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES);
        if (inbox != null) {
            for (CharSequence l : inbox) lines.append(lines.length() > 0 ? "\n" : "").append(l);
        }
        final Parcelable[] messages = extras.getParcelableArray(Notification.EXTRA_MESSAGES);
        if (messages != null) {
            for (Notification.MessagingStyle.Message m
                    : Notification.MessagingStyle.Message.getMessagesFromBundleArray(messages)) {
                if (lines.length() > 0) lines.append('\n');
                if (m.getSender() != null) lines.append(m.getSender()).append(": ");
                lines.append(m.getText());
            }
        }
        return lines.length() > 0 ? lines.toString() : null;
    }

    private static Views views(Notification n, Bundle extras, CharSequence title, CharSequence text, Bitmap icon,
            int layout) {
        final CharSequence sub = extras.getCharSequence(Notification.EXTRA_SUB_TEXT);
        CharSequence info = extras.getCharSequence(Notification.EXTRA_INFO_TEXT);
        if (info == null && n.number > 0) info = Integer.toString(n.number);
        final int max = extras.getInt(Notification.EXTRA_PROGRESS_MAX);
        final boolean endless = extras.getBoolean(Notification.EXTRA_PROGRESS_INDETERMINATE);
        final boolean progress = max > 0 || endless;

        final Views v = new Views(layout);
        if (icon != null) v.bitmap(ICON, icon);
        v.show(RIGHT_ICON, false).text(TITLE, title);
        final CharSequence line = text != null ? text : sub;
        if (line != null) v.text(TEXT, line);
        v.show(TEXT2, false).show(INFO, info != null);
        if (info != null) v.text(INFO, info);
        v.show(PROGRESS, progress);
        if (progress) {
            v.bool(PROGRESS, "setIndeterminate", endless);
            if (!endless) {
                v.number(PROGRESS, "setMax", max);
                v.number(PROGRESS, "setProgress", extras.getInt(Notification.EXTRA_PROGRESS));
            }
        }
        final boolean time = n.when != 0 && extras.getBoolean(Notification.EXTRA_SHOW_WHEN, true);
        final boolean counter = extras.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER);
        if (time && counter) {
            v.show(CHRONOMETER, true);
            v.number(CHRONOMETER, "setBase", n.when + SystemClock.elapsedRealtime() - System.currentTimeMillis());
            v.bool(CHRONOMETER, "setStarted", true);
        } else {
            v.show(TIME, time);
            if (time) v.number(TIME, "setTime", n.when);
        }
        return v.show(LINE3, line != null || info != null).show(DIVIDER, line != null || info != null);
    }

    // number that KitKat status bar load from app. it can not draw vector, and for split APK
    // it know only first part. so router show what KkIcons drew. no router = KitKat's own icon. if icon is not found, KitKat kill the app ("Couldn't create icon")
    private static int smallIcon(Context context, Notification n) {
        final int drawn = KkIcons.number(context, n);
        if (drawn != 0) return drawn;
        final Icon icon = n.getSmallIcon();
        if (icon != null && icon.getType() == Icon.TYPE_RESOURCE && context != null
                && (icon.getResId() >>> 24) == 0x7f && context.getApplicationInfo().splitSourceDirs == null) {
            try {
                final TypedValue value = new TypedValue();
                context.getResources().getValue(icon.getResId(), value, true);
                if (value.string != null && !value.string.toString().endsWith(".xml")) return icon.getResId();
            } catch (Resources.NotFoundException e) {
                // below
            }
        }
        if (n.extras != null && n.extras.getParcelable(Notification.EXTRA_MEDIA_SESSION) != null) return android.R.drawable.ic_media_play;
        switch (n.category != null ? n.category : "") {
            case Notification.CATEGORY_PROGRESS: return android.R.drawable.stat_sys_download;
            case Notification.CATEGORY_CALL: return android.R.drawable.stat_sys_phone_call;
            case Notification.CATEGORY_TRANSPORT: return android.R.drawable.ic_media_play;
            case Notification.CATEGORY_ERROR: return android.R.drawable.stat_notify_error;
            default: return android.R.drawable.stat_notify_chat;
        }
    }

    // picture of sender, or small icon of app in white on its colour
    private static Bitmap largeIcon(Context context, Notification n) {
        if (context == null) return null;
        final int size = (int) (64 * context.getResources().getDisplayMetrics().density);
        final Bitmap b = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        final Canvas canvas = new Canvas(b);
        try {
            Drawable d = n.getLargeIcon() != null ? n.getLargeIcon().loadDrawable(context) : null;
            if (d != null) {
                d.setBounds(0, 0, size, size);
            } else {
                d = n.getSmallIcon() != null ? n.getSmallIcon().loadDrawable(context) : null;
                if (d == null) return null;
                canvas.drawColor(n.color != 0 ? n.color | 0xff000000 : 0xff607d8b);
                d = d.mutate();
                d.setColorFilter(0xffffffff, PorterDuff.Mode.SRC_IN);
                d.setBounds(size / 4, size / 4, size * 3 / 4, size * 3 / 4);
            }
            d.draw(canvas);
            return b;
        } catch (RuntimeException e) {
            Log.w(KkServices.TAG, "notification picture", e);
            return null;
        }
    }

    // must fit in one binder message, as bitmap that KitKat can read
    private static Bitmap scaled(Bitmap b, int width, int height) {
        if (b == null) return null;
        if (b.getConfig() != Bitmap.Config.ARGB_8888) b = b.copy(Bitmap.Config.ARGB_8888, false);
        if (b == null) return null;
        final float f = Math.min((float) width / b.getWidth(), (float) height / b.getHeight());
        return f >= 1 ? b : Bitmap.createScaledBitmap(b, Math.max(1, (int) (b.getWidth() * f)),
                Math.max(1, (int) (b.getHeight() * f)), true);
    }

    // KitKat RemoteViews: layout of its framework + changes to it
    private static final class Views {
        private interface Change { void write(Parcel p); }

        private final int mLayout;
        private final ArrayList<Change> mChanges = new ArrayList<>();
        private final ArrayList<Bitmap> mBitmaps = new ArrayList<>();

        Views(int layout) { mLayout = layout; }

        private Views set(int id, String method, int type, Change value) {
            mChanges.add(p -> {
                p.writeInt(2);  // ReflectionAction
                p.writeInt(id);
                p.writeString(method);
                p.writeInt(type);
                value.write(p);
            });
            return this;
        }

        Views show(int id, boolean show) { return number(id, "setVisibility", show ? VISIBLE : GONE); }

        Views number(int id, String method, int v) { return set(id, method, 4, p -> p.writeInt(v)); }

        Views number(int id, String method, long v) { return set(id, method, 5, p -> p.writeLong(v)); }

        Views bool(int id, String method, boolean v) { return set(id, method, 1, p -> p.writeInt(v ? 1 : 0)); }

        Views text(int id, CharSequence v) {
            return set(id, "setText", 10, p -> TextUtils.writeToParcel(v, p, 0));
        }

        Views bitmap(int id, Bitmap b) {
            final int index = mBitmaps.size();
            mBitmaps.add(b);
            mChanges.add(p -> {
                p.writeInt(12);  // BitmapReflectionAction
                p.writeInt(id);
                p.writeString("setImageBitmap");
                p.writeInt(index);
            });
            return this;
        }

        Views click(int id, PendingIntent intent) {
            mChanges.add(p -> {
                p.writeInt(1);  // SetOnClickPendingIntent
                p.writeInt(id);
                opt(p, intent);
            });
            return this;
        }

        // remove everything inside a view
        Views clear(int id) {
            mChanges.add(p -> {
                p.writeInt(4);  // ViewGroupAction
                p.writeInt(id);
                p.writeInt(0);  // no child = remove all
            });
            return this;
        }

        Views add(int id, Views child) {
            mChanges.add(p -> {
                p.writeInt(4);  // ViewGroupAction
                p.writeInt(id);
                p.writeInt(1);
                child.write(p, false);
            });
            return this;
        }

        void write(Parcel p, boolean root) {
            p.writeInt(0);  // one layout for both directions
            if (root) {
                p.writeInt(mBitmaps.size());
                for (Bitmap b : mBitmaps) b.writeToParcel(p, 0);
            }
            p.writeString("android");
            p.writeInt(mLayout);
            p.writeInt(0);
            p.writeInt(mChanges.size());
            for (Change c : mChanges) c.write(p);
        }
    }
}
