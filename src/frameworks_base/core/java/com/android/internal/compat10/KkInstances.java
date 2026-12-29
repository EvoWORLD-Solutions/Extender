package com.android.internal.compat10;

import android.app.ActivityThread;
import android.content.ComponentName;
import android.content.Intent;
import android.os.IBinder;
import android.os.RemoteException;
import android.util.ArrayMap;
import android.util.ArraySet;
import android.util.Log;

/**
 * Android 10 can run one isolated service many times, each in own process. KitKat can not. Chromium browser
 * still has old numbered services (SandboxedProcessService0, 1, 2...), so each instance get one of them
 * @hide
 */
final class KkInstances {
    private static final int LIMIT = 200;

    private static final class Slot {
        String base;
        int index;
        final ArraySet<IBinder> users = new ArraySet<>();
    }

    private static final ArrayMap<String, Slot> sSlots = new ArrayMap<>();
    private static final ArrayMap<String, Integer> sLast = new ArrayMap<>();

    private KkInstances() {}

    static synchronized Intent pick(Intent service, String instance, IBinder connection, int userId)
            throws RemoteException {
        final ComponentName c = service.getComponent();
        if (instance == null || c == null || !c.getClassName().endsWith("0")) return service;
        final String cls = c.getClassName();
        final String base = cls.substring(0, cls.length() - 1);
        final String key = c.getPackageName() + '/' + base + '/' + instance;
        Slot slot = sSlots.get(key);
        if (slot == null) {
            final int index = freeIndex(c.getPackageName(), base, userId);
            if (index < 0) {
                Log.w(KkServices.TAG, "no separate process left for " + key);
                return service;
            }
            slot = new Slot();
            slot.base = c.getPackageName() + '/' + base;
            slot.index = index;
            sSlots.put(key, slot);
            sLast.put(slot.base, index);
        }
        slot.users.add(connection);
        return new Intent(service).setComponent(new ComponentName(c.getPackageName(), base + slot.index));
    }

    static synchronized void release(IBinder connection) {
        for (int i = sSlots.size() - 1; i >= 0; i--) {
            final Slot s = sSlots.valueAt(i);
            if (s.users.remove(connection) && s.users.isEmpty()) sSlots.removeAt(i);
        }
    }

    // go round. last process of a number can be still ending, so do not use it again at once
    private static int freeIndex(String pkg, String base, int userId) throws RemoteException {
        final Integer last = sLast.get(pkg + '/' + base);
        int index = last != null ? last + 1 : 0;
        for (int tries = 0; tries < LIMIT; tries++, index++) {
            if (index > 0 && ActivityThread.getPackageManager().getServiceInfo(
                    new ComponentName(pkg, base + index), 0, userId) == null) {
                index = 0;
            }
            boolean used = false;
            for (int i = 0; i < sSlots.size() && !used; i++) {
                final Slot s = sSlots.valueAt(i);
                used = s.index == index && s.base.equals(pkg + '/' + base);
            }
            if (!used) return index;
        }
        return -1;
    }
}
