package com.compat10.router;

import android.app.AlertDialog;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.os.Binder;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.Parcel;
import android.util.Log;
import android.view.WindowManager;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.io.FileWriter;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import de.robv.android.xposed.XposedHelpers;

// service "compat10.config" in KitKat system_server. setting of each Android 10 app that MediaTek permission manager
// can not keep (newer permission). file /data/system/compat10_config.txt, each line "package key state"
// Android 10 app ask here (KkRuntimePermissions), Config app (com.compat10.config) show and change it, KitKat installer ask if
// app is Android 10. plain call without interface token, so KitKat and Android 10 parcel are same
// first int of reply = answer, -1 = this caller is not allowed
//
// prompt is same as MediaTek one: same text, dark dialog, countdown then deny, "Do not remind again." keep the answer
final class ConfigService extends Binder {
    static final String NAME = "compat10.config";
    static final String MANAGER = "com.compat10.config";
    static final int GET = 1, SET = 2, REQUEST = 3, APPS = 4, ANDROID10 = 5, SET_SERVICE = 6, STOP = 7, STAGE = 8, APP_ID = 9, SPLASH = 10, ICON = 11;
    static final int ALLOWED = 0, DENIED = 1, ASK = 2;
    // newer permission. key = end of string id perm_* (Config app) and act_* (prompt)
    static final List<String> KEYS = Arrays.asList("storage", "media_location", "background_location", "activity", "body_sensors",
            "calendar", "accounts", "phone_numbers", "answer_calls", "receive_sms", "outgoing_calls", "voicemail", "sip", "overlay",
            "write_settings", "install_apps");

    // other setting (SET only, no prompt): background 1 = off, see Rest. root 0 = su allowed, 1 = clean
    // h264 1 = no H.264 instead of VP9 (KkVideo). statusbar 1 = always black, never see-through (KkWindow). skin 1 = app's own look (KkSkin)
    // location 0 = network position from our own service (NetworkLocation), whole phone
    static final List<String> OTHER = Arrays.asList("background", "root", "dark", "h264", "statusbar", "location", "skin");
    // setting for all Android 10 apps is under this name: "dark" 0 = app get dark theme. everyone can read it
    private static final String ALL = "android";

    private static final String TAG = "compat10router";
    private static final File FILE = new File("/data/system/compat10_config.txt");
    private static final int PROMPT_SECONDS = 20;

    private final Context mContext;
    private final Router mRouter;
    private final Handler mUi;
    private final Object mPromptLock = new Object();
    private Map<String, Integer> mStates;  // "package key" -> state

    ConfigService(Context context, Router router, ClassLoader loader) {
        mContext = context;
        mRouter = router;
        Handler ui;
        try {
            ui = (Handler) XposedHelpers.findClass("com.android.server.UiThread", loader).getMethod("getHandler").invoke(null);
        } catch (Throwable t) {
            ui = new Handler(Looper.getMainLooper());
        }
        mUi = ui;
        watchRemovedApps();
    }

    // Android 10 keystore keep key by uid. KitKat tell only its own keystore when app is removed or data cleared
    // so do it here for Android 10 one. next app with same uid must not find old key
    private void watchRemovedApps() {
        final IntentFilter filter = new IntentFilter(Intent.ACTION_PACKAGE_REMOVED);
        filter.addAction(Intent.ACTION_PACKAGE_DATA_CLEARED);
        filter.addDataScheme("package");
        mContext.registerReceiver(new BroadcastReceiver() {
            @Override public void onReceive(Context context, Intent intent) {
                final int uid = intent.getIntExtra(Intent.EXTRA_UID, -1);
                if (uid < 10000) return;
                if (intent.getData() != null) {
                    Splash.removed(intent.getData().getSchemeSpecificPart(), intent.getBooleanExtra(Intent.EXTRA_REPLACING, false));
                }
                if (Intent.ACTION_PACKAGE_REMOVED.equals(intent.getAction())) {
                    if (!intent.getBooleanExtra(Intent.EXTRA_REPLACING, false) && intent.getData() != null) {
                        Splits.removed(mContext.getPackageManager(), intent.getData().getSchemeSpecificPart());
                    }
                    if (intent.getBooleanExtra(Intent.EXTRA_REPLACING, false)
                            || !intent.getBooleanExtra(Intent.EXTRA_DATA_REMOVED, false)) return;  // update keep them
                    final String[] others = mContext.getPackageManager().getPackagesForUid(uid);
                    if (others != null && others.length > 0) return;  // other app has same uid
                }
                clearKeys(uid);
            }
        }, filter, null, mUi);
    }

