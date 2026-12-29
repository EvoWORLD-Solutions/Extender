package com.compat10.router;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.os.Binder;
import android.os.Handler;
import android.os.SystemClock;
import android.util.Log;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;

// Android 10 app with Background switch off (compat10.config, key "background" = 1), in KitKat system_server:
// - app is in recents: nothing change. swipe it away = stop, but notification stay and it is not marked as
//   "stopped", so push can still wake it
// - not in recents: only user, its own process, KitKat side (Google push) and broadcast for this app can start it
//   other Android 10 app can not (TikTok started Instagram to ask about ads), general broadcast can not
// - when woken like this, stop it again after one minute. but never while it is visible, playing, in call or receiving
//   (KitKat importance: "perceptible" or better)
// if anything fail here, KitKat go on as without this class
final class Rest {
    private static final String TAG = "compat10router";
    private static final int PERCEPTIBLE = 2;  // ProcessList.PERCEPTIBLE_APP_ADJ
    private static final long FIRST = 60000, AGAIN = 20000, KEEP = 60000;

    private final Router mRouter;
    private final ConfigService mConfig;
    private final Context mContext;
    private final Handler mHandler;
    private final Object mAm;
    private Class<?> mAppGlobals;
    private final Map<String, Long> mKeep = new HashMap<String, Long>();       // package -> keep its notification until this time
    private final Map<String, Runnable> mChecks = new HashMap<String, Runnable>();
    private final Map<String, Long> mLogged = new HashMap<String, Long>();
    private final ThreadLocal<Integer> mCaller = new ThreadLocal<Integer>();   // who ask for service or provider

    private final ThreadLocal<Boolean> mRefused = new ThreadLocal<Boolean>();

    Rest(Router router, ConfigService config, Context context, Handler handler, Object am) {
        mRouter = router;
        mConfig = config;
        mContext = context;
        mHandler = handler;
        mAm = am;
    }

    void hook(ClassLoader loader) {
        final Class<?> am = XposedHelpers.findClass("com.android.server.am.ActivityManagerService", loader);
        mAppGlobals = XposedHelpers.findClass("android.app.AppGlobals", loader);
        final XC_MethodHook caller = new XC_MethodHook() {
            @Override protected void beforeHookedMethod(MethodHookParam param) {
                mCaller.set(Binder.getCallingUid());
            }

            @Override protected void afterHookedMethod(MethodHookParam param) {
                mCaller.remove();
                final Boolean refused = mRefused.get();
                mRefused.remove();
                // KitKat answer "!!" when process could not start, then asking app crash. no answer = no such service
                if (refused != null && param.getResult() instanceof ComponentName
                        && "!!".equals(((ComponentName) param.getResult()).getPackageName())) param.setResult(null);
            }
        };
        int found = 0;
        for (String name : new String[] {"getContentProviderImpl", "bindService", "startService"}) {
            found += XposedBridge.hookAllMethods(am, name, caller).size();
        }
        XposedHelpers.findAndHookMethod(am, "startProcessLocked", String.class, ApplicationInfo.class, boolean.class, int.class,
                String.class, ComponentName.class, boolean.class, boolean.class, boolean.class, new XC_MethodHook() {
                    @Override protected void beforeHookedMethod(MethodHookParam param) {
                        try {
                            start(param);
                        } catch (Throwable t) {
                            Log.e(TAG, "background start not checked", t);
                        }
                    }
                });
        XposedHelpers.findAndHookMethod("com.android.server.NotificationManagerService$5", loader, "onReceive", Context.class,
                Intent.class, new XC_MethodHook() {
                    @Override protected void beforeHookedMethod(MethodHookParam param) {
                        final Intent intent = (Intent) param.args[1];
                        if (intent == null || !Intent.ACTION_PACKAGE_RESTARTED.equals(intent.getAction())
                                || intent.getData() == null) return;
                        synchronized (mKeep) {
                            final Long until = mKeep.remove(intent.getData().getSchemeSpecificPart());
                            if (until != null && SystemClock.elapsedRealtime() < until) param.setResult(null);
                        }
                    }
                });
        Log.i(TAG, "background switch active, " + found + " calls watched");
    }

    private boolean off(String pkg) {
        return mRouter.isRouted(pkg) && mConfig.get(pkg, "background") == ConfigService.DENIED;
    }

    // swiped out of recents (activity manager lock held)
    void removed(final String pkg) {
        if (!off(pkg)) return;
        mHandler.post(new Runnable() {
            @Override public void run() {
                stop(pkg, "removed from recents");
            }
        });
    }

