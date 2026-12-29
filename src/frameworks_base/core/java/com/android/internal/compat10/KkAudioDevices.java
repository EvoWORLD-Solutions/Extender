package com.android.internal.compat10;

import android.app.ActivityThread;
import android.app.Application;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Handler;
import android.util.Log;

/**
 * KitKat audio policy never call back when headset, HDMI, Bluetooth or USB sound device come or go. so Android 10
 * AudioDeviceCallback and OnAudioPortUpdateListener were silent. but KitKat send broadcast: on each one
 * AudioPortEventHandler read device list again (made from KitKat connection state, patch_audio.py) and tell its listeners
 * @hide
 */
public final class KkAudioDevices {
    private static final String[] ACTIONS = {
        Intent.ACTION_HEADSET_PLUG,
        "android.media.action.HDMI_AUDIO_PLUG",
        "android.media.action.ANALOG_AUDIO_DOCK_PLUG",
        "android.media.action.DIGITAL_AUDIO_DOCK_PLUG",
        "android.media.action.USB_AUDIO_ACCESSORY_PLUG",
        "android.media.action.USB_AUDIO_DEVICE_PLUG",
        "android.bluetooth.a2dp.profile.action.CONNECTION_STATE_CHANGED",
        "android.bluetooth.headset.profile.action.CONNECTION_STATE_CHANGED",
    };
    // KitKat audio service send broadcast right after state change. wait a little to be safe
    private static final long SETTLE_MS = 200;

    private KkAudioDevices() {}

    // AudioPortEventHandler.init() call this once per process. message = its "port list updated" event
    public static void watch(final Handler handler, final int message) {
        handler.post(new Runnable() {
            int mTries;

            @Override public void run() {
                final Application app = ActivityThread.currentApplication();
                if (app == null) {  // too early in process start
                    if (++mTries < 60) handler.postDelayed(this, 1000);
                    return;
                }
                final IntentFilter filter = new IntentFilter();
                for (String a : ACTIONS) filter.addAction(a);
                try {
                    app.registerReceiver(new BroadcastReceiver() {
                        @Override public void onReceive(Context c, Intent i) {
                            if (isInitialStickyBroadcast()) return;
                            Log.i(KkServices.TAG, "sound devices changed: " + i.getAction());
                            handler.removeMessages(message);
                            handler.sendEmptyMessageDelayed(message, SETTLE_MS);
                        }
                    }, filter, null, handler);
                } catch (RuntimeException e) {
                    Log.w(KkServices.TAG, "sound device changes not watched: " + e);
                }
            }
        });
    }
}
