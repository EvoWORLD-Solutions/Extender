package com.compat10.hello;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.os.Handler;
import android.util.Log;

// am start ... -e notify 1: one notification with two buttons, updated twice. must be still two buttons (phone/test_buttons.sh)
final class NotifyTest {
    static void start(Context c) {
        final NotificationManager m = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
        m.createNotificationChannel(new NotificationChannel("test", "test", NotificationManager.IMPORTANCE_HIGH));
        final PendingIntent open = PendingIntent.getActivity(c, 0, new Intent(c, MainActivity.class), 0);
        for (int i = 1; i <= 3; i++) {
            final int n = i;
            new Handler().postDelayed(() -> {
                m.notify(77, new Notification.Builder(c, "test").setSmallIcon(R.drawable.icon).setContentTitle("BTNTEST " + n)
                        .setContentText("BTNTEST").setPriority(Notification.PRIORITY_MAX).setOnlyAlertOnce(true)
                        .addAction(new Notification.Action.Builder(null, "BTNONE", open).build())
                        .addAction(new Notification.Action.Builder(null, "BTNTWO", open).build()).build());
                Log.i("compat10hello", "notify: update " + n);
            }, i * 1000);
        }
    }
}