    // activity manager lock held. can this process start? null = same answer as KitKat give for crashing app
    private void start(XC_MethodHook.MethodHookParam param) {
        final ApplicationInfo info = (ApplicationInfo) param.args[1];
        final String why = (String) param.args[4];
        if (info == null || (Boolean) param.args[7] || "activity".equals(why)) return;
        final String pkg = info.packageName;
        if (!off(pkg)) return;
        final Object running = XposedHelpers.callMethod(mAm, "getProcessRecordLocked", param.args[0], info.uid, false);
        if (running != null && XposedHelpers.getObjectField(running, "thread") != null) return;
        if (inRecents(pkg)) return;
        final Integer caller = mCaller.get();
        String refused = null;
        if ("broadcast".equals(why)) {
            final Object r = broadcast((ComponentName) param.args[5]);
            final Intent intent = r == null ? null : (Intent) XposedHelpers.getObjectField(r, "intent");
            if (intent != null && intent.getPackage() == null && intent.getComponent() == null) refused = intent.getAction();
            // sent by app's own process before it was stopped (like KeepWarm). it would start app again and again
            // alarm and PendingIntent have no caller process, so they still wake it
            else if (intent != null && XposedHelpers.getObjectField(r, "callerApp") != null
                    && XposedHelpers.getIntField(r, "callingUid") == info.uid) refused = "own broadcast " + intent.getAction();
        } else if (("service".equals(why) || "content provider".equals(why)) && caller != null && caller != info.uid
                && caller >= 10000) {
            final String[] pkgs = mContext.getPackageManager().getPackagesForUid(caller);
            if (pkgs != null) for (String p : pkgs) if (mRouter.isRouted(p)) refused = why + " for " + p;
        }
        if (refused != null) {
            param.setResult(null);
            if (caller != null) mRefused.set(true);
            log(pkg, refused);
            return;
        }
        Log.i(TAG, pkg + " woken by " + why + ' ' + param.args[5]);
        check(pkg, FIRST);
    }

    private void log(String pkg, String refused) {
        final String key = pkg + ' ' + refused;
        final long now = SystemClock.elapsedRealtime();
        synchronized (mLogged) {
            final Long last = mLogged.get(key);
            if (last != null && now - last < 600000) return;
            if (mLogged.size() > 200) mLogged.clear();
            mLogged.put(key, now);
        }
        Log.i(TAG, pkg + " not started, background off: " + refused);
    }

    // broadcast (BroadcastRecord) that goes to this receiver now
    private Object broadcast(ComponentName receiver) {
        for (Object queue : (Object[]) XposedHelpers.getObjectField(mAm, "mBroadcastQueues")) {
            final List<?> ordered = (List<?>) XposedHelpers.getObjectField(queue, "mOrderedBroadcasts");
            if (ordered.isEmpty()) continue;
            final Object r = ordered.get(0);
            if (receiver != null && receiver.equals(XposedHelpers.getObjectField(r, "curComponent"))) {
                return r;
            }
        }
        return null;
    }

    private boolean inRecents(String pkg) {
        for (Object task : (List<?>) XposedHelpers.getObjectField(mAm, "mRecentTasks")) {
            ComponentName c = (ComponentName) XposedHelpers.getObjectField(task, "realActivity");
            if (c == null) {
                final Intent i = (Intent) XposedHelpers.getObjectField(task, "intent");
                if (i != null) c = i.getComponent();
            }
            if (c != null && pkg.equals(c.getPackageName())) return true;
        }
        return false;
    }

    private void check(final String pkg, long delay) {
        synchronized (mChecks) {
            final Runnable old = mChecks.get(pkg);
            if (old != null) mHandler.removeCallbacks(old);
            final Runnable next = new Runnable() {
                @Override public void run() {
                    synchronized (mChecks) {
                        if (mChecks.get(pkg) != this) return;
                        mChecks.remove(pkg);
                    }
                    try {
                        look(pkg);
                    } catch (Throwable t) {
                        Log.e(TAG, pkg + " not checked", t);
                    }
                }
            };
            mChecks.put(pkg, next);
            mHandler.postDelayed(next, delay);
        }
    }

    private void look(String pkg) {
        if (!off(pkg)) return;
        boolean busy = false;
        synchronized (mAm) {
            if (inRecents(pkg)) return;  // user opened it. swipe will stop it
            for (Object p : (List<?>) XposedHelpers.getObjectField(mAm, "mLruProcesses")) {
                final ApplicationInfo info = (ApplicationInfo) XposedHelpers.getObjectField(p, "info");
                if (info == null || !pkg.equals(info.packageName)) continue;
                if (XposedHelpers.getIntField(p, "curAdj") <= PERCEPTIBLE) busy = true;
            }
        }
        if (busy) check(pkg, AGAIN);
        else stop(pkg, "nothing left to do");
    }

    private void stop(String pkg, String why) {
        final long token = Binder.clearCallingIdentity();
        try {
            synchronized (mKeep) {
                mKeep.put(pkg, SystemClock.elapsedRealtime() + KEEP);
            }
            XposedHelpers.callMethod(mAm, "forceStopPackage", pkg, 0);
            // else KitKat hold back every broadcast, push too, until user open the app
            final Object pm = XposedHelpers.callStaticMethod(mAppGlobals, "getPackageManager");
            XposedHelpers.callMethod(pm, "setPackageStoppedState", pkg, false, 0);
            Log.i(TAG, pkg + " stopped, background off: " + why);
        } catch (Throwable t) {
            Log.e(TAG, pkg + " not stopped", t);
        } finally {
            Binder.restoreCallingIdentity(token);
        }
    }
}
