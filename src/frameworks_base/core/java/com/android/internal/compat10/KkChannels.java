package com.android.internal.compat10;

import android.app.ActivityThread;
import android.app.Application;
import android.app.NotificationChannel;
import android.app.NotificationChannelGroup;
import android.os.Parcel;
import android.util.ArrayMap;
import android.util.AtomicFile;
import android.util.Log;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/**
 * notification channels of app. KitKat has none, so keep them in file in app folder
 * @hide
 */
final class KkChannels {
    private static final ArrayMap<String, NotificationChannel> sChannels = new ArrayMap<>();
    private static final ArrayMap<String, NotificationChannelGroup> sGroups = new ArrayMap<>();
    private static long sRead = -1;

    private KkChannels() {}

    private static File file() {
        final Application app = ActivityThread.currentApplication();
        return app != null ? new File(app.getNoBackupFilesDir(), "compat10_channels") : null;
    }

    // other process of app can have written the file
    private static void load() {
        final File f = file();
        if (f == null || !f.exists() || f.lastModified() == sRead) return;
        sRead = f.lastModified();
        final Parcel p = Parcel.obtain();
        try {
            final byte[] data = new AtomicFile(f).readFully();
            p.unmarshall(data, 0, data.length);
            p.setDataPosition(0);
            final List<NotificationChannel> channels = p.createTypedArrayList(NotificationChannel.CREATOR);
            final List<NotificationChannelGroup> groups = p.createTypedArrayList(NotificationChannelGroup.CREATOR);
            sChannels.clear();
            sGroups.clear();
            for (NotificationChannel c : channels) sChannels.put(c.getId(), c);
            for (NotificationChannelGroup g : groups) sGroups.put(g.getId(), g);
        } catch (IOException | RuntimeException e) {
            Log.w(KkServices.TAG, "notification channels not readable", e);
        } finally {
            p.recycle();
        }
    }

    private static void save() {
        final File f = file();
        if (f == null) return;
        final Parcel p = Parcel.obtain();
        final AtomicFile a = new AtomicFile(f);
        FileOutputStream out = null;
        try {
            p.writeTypedList(new ArrayList<>(sChannels.values()));
            p.writeTypedList(new ArrayList<>(sGroups.values()));
            out = a.startWrite();
            out.write(p.marshall());
            a.finishWrite(out);
            sRead = f.lastModified();
        } catch (IOException e) {
            a.failWrite(out);
            Log.w(KkServices.TAG, "notification channels not saved", e);
        } finally {
            p.recycle();
        }
    }

    static synchronized void add(List<NotificationChannel> list) {
        load();
        for (NotificationChannel c : list) sChannels.put(c.getId(), c);
        save();
    }

    static synchronized void addGroups(List<NotificationChannelGroup> list) {
        load();
        for (NotificationChannelGroup g : list) sGroups.put(g.getId(), g);
        save();
    }

    static synchronized NotificationChannel get(String id) {
        load();
        return id != null ? sChannels.get(id) : null;
    }

    static synchronized NotificationChannelGroup group(String id) {
        load();
        return sGroups.get(id);
    }

    static synchronized List<NotificationChannel> all() {
        load();
        return new ArrayList<>(sChannels.values());
    }

    static synchronized List<NotificationChannelGroup> allGroups() {
        load();
        return new ArrayList<>(sGroups.values());
    }

    static synchronized void remove(String id) {
        load();
        if (sChannels.remove(id) != null) save();
    }

    static synchronized void removeGroup(String id) {
        load();
        sGroups.remove(id);
        for (int i = sChannels.size() - 1; i >= 0; i--) {
            if (id.equals(sChannels.valueAt(i).getGroup())) sChannels.removeAt(i);
        }
        save();
    }
}
