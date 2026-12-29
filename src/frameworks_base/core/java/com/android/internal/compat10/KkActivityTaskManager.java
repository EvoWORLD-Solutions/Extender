package com.android.internal.compat10;

import android.app.ActivityManager;
import android.app.IActivityTaskManager;
import android.app.IApplicationThread;
import android.app.IRequestFinishCallback;
import android.app.ProfilerInfo;
import android.content.ComponentName;
import android.content.IIntentSender;
import android.content.Intent;
import android.content.pm.ConfigurationInfo;
import android.content.pm.ParceledListSlice;
import android.content.res.Configuration;
import android.os.Binder;
import android.os.Bundle;
import android.os.IBinder;
import android.os.PersistableBundle;
import android.os.RemoteException;
import android.text.TextUtils;

import java.util.ArrayList;
import java.util.List;

/**
 * Android 10 IActivityTaskManager (activities and tasks) on KitKat activity manager
 * @hide
 */
final class KkActivityTaskManager extends IActivityTaskManager.Default {
    private final Binder mBinder = new Binder();
    private final IBinder mRemote;

    KkActivityTaskManager(IBinder remote) { mRemote = remote; }

    @Override public IBinder asBinder() { return mBinder; }

    private KkCall call(int code) { return new KkCall(mRemote, KkActivityCalls.AM, code); }

    private void tell(int code, IBinder token) throws RemoteException {
        try (KkCall c = call(code)) { c.binder(token).send(); }
    }

    private boolean ask(int code, IBinder token) throws RemoteException {
        try (KkCall c = call(code)) { return c.binder(token).sendBool(); }
    }

    // start
    @Override public int startActivity(IApplicationThread caller, String pkg, Intent intent, String type,
            IBinder resultTo, String who, int requestCode, int flags, ProfilerInfo profiler, Bundle options)
            throws RemoteException {
        return KkActivityCalls.startActivity(mRemote, caller, pkg, intent, type, resultTo, who, requestCode, flags,
                options);
    }

    @Override public int startActivityAsUser(IApplicationThread caller, String pkg, Intent intent, String type,
            IBinder resultTo, String who, int requestCode, int flags, ProfilerInfo profiler, Bundle options,
            int userId) throws RemoteException {
        return KkActivityCalls.startActivityAsUser(mRemote, caller, pkg, intent, type, resultTo, who, requestCode,
                flags, options, userId);
    }

    @Override public int startActivities(IApplicationThread caller, String pkg, Intent[] intents, String[] types,
            IBinder resultTo, Bundle options, int userId) throws RemoteException {
        try (KkCall c = call(121)) {
            c.binder(KkAppThread.of(caller)).s(pkg);
            c.data.writeTypedArray(intents, 0);
            c.data.writeStringArray(types);
            return KkActivityCalls.startResult(
                    c.binder(resultTo).opt(KkActivityCalls.options(options)).i(userId).sendInt());
        }
    }

    @Override public int startActivityIntentSender(IApplicationThread caller, IIntentSender target,
            IBinder whitelistToken, Intent fillIn, String type, IBinder resultTo, String who, int requestCode,
            int mask, int values, Bundle options) throws RemoteException {
        try (KkCall c = call(100)) {
            return KkActivityCalls.startResult(c.binder(KkAppThread.of(caller)).binder(target.asBinder())
                    .opt(fillIn).s(type).binder(resultTo).s(who).i(requestCode).i(mask).i(values)
                    .opt(KkActivityCalls.options(options)).sendInt());
        }
    }

    // life cycle, app report it
    @Override public void activityIdle(IBinder token, Configuration config, boolean stopProfiling)
            throws RemoteException {
        try (KkCall c = call(18)) { c.binder(token).opt(KkDark.forKitKat(config)).b(stopProfiling).sendOneway(); }
    }

    @Override public void activityResumed(IBinder token) throws RemoteException { tell(39, token); }

    @Override public void activityPaused(IBinder token) throws RemoteException { tell(19, token); }

    @Override public void activityStopped(IBinder token, Bundle state, PersistableBundle persistentState,
            CharSequence description) throws RemoteException {
        try (KkCall c = call(20)) {
            c.binder(token);
            c.data.writeBundle(state);
            c.i(0);  // thumbnail
            TextUtils.writeToParcel(description, c.data, 0);
            c.sendOneway();
        }
    }

    @Override public void activityDestroyed(IBinder token) throws RemoteException {
        try (KkCall c = call(62)) { c.binder(token).sendOneway(); }
    }

    @Override public void activitySlept(IBinder token) throws RemoteException {
        try (KkCall c = call(123)) { c.binder(token).sendOneway(); }
    }

    // finish and move
    @Override public boolean finishActivity(IBinder token, int code, Intent data, int finishTask)
            throws RemoteException {
        // FINISH_TASK_WITH_ACTIVITY: closest one KitKat has. must run before this activity is gone
        if (finishTask == 2 && ask(149, token)) return true;
        try (KkCall c = call(11)) { return c.binder(token).i(code).opt(data).sendBool(); }
    }

    @Override public boolean finishActivityAffinity(IBinder token) throws RemoteException {
        return ask(149, token);
    }

