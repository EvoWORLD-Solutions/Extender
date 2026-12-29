package com.compat10.hello;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

public class Receiver extends BroadcastReceiver {
    static Runnable sReceived;

    @Override public void onReceive(Context context, Intent intent) {
        if (sReceived != null) sReceived.run();
    }
}