    private static void clearKeys(int uid) {
        final Parcel data = Parcel.obtain(), reply = Parcel.obtain();
        try {
            final IBinder keystore = (IBinder) Class.forName("android.os.ServiceManager").getMethod("checkService", String.class)
                    .invoke(null, "compat10.keystore");
            if (keystore == null) {
                Log.w(TAG, "keys of uid " + uid + " not cleared: no keystore");
                return;
            }
            data.writeInterfaceToken("android.security.keystore.IKeystoreService");
            data.writeLong(uid);
            keystore.transact(FIRST_CALL_TRANSACTION + 15, data, reply, 0);  // clear_uid
            reply.readException();
            Log.i(TAG, "keys of uid " + uid + " cleared: " + reply.readInt());  // 1 = OK
        } catch (Throwable t) {
            Log.e(TAG, "keys of uid " + uid + " not cleared", t);
        } finally {
            data.recycle();
            reply.recycle();
        }
    }

    @Override protected boolean onTransact(int code, Parcel data, Parcel reply, int flags) {
        final int uid = Binder.getCallingUid();
        final long token = Binder.clearCallingIdentity();
        try {
            switch (code) {
                case GET: {
                    final String pkg = data.readString(), key = data.readString();
                    reply.writeInt(ALL.equals(pkg) || owns(uid, pkg) || manager(uid) ? get(pkg, key) : -1);
                    return true;
                }
                case SET: {
                    final String pkg = data.readString(), key = data.readString();
                    final int state = data.readInt();
                    if (!manager(uid) || !(KEYS.contains(key) || OTHER.contains(key)) || state < ALLOWED || state > ASK || !name(pkg)) {
                        reply.writeInt(-1);
                    } else {
                        set(pkg, key, state);
                        reply.writeInt(0);
                    }
                    return true;
                }
                case REQUEST: {
                    final String pkg = data.readString(), key = data.readString();
                    if (!owns(uid, pkg) || !KEYS.contains(key)) {
                        reply.writeInt(DENIED);
                        return true;
                    }
                    final int state = get(pkg, key);
                    reply.writeInt(state == ASK ? prompt(pkg, key) : state);
                    return true;
                }
                case APPS: {
                    if (!manager(uid)) {
                        reply.writeInt(-1);
                        return true;
                    }
                    final List<String> apps = new ArrayList<String>();
                    for (ApplicationInfo info : mContext.getPackageManager().getInstalledApplications(0)) {
                        if (mRouter.isRouted(info.packageName)) apps.add(info.packageName);
                    }
                    reply.writeInt(apps.size());
                    for (String s : apps) reply.writeString(s);
                    return true;
                }
                case SET_SERVICE: {  // app service on or off, by KitKat component switch
                    final String pkg = data.readString(), cls = data.readString();
                    final boolean on = data.readInt() != 0;
                    if (!manager(uid) || !name(pkg) || cls == null) {
                        reply.writeInt(-1);
                        return true;
                    }
                    mContext.getPackageManager().setComponentEnabledSetting(new android.content.ComponentName(pkg, cls),
                            on ? PackageManager.COMPONENT_ENABLED_STATE_DEFAULT : PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                            PackageManager.DONT_KILL_APP);
                    Log.i(TAG, pkg + '/' + cls + (on ? " on" : " off"));
                    reply.writeInt(0);
                    return true;
                }
                case STOP: {  // Force stop of Config app
                    final String pkg = data.readString();
                    final boolean allowed = manager(uid) && name(pkg);
                    if (allowed) {
                        forceStop(pkg);
                        Log.i(TAG, pkg + " stopped by the Config app");
                    }
                    reply.writeInt(allowed ? 0 : -1);
                    return true;
                }
                case STAGE: {  // bundle installer of Config app: (pkg, version code, count, files: base first) -> Splits.OK or error
                    final String pkg = data.readString();
                    final int version = data.readInt(), n = data.readInt();
                    final android.os.ParcelFileDescriptor[] files = new android.os.ParcelFileDescriptor[Math.max(0, Math.min(n, 64))];
                    for (int i = 0; i < files.length; i++) files[i] = data.readFileDescriptor();
                    if (!manager(uid) || !name(pkg) || files.length < 2) {
                        for (android.os.ParcelFileDescriptor f : files) if (f != null) f.close();
                        reply.writeInt(-1);
                        return true;
                    }
                    reply.writeInt(Splits.stage(pkg, version, files));
                    return true;
                }
                case APP_ID: {  // Android 10 keystore ask which app own a key (for attestation): packages, versions, certificates
                    if (uid != 1017 && uid != 0) {
                        reply.writeInt(-1);
                        return true;
                    }
                    final PackageManager pm = mContext.getPackageManager();
                    final String[] pkgs = pm.getPackagesForUid(data.readInt());
                    final List<PackageInfo> infos = new ArrayList<PackageInfo>();
                    if (pkgs != null) for (String p : pkgs) infos.add(pm.getPackageInfo(p, PackageManager.GET_SIGNATURES));
                    reply.writeInt(infos.size());
                    for (PackageInfo i : infos) {
                        reply.writeString(i.packageName);
                        reply.writeInt(i.versionCode);
                        reply.writeInt(i.signatures != null ? i.signatures.length : 0);
                        if (i.signatures != null) for (Signature s : i.signatures) reply.writeByteArray(s.toByteArray());
                    }
                    return true;
                }
                case SPLASH:  // Android 10 give the splash it drew (Splash)
                    reply.writeInt(Splash.call(data, this, uid));
                    return true;
                case ICON:  // status bar icon, Android 10 app draw it
                    StatusIcons.call(data, reply, this, uid);
                    return true;
                case ANDROID10: {
                    reply.writeInt(mRouter.isRouted(data.readString()) ? 1 : 0);
                    return true;
                }
                default:
                    return false;
            }
        } catch (Throwable t) {
            Log.e(TAG, "config call " + code + " failed", t);
            reply.writeInt(-1);
            return true;
        } finally {
            Binder.restoreCallingIdentity(token);
        }
    }