    @Override public void finishSubActivity(IBinder token, String who, int requestCode) throws RemoteException {
        try (KkCall c = call(32)) { c.binder(token).s(who).i(requestCode).send(); }
    }

    // back on last activity. Android 10 ask system, and it say "finish it"
    @Override public void onBackPressedOnTaskRoot(IBinder token, IRequestFinishCallback callback)
            throws RemoteException {
        callback.requestFinish();
    }

    @Override public boolean moveActivityTaskToBack(IBinder token, boolean nonRoot) throws RemoteException {
        try (KkCall c = call(75)) { return c.binder(token).b(nonRoot).sendBool(); }
    }

    @Override public void moveTaskToFront(IApplicationThread app, String pkg, int task, int flags, Bundle options)
            throws RemoteException {
        try (KkCall c = call(24)) { c.i(task).i(flags).opt(KkActivityCalls.options(options)).send(); }
    }

    @Override public boolean shouldUpRecreateTask(IBinder token, String affinity) throws RemoteException {
        try (KkCall c = call(146)) { return c.binder(token).s(affinity).sendBool(); }
    }

    @Override public boolean navigateUpTo(IBinder token, Intent target, int resultCode, Intent resultData)
            throws RemoteException {
        try (KkCall c = call(147)) { return c.binder(token).raw(target).i(resultCode).opt(resultData).sendBool(); }
    }

    @Override public void overridePendingTransition(IBinder token, String pkg, int enter, int exit)
            throws RemoteException {
        try (KkCall c = call(101)) { c.binder(token).s(pkg).i(KkAnimations.animation(enter)).i(KkAnimations.animation(exit)).send(); }
    }

    // questions
    @Override public String getCallingPackage(IBinder token) throws RemoteException {
        try (KkCall c = call(21)) { return c.binder(token).sendString(); }
    }

    @Override public ComponentName getCallingActivity(IBinder token) throws RemoteException {
        try (KkCall c = call(22)) { return ComponentName.readFromParcel(c.binder(token).send().reply); }
    }

    @Override public int getLaunchedFromUid(IBinder token) throws RemoteException {
        try (KkCall c = call(150)) { return c.binder(token).sendInt(); }
    }

    @Override public String getLaunchedFromPackage(IBinder token) throws RemoteException {
        try (KkCall c = call(164)) { return c.binder(token).sendString(); }
    }

    @Override public int getTaskForActivity(IBinder token, boolean onlyRoot) throws RemoteException {
        try (KkCall c = call(27)) { return c.binder(token).b(onlyRoot).sendInt(); }
    }

    @Override public boolean willActivityBeVisible(IBinder token) throws RemoteException { return ask(106, token); }

    @Override public List<ActivityManager.RunningTaskInfo> getTasks(int max) throws RemoteException {
        return ActivityManager.getService().getTasks(max);
    }

    @Override public List<ActivityManager.RunningTaskInfo> getFilteredTasks(int max, int type, int mode)
            throws RemoteException {
        return getTasks(max);
    }

    @Override public ParceledListSlice getRecentTasks(int max, int flags, int userId) throws RemoteException {
        return ActivityManager.getService().getRecentTasks(max, flags, userId);
    }

    @Override public List<IBinder> getAppTasks(String pkg) { return new ArrayList<>(); }

    @Override public ConfigurationInfo getDeviceConfigurationInfo() throws RemoteException {
        try (KkCall c = call(84)) { return ConfigurationInfo.CREATOR.createFromParcel(c.send().reply); }
    }

    // window things of activity
    @Override public void setRequestedOrientation(IBinder token, int orientation) throws RemoteException {
        try (KkCall c = call(70)) { c.binder(token).i(orientation).send(); }
    }

    @Override public int getRequestedOrientation(IBinder token) throws RemoteException {
        try (KkCall c = call(71)) { return c.binder(token).sendInt(); }
    }

    @Override public boolean convertFromTranslucent(IBinder token) throws RemoteException { return ask(174, token); }

    @Override public boolean convertToTranslucent(IBinder token, Bundle options) throws RemoteException {
        return ask(175, token);
    }

    @Override public void notifyActivityDrawn(IBinder token) throws RemoteException { tell(176, token); }

    @Override public void reportActivityFullyDrawn(IBinder token, boolean restored) throws RemoteException {
        // KitKat write time in UsageStatsService.noteFullyDrawnTime with app's own identity, and want
        // UPDATE_DEVICE_STATS. then every app that call Activity.reportFullyDrawn() crash (Tinder login screen). it is only statistics
        try {
            tell(177, token);
        } catch (SecurityException e) {
            // KitKat refuse its own statistics here, Android 10 never does
        }
    }

    @Override public void setImmersive(IBinder token, boolean immersive) throws RemoteException {
        try (KkCall c = call(112)) { c.binder(token).b(immersive).send(); }
    }

    @Override public boolean isImmersive(IBinder token) throws RemoteException { return ask(111, token); }

    @Override public boolean isTopActivityImmersive() throws RemoteException {
        try (KkCall c = call(113)) { return c.sendBool(); }
    }
}
