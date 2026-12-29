package com.compat10.hello;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.ServiceConnection;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.content.res.Configuration;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.Message;
import android.os.Messenger;
import android.os.Process;
import android.os.RemoteException;
import android.provider.Settings;
import android.util.Log;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.DataInputStream;
import java.io.DataOutputStream;

// show which Android run it, check basic connection to system. every line goes to logcat too
public class MainActivity extends Activity {
    private final Handler mHandler = new Handler(Looper.getMainLooper());
    private TextView mLog;
    private int mClicks;
    private ServiceConnection mConnection;
    private BroadcastReceiver mBattery;

    private interface Check {
        Object run() throws Throwable;
    }

    private void line(String s) {
        Log.i(App.TAG, s);
        mLog.append(s + "\n");
    }

    private void check(String name, Check c) {
        try {
            line("OK  " + name + ": " + c.run());
        } catch (Throwable t) {
            Log.w(App.TAG, name, t);
            line("FAILED  " + name + ": " + t);
        }
    }

    @Override public void onRequestPermissionsResult(int code, String[] names, int[] results) {
        for (int i = 0; i < names.length; i++) {
            Log.i("compat10hello", "answer: " + names[i] + " " + results[i] + ", now " + checkSelfPermission(names[i]));
        }
    }

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        if (getIntent().getStringExtra("keystore") != null) KeyTest.start(this);
        if (getIntent().getStringExtra("gms") != null) GmsTest.start(this);
        if (getIntent().getStringExtra("bt") != null) BtTest.start(this);
        if (getIntent().getStringExtra("nfc") != null) NfcTest.start(this);
        if (getIntent().getStringExtra("leaks") != null) LeakTest.start(this);  // am start ... -e leaks 1: list root/Xposed/property/env leaks
        if (getIntent().getStringExtra("notify") != null) NotifyTest.start(this);
        // am start ... -e audiodev 1: log sound device come and go (plug headset in and out)
        if (getIntent().getStringExtra("audiodev") != null) {
            ((android.media.AudioManager) getSystemService(AUDIO_SERVICE)).registerAudioDeviceCallback(
                    new android.media.AudioDeviceCallback() {
                        @Override public void onAudioDevicesAdded(android.media.AudioDeviceInfo[] d) {
                            for (android.media.AudioDeviceInfo x : d) Log.i("compat10hello", "audiodev: + type " + x.getType() + (x.isSink() ? " out" : " in"));
                        }
                        @Override public void onAudioDevicesRemoved(android.media.AudioDeviceInfo[] d) {
                            for (android.media.AudioDeviceInfo x : d) Log.i("compat10hello", "audiodev: - type " + x.getType() + (x.isSink() ? " out" : " in"));
                        }
                    }, null);
        }  // am start ... -e keystore 1, log only
        // root check, same way as detector: am start ... -e rootcheck 1, log only
        if (getIntent().getStringExtra("rootcheck") != null) {
            final String T = "compat10hello";
            for (String p : new String[] {"eu.chainfire.supersu", "de.robv.android.xposed.installer", "com.ceco.kitkat.gravitybox",
                    "com.compat10.router"}) {
                boolean seen;
                try {
                    getPackageManager().getPackageInfo(p, 0);
                    seen = true;
                } catch (Exception e) {
                    seen = false;
                }
                Log.i(T, "root: package " + p + (seen ? " VISIBLE" : " hidden"));
            }
            int n = 0;
            for (android.content.pm.ApplicationInfo a2 : getPackageManager().getInstalledApplications(0)) n++;
            Log.i(T, "root: " + n + " installed apps listed");
            for (String f : new String[] {"/system/xbin/su", "/system/bin/su", "/sbin/su", "/su/bin/su", "/system/app/Superuser.apk",
                    "/system/xbin/busybox", "/system/xbin/daemonsu"}) {
                Log.i(T, "root: file " + f + (new java.io.File(f).exists() ? " EXISTS" : " absent"));
            }
            Log.i(T, "root: adb_enabled " + android.provider.Settings.Global.getString(getContentResolver(), "adb_enabled"));
            for (String k : new String[] {"ro.debuggable", "ro.secure", "ro.build.tags", "ro.build.type", "ro.boot.verifiedbootstate",
                    "ro.boot.flash.locked", "ro.adb.secure"}) {
                try {
                    Log.i(T, "root: " + k + "=" + Class.forName("android.os.SystemProperties").getMethod("get", String.class).invoke(null, k));
                } catch (Exception ignored) {
                }
            }
            for (String f : new String[] {"/system/build.prop", "/default.prop", "/proc/self/mounts", "/proc/cmdline"}) {
                try (java.io.BufferedReader r = new java.io.BufferedReader(new java.io.FileReader(f))) {
                    int lines = 0;
                    final StringBuilder hits = new StringBuilder();
                    for (String l; (l = r.readLine()) != null; lines++) {
                        if (l.matches("(?i).*(supersu|superuser|magisk|xposed|/su\\b|compat10|test-keys|debuggable=1|secure=0|"
                                + "verifiedbootstate=orange|flash.locked=0|/system .*rw,).*")) hits.append(" | ").append(l);
                    }
                    Log.i(T, "root: read " + f + ": " + lines + " lines" + (hits.length() == 0 ? ", nothing suspicious" : hits));
                } catch (Exception e) {
                    Log.i(T, "root: read " + f + ": " + e.getMessage());
                }
            }
            new Thread(() -> {
                try {
                    final java.lang.Process su = Runtime.getRuntime().exec(new String[] {"su", "-c", "id"});
                    final java.io.BufferedReader r = new java.io.BufferedReader(new java.io.InputStreamReader(su.getInputStream()));
                    Log.i(T, "root: su -c id -> " + r.readLine() + ", exit " + su.waitFor());
                } catch (Exception e) {
                    Log.i(T, "root: su not runnable: " + e.getMessage());
                }
            }).start();
        }
        // runtime permission test: am start ... -e ask <permission>[,<permission>]. answer only in log
        final String asked = getIntent().getStringExtra("ask");
        final String[] ask = asked == null ? null : asked.split(",");
        if (ask != null && android.os.Build.VERSION.SDK_INT >= 23) {
            for (String p : ask) Log.i("compat10hello", "before: " + p + " " + checkSelfPermission(p));
            requestPermissions(ask, 77);
        }
        final LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(48, 48, 48, 48);
        final TextView title = new TextView(this);
        title.setTextSize(24);
        title.setText("Running on Android " + Build.VERSION.RELEASE + " (SDK " + Build.VERSION.SDK_INT + ")");
        mClicks = state != null ? state.getInt("clicks") : 0;
        final Button count = new Button(this);
        count.setText("Count: " + mClicks);
        count.setOnClickListener(v -> count.setText("Count: " + ++mClicks));
        final Button dialog = new Button(this);
        dialog.setText("Open a dialog");
        dialog.setOnClickListener(v -> new AlertDialog.Builder(this).setTitle("Hello")
                .setMessage("A dialog in an ordinary app window.").setPositiveButton("Close", null).show());
        final Button second = new Button(this);
        second.setText("Second screen");
        second.setOnClickListener(v -> startActivityForResult(
                new Intent(this, SecondActivity.class).putExtra("message", "count is " + mClicks), 1));
        mLog = new TextView(this);
        mLog.setTextIsSelectable(false);
        final ScrollView scroll = new ScrollView(this);
        scroll.addView(mLog);
        root.addView(title);
        root.addView(count);
        root.addView(dialog);
        root.addView(second);
        final Button web = new Button(this);
        web.setText("Web page");
        web.setOnClickListener(v -> startActivity(new Intent(this, WebActivity.class)));
        root.addView(web);
        root.addView(scroll);
        setContentView(root);
        if (getIntent().getStringExtra("media") != null) MediaTest.start(this, getIntent().getStringExtra("media"));  // -e media 1 (or files)
        line("activity created, saved state " + (state != null));
        if (Build.VERSION.SDK_INT < 29) line("NOT REDIRECTED: KitKat is running this app");
        checks();
    }

    private void checks() {
        // asked in manifest, KitKat does not know this library
        check("library", () -> Class.forName("org.apache.commons.codec.binary.Hex").getName());
        if (android.os.Build.VERSION.SDK_INT >= 26) check("jobs", () -> TestJob.start(this));
        check("package", () -> {
            final PackageInfo p = getPackageManager().getPackageInfo(getPackageName(), 0);
            return p.packageName + " " + p.versionName + ", target " + p.applicationInfo.targetSdkVersion + ", uid " + Process.myUid();
        });
        check("setting", () -> "brightness " + Settings.System.getInt(getContentResolver(),
                Settings.System.SCREEN_BRIGHTNESS));
        check("preferences", () -> {
            final SharedPreferences p = getSharedPreferences("test", MODE_PRIVATE);
            final int starts = p.getInt("starts", 0) + 1;
            if (!p.edit().putInt("starts", starts).commit()) throw new Exception("not saved");
            return "start number " + starts;
        });
        check("file", () -> {
            try (DataOutputStream out = new DataOutputStream(openFileOutput("test", MODE_PRIVATE))) {
                out.writeUTF("written by SDK " + Build.VERSION.SDK_INT);
            }
            try (DataInputStream in = new DataInputStream(openFileInput("test"))) {
                return in.readUTF();
            }
        });
        check("provider in second process", () -> {
            try (Cursor c = getContentResolver().query(Uri.parse("content://com.compat10.hello.data/question"), null, null,
                    null, null)) {
                final StringBuilder s = new StringBuilder();
                while (c.moveToNext()) s.append(c.getString(0)).append('=').append(c.getString(1)).append(' ');
                return s + "(own pid " + Process.myPid() + ")";
            }
        });
        check("service asked", () -> {
            mConnection = new ServiceConnection() {
                @Override public void onServiceConnected(ComponentName name, IBinder service) {
                    final Message m = Message.obtain(null, 7);
                    m.replyTo = new Messenger(new Handler(Looper.getMainLooper(), a -> {
                        line("OK  service answered from pid " + a.arg1 + ", SDK " + a.arg2);
                        return true;
                    }));
                    try {
                        new Messenger(service).send(m);
                    } catch (RemoteException e) {
                        line("FAILED  service: " + e);
                    }
                }

                @Override public void onServiceDisconnected(ComponentName name) {
                    line("service disconnected");
                }
            };
            return bindService(new Intent(this, RemoteService.class), mConnection, BIND_AUTO_CREATE);
        });
        check("broadcast sent", () -> {
            Receiver.sReceived = () -> line("OK  broadcast received");
            sendBroadcast(new Intent(this, Receiver.class));
            return "waiting";
        });
        check("battery asked", () -> {
            mBattery = new BroadcastReceiver() {
                @Override public void onReceive(Context context, Intent i) {
                    line("OK  battery " + i.getIntExtra("level", -1) + "%");
                }
            };
            registerReceiver(mBattery, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
            return "waiting";
        });
    }

    @Override protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putInt("clicks", mClicks);
        Log.i(App.TAG, "state saved");
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        line("OK  second screen answered: " + result + " " + (data != null ? data.getStringExtra("answer") : "nothing"));
    }

    @Override protected void onResume() {
        super.onResume();
        line("resumed");
    }

    @Override protected void onPause() {
        super.onPause();
        line("paused");
    }

    @Override protected void onStop() {
        super.onStop();
        line("stopped");
    }

    @Override public void onConfigurationChanged(Configuration c) {
        super.onConfigurationChanged(c);
        line("configuration changed");
    }

    @Override protected void onDestroy() {
        super.onDestroy();
        Log.i(App.TAG, "activity destroyed, finishing " + isFinishing());
        mHandler.removeCallbacksAndMessages(null);
        Receiver.sReceived = null;
        if (mConnection != null) unbindService(mConnection);
        if (mBattery != null) unregisterReceiver(mBattery);
    }
}