    private void forceStop(String pkg) throws Exception {
        final Object am = mContext.getSystemService(Context.ACTIVITY_SERVICE);
        am.getClass().getMethod("forceStopPackage", String.class).invoke(am, pkg);
    }

    // user swiped app out of recents (Router.hookRecents, activity manager lock held). stop it if background is off
    void taskRemoved(final String pkg) {
        if (get(pkg, "background") != DENIED) return;
        mUi.post(new Runnable() {  // not inside activity manager lock and its task loop
            @Override public void run() {
                try {
                    forceStop(pkg);
                    Log.i(TAG, pkg + " stopped: removed from recents, background off");
                } catch (Throwable t) {
                    Log.e(TAG, pkg + " not stopped", t);
                }
            }
        });
    }

    Handler handler() {
        return mUi;
    }

    static boolean name(String pkg) {
        return pkg != null && pkg.matches("[A-Za-z0-9_.]+");
    }

    boolean owns(int uid, String pkg) {
        final String[] pkgs = mContext.getPackageManager().getPackagesForUid(uid);
        return pkg != null && pkgs != null && Arrays.asList(pkgs).contains(pkg);
    }

    private boolean manager(int uid) {
        return uid == 0 || uid == 1000 || owns(uid, MANAGER);
    }

    synchronized int get(String pkg, String key) {
        load();
        final Integer state = mStates.get(pkg + ' ' + key);
        return state != null ? state : ASK;
    }

    private synchronized void set(String pkg, String key, int state) throws IOException {
        load();
        final Map<String, Integer> next = new HashMap<String, Integer>(mStates);
        next.put(pkg + ' ' + key, state);
        final File tmp = new File(FILE.getPath() + ".new");
        final FileWriter out = new FileWriter(tmp);
        try {
            for (Map.Entry<String, Integer> e : next.entrySet()) out.write(e.getKey() + ' ' + e.getValue() + '\n');
        } finally {
            out.close();
        }
        if (!tmp.renameTo(FILE)) throw new IOException("cannot replace " + FILE);
        mStates = next;
        Log.i(TAG, pkg + ' ' + key + " is now " + state);
        if ("root".equals(key)) writeSu();
        if ("location".equals(key)) NetworkLocation.apply();
    }

    // uid of "su allowed" app for Android 10 zygote (Compat10MountSu). inside the tree it is /data/system
    private static final File SU = new File("/data/compat10/data/system/compat10_su.txt");

    synchronized void writeSu() {
        load();
        final StringBuilder out = new StringBuilder();
        for (Map.Entry<String, Integer> e : mStates.entrySet()) {
            if (!e.getKey().endsWith(" root") || e.getValue() != ALLOWED) continue;
            final String pkg = e.getKey().substring(0, e.getKey().length() - 5);
            try {
                out.append(mContext.getPackageManager().getApplicationInfo(pkg, 0).uid).append('\n');
            } catch (PackageManager.NameNotFoundException ignored) {
            }
        }
        try {
            final File tmp = new File(SU.getPath() + ".new");
            final FileWriter w = new FileWriter(tmp);
            try {
                w.write(out.toString());
            } finally {
                w.close();
            }
            tmp.setReadable(true, false);
            if (!tmp.renameTo(SU)) throw new IOException("cannot replace " + SU);
        } catch (IOException e) {
            Log.e(TAG, "su list not written", e);
        }
    }

