package com.android.internal.compat10;

import android.app.ActivityThread;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.BatteryManager;
import android.os.BatteryProperty;
import android.os.Binder;
import android.os.IBatteryPropertiesRegistrar;
import android.os.IBinder;

import com.android.internal.app.IBatteryStats;

// KitKat has no call for battery level. its battery broadcast is always there, take answer from it
final class KkBattery {
    private KkBattery() {}

    private static Intent state() {
        final Context app = ActivityThread.currentApplication();
        return app != null ? app.registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED)) : null;
    }

    static final class Properties extends IBatteryPropertiesRegistrar.Default {
        private final Binder mBinder = new Binder();

        @Override public IBinder asBinder() { return mBinder; }

        // 0 = value is in prop, else not supported
        @Override public int getProperty(int id, BatteryProperty prop) {
            final Intent i = state();
            if (i == null) return -1;
            switch (id) {
                case BatteryManager.BATTERY_PROPERTY_CAPACITY:
                    prop.setLong(i.getIntExtra(BatteryManager.EXTRA_LEVEL, 0) * 100L
                            / Math.max(1, i.getIntExtra(BatteryManager.EXTRA_SCALE, 100)));
                    return 0;
                case BatteryManager.BATTERY_PROPERTY_STATUS:
                    prop.setLong(i.getIntExtra(BatteryManager.EXTRA_STATUS, BatteryManager.BATTERY_STATUS_UNKNOWN));
                    return 0;
                default:
                    return -1;
            }
        }
    }

    static final class Stats extends IBatteryStats.Default {
        private final Binder mBinder = new Binder();

        @Override public IBinder asBinder() { return mBinder; }

        @Override public boolean isCharging() {
            final Intent i = state();
            return i != null && i.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0;
        }

        @Override public long computeBatteryTimeRemaining() { return -1; }

        @Override public long computeChargeTimeRemaining() { return -1; }
    }
}
