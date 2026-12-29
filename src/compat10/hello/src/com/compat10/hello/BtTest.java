package com.compat10.hello;

import android.bluetooth.BluetoothA2dp;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothHeadset;
import android.bluetooth.BluetoothProfile;
import android.content.Context;
import android.util.Log;

// am start -n com.compat10.hello/.MainActivity -e bt 1: Bluetooth through translator, to log (no name, no address)
final class BtTest {
    private static final String T = "compat10hello";

    static void start(Context c) {
        final BluetoothAdapter a = BluetoothAdapter.getDefaultAdapter();
        if (a == null) { Log.i(T, "bt: no adapter"); return; }
        try {
            Log.i(T, "bt: enabled " + a.isEnabled() + ", state " + a.getState() + ", bonded " + a.getBondedDevices().size()
                    + ", a2dp " + a.getProfileConnectionState(BluetoothProfile.A2DP)
                    + ", headset " + a.getProfileConnectionState(BluetoothProfile.HEADSET)
                    + ", le scanner " + (a.getBluetoothLeScanner() != null));
        } catch (Throwable t) {
            Log.i(T, "bt: adapter failed: " + t);
        }
        final BluetoothProfile.ServiceListener l = new BluetoothProfile.ServiceListener() {
            @Override public void onServiceConnected(int profile, BluetoothProfile p) {
                try {
                    final java.util.List<BluetoothDevice> d = p.getConnectedDevices();
                    String extra = "";
                    if (p instanceof BluetoothA2dp) {
                        extra = ", absolute volume " + BluetoothA2dp.class.getMethod("isAvrcpAbsoluteVolumeSupported").invoke(p)
                                + (d.isEmpty() ? "" : ", playing " + ((BluetoothA2dp) p).isA2dpPlaying(d.get(0)));
                    }
                    if (p instanceof BluetoothHeadset && !d.isEmpty()) extra = ", audio " + ((BluetoothHeadset) p).isAudioConnected(d.get(0));
                    Log.i(T, "bt: profile " + profile + " connected devices " + d.size() + extra);
                } catch (Throwable t) {
                    Log.i(T, "bt: profile " + profile + " failed: " + t);
                }
            }

            @Override public void onServiceDisconnected(int profile) { Log.i(T, "bt: profile " + profile + " gone"); }
        };
        Log.i(T, "bt: a2dp proxy " + a.getProfileProxy(c, l, BluetoothProfile.A2DP)
                + ", headset proxy " + a.getProfileProxy(c, l, BluetoothProfile.HEADSET));
    }
}