    private void load() {
        if (mStates != null) return;
        mStates = new HashMap<String, Integer>();
        if (!FILE.exists()) return;
        try {
            final BufferedReader in = new BufferedReader(new FileReader(FILE));
            try {
                for (String s; (s = in.readLine()) != null; ) {
                    final String[] parts = s.trim().split(" ");
                    if (parts.length == 3) mStates.put(parts[0] + ' ' + parts[1], Integer.parseInt(parts[2]));
                }
            } finally {
                in.close();
            }
        } catch (Exception e) {
            Log.e(TAG, "cannot read " + FILE, e);
        }
    }

    // prompt like MediaTek on KitKat UI thread. binder thread of caller wait for answer. one at a time
    private int prompt(final String pkg, final String key) throws InterruptedException {
        synchronized (mPromptLock) {
            final int[] answer = {DENIED};
            final boolean[] keep = {false};
            final CountDownLatch done = new CountDownLatch(1);
            mUi.post(new Runnable() {
                @Override public void run() {
                    try {
                        show(pkg, key, answer, keep, done);
                    } catch (Throwable t) {
                        Log.e(TAG, "no prompt for " + pkg + ' ' + key, t);
                        done.countDown();
                    }
                }
            });
            done.await(PROMPT_SECONDS + 5, TimeUnit.SECONDS);
            final int result;
            synchronized (answer) {
                result = answer[0];
                if (keep[0]) {
                    try {
                        set(pkg, key, result);
                    } catch (IOException e) {
                        Log.e(TAG, "answer not kept", e);
                    }
                }
            }
            Log.i(TAG, pkg + ' ' + key + (result == ALLOWED ? " allowed" : " denied") + (keep[0] ? ", kept" : ""));
            return result;
        }
    }

    private void show(String pkg, String key, final int[] answer, final boolean[] keep, final CountDownLatch done)
            throws PackageManager.NameNotFoundException {
        final Context c = mContext;
        final PackageManager pm = c.getPackageManager();
        final CharSequence label = pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0));
        final float dp = c.getResources().getDisplayMetrics().density;

        final LinearLayout box = new LinearLayout(c);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding((int) (16 * dp), (int) (12 * dp), (int) (16 * dp), (int) (8 * dp));
        final TextView message = new TextView(c);
        message.setText(String.format(InstallerScreen.text(c, "prompt_message"), label, InstallerScreen.text(c, "act_" + key)));
        message.setTextAppearance(c, android.R.style.TextAppearance_Medium);
        final TextView countdown = new TextView(c);
        countdown.setTextAppearance(c, android.R.style.TextAppearance_Medium);
        final CheckBox remember = new CheckBox(c);
        remember.setText(InstallerScreen.text(c, "prompt_dont_ask"));
        box.addView(message);
        box.addView(countdown);
        box.addView(remember);

        final DialogInterface.OnClickListener click = new DialogInterface.OnClickListener() {
            @Override public void onClick(DialogInterface dialog, int which) {
                synchronized (answer) {
                    answer[0] = which == DialogInterface.BUTTON_POSITIVE ? ALLOWED : DENIED;
                    keep[0] = remember.isChecked();
                }
                done.countDown();
            }
        };
        final AlertDialog dialog = new AlertDialog.Builder(c, AlertDialog.THEME_HOLO_DARK)
                .setIcon(android.R.drawable.ic_dialog_alert)
                .setTitle(InstallerScreen.text(c, "prompt_title"))
                .setView(box)
                .setNegativeButton(InstallerScreen.text(c, "prompt_deny"), click)
                .setPositiveButton(InstallerScreen.text(c, "prompt_allow"), click)
                .setCancelable(false)
                .create();
        dialog.getWindow().setType(WindowManager.LayoutParams.TYPE_SYSTEM_ALERT);
        dialog.show();

        final String format = InstallerScreen.text(c, "prompt_countdown");
        mUi.post(new Runnable() {
            int left = PROMPT_SECONDS;

            @Override public void run() {
                if (done.getCount() == 0) return;
                if (left <= 0) {
                    dialog.dismiss();  // answer stay "denied", nothing kept
                    done.countDown();
                    return;
                }
                countdown.setText(String.format(format, left--));
                mUi.postDelayed(this, 1000);
            }
        });
    }
}
