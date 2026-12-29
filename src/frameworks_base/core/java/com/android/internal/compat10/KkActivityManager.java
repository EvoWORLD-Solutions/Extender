package com.android.internal.compat10;

import android.app.ActivityManager;
import android.app.ApplicationErrorReport;
import android.app.ContentProviderHolder;
import android.app.IActivityManager;
import android.app.IApplicationThread;
import android.app.IServiceConnection;
import android.app.Notification;
import android.app.PendingIntent;
import android.app.ProfilerInfo;
import android.content.ComponentName;
import android.content.IIntentReceiver;
import android.content.IIntentSender;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.content.pm.ParceledListSlice;
import android.content.pm.UserInfo;
import android.content.res.Configuration;
import android.net.Uri;
import android.os.Binder;
import android.os.Bundle;
import android.os.Debug;
import android.os.IBinder;
import android.os.IInterface;
import android.os.Parcelable;
import android.os.RemoteException;
import android.os.UserHandle;

import java.util.ArrayList;
import java.util.List;

/**
 * Android 10 IActivityManager on KitKat one. call that KitKat does not have do nothing (IActivityManager.Default)
 * @hide
 */
final class KkActivityManager extends IActivityManager.Default {
    private final Binder mBinder = new Binder();
    private final IBinder mRemote;

    KkActivityManager(IBinder remote) { mRemote = remote; }

    @Override public IBinder asBinder() { return mBinder; }

    private KkCall call(int code) { return new KkCall(mRemote, KkActivityCalls.AM, code); }

    private static IBinder b(IInterface i) { return i != null ? i.asBinder() : null; }

    private static <T> List<T> readCounted(KkCall c, Parcelable.Creator<T> creator) {
        final ArrayList<T> list = new ArrayList<>();
        for (int n = c.reply.readInt(); n > 0; n--) list.add(creator.createFromParcel(c.reply));
        return list;
    }

    // process
    @Override public void attachApplication(IApplicationThread app, long startSeq) throws RemoteException {
        try (KkCall c = call(17)) { c.binder(KkAppThread.of(app)).send(); }
    }

    @Override public void handleApplicationCrash(IBinder app, ApplicationErrorReport.ParcelableCrashInfo info)
            throws RemoteException {
        try (KkCall c = call(2)) {
            c.binder(KkAppThread.map(app));
            info.writeToParcel(c.data, 0);
            c.send();
        }
    }

    @Override public boolean handleApplicationWtf(IBinder app, String tag, boolean system,
            ApplicationErrorReport.ParcelableCrashInfo info) throws RemoteException {
        try (KkCall c = call(102)) {
            c.binder(KkAppThread.map(app)).s(tag);
            info.writeToParcel(c.data, 0);
            return c.sendBool();
        }
    }

    @Override public Configuration getConfiguration() throws RemoteException {
        try (KkCall c = call(46)) { return KkDark.read(c.send().reply); }
    }

    @Override public void getMemoryInfo(ActivityManager.MemoryInfo out) throws RemoteException {
        try (KkCall c = call(76)) { out.readFromParcel(c.send().reply); }
    }

    @Override public void getMyMemoryState(ActivityManager.RunningAppProcessInfo out) throws RemoteException {
        try (KkCall c = call(143)) { out.readFromParcel(c.send().reply); }
    }

    @Override public List<ActivityManager.RunningAppProcessInfo> getRunningAppProcesses() throws RemoteException {
        try (KkCall c = call(83)) { return c.sendList(ActivityManager.RunningAppProcessInfo.CREATOR); }
    }

    @Override public Debug.MemoryInfo[] getProcessMemoryInfo(int[] pids) throws RemoteException {
        try (KkCall c = call(98)) {
            c.data.writeIntArray(pids);
            return c.send().reply.createTypedArray(Debug.MemoryInfo.CREATOR);
        }
    }

    @Override public void killBackgroundProcesses(String pkg, int userId) throws RemoteException {
        try (KkCall c = call(103)) { c.s(pkg).i(userId).send(); }
    }

    @Override public boolean isUserAMonkey() throws RemoteException {
        try (KkCall c = call(104)) { return c.sendBool(); }
    }

    // users and permissions
    @Override public int handleIncomingUser(int pid, int uid, int userId, boolean allowAll, boolean requireFull,
            String name, String callerPackage) throws RemoteException {
        if (userId == UserHandle.getUserId(uid)) return userId;
        try (KkCall c = call(94)) {
            return c.i(pid).i(uid).i(userId).b(allowAll).b(requireFull).s(name).s(callerPackage).sendInt();
        }
    }

    @Override public UserInfo getCurrentUser() throws RemoteException {
        try (KkCall c = call(145)) { return UserInfo.CREATOR.createFromParcel(c.send().reply); }
    }

    @Override public boolean isUserRunning(int userId, int flags) throws RemoteException {
        try (KkCall c = call(122)) { return c.i(userId).b(flags != 0).sendBool(); }
    }

    @Override public int checkPermission(String permission, int pid, int uid) throws RemoteException {
        final String kk = KkPackageManager.kitkatPermission(permission);
        if (kk == null) return PackageManager.PERMISSION_GRANTED;
        try (KkCall c = call(53)) { return KkRuntimePermissions.adjust(permission, uid, c.s(kk).i(pid).i(uid).sendInt()); }
    }

    @Override public int checkPermissionWithToken(String permission, int pid, int uid, IBinder token)
            throws RemoteException {
        return checkPermission(permission, pid, uid);
    }

    @Override public int checkUriPermission(Uri uri, int pid, int uid, int mode, int userId, IBinder token)
            throws RemoteException {
        try (KkCall c = call(54)) { return c.raw(uri).i(pid).i(uid).i(mode).sendInt(); }
    }

    @Override public void grantUriPermission(IApplicationThread caller, String pkg, Uri uri, int mode, int userId)
            throws RemoteException {
        try (KkCall c = call(55)) { c.binder(KkAppThread.of(caller)).s(pkg).raw(uri).i(mode).send(); }
    }

    @Override public void revokeUriPermission(IApplicationThread caller, String pkg, Uri uri, int mode, int userId)
            throws RemoteException {
        try (KkCall c = call(56)) { c.binder(KkAppThread.of(caller)).raw(uri).i(mode).send(); }
    }

    // activities and tasks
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

    @Override public List<ActivityManager.RunningTaskInfo> getTasks(int max) throws RemoteException {
        try (KkCall c = call(23)) {
            return readCounted(c.i(max).i(0).binder(null).send(), ActivityManager.RunningTaskInfo.CREATOR);
        }
    }

    @Override public ParceledListSlice getRecentTasks(int max, int flags, int userId) throws RemoteException {
        try (KkCall c = call(60)) {
            return new ParceledListSlice<>(
                    c.i(max).i(flags & 3).i(userId).sendList(ActivityManager.RecentTaskInfo.CREATOR));
        }
    }

    // broadcasts
    @Override public Intent registerReceiver(IApplicationThread caller, String pkg, IIntentReceiver receiver,
            IntentFilter filter, String permission, int userId, int flags) throws RemoteException {
        try (KkCall c = call(12)) {
            c.binder(KkAppThread.of(caller)).s(pkg).binder(b(receiver)).raw(filter).s(permission).i(userId);
            return c.sendOpt(Intent.CREATOR);
        }
    }

    @Override public void unregisterReceiver(IIntentReceiver receiver) throws RemoteException {
        try (KkCall c = call(13)) { c.binder(receiver.asBinder()).send(); }
    }

    @Override public int broadcastIntent(IApplicationThread caller, Intent intent, String type,
            IIntentReceiver resultTo, int resultCode, String resultData, Bundle map, String[] permissions, int appOp,
            Bundle options, boolean serialized, boolean sticky, int userId) throws RemoteException {
        try (KkCall c = call(14)) {
            c.binder(KkAppThread.of(caller)).raw(intent).s(type).binder(b(resultTo)).i(resultCode).s(resultData);
            c.data.writeBundle(map);
            c.s(permissions != null && permissions.length > 0 ? permissions[0] : null);
            return c.i(appOp).b(serialized).b(sticky).i(userId).sendInt();
        }
    }

    @Override public void unbroadcastIntent(IApplicationThread caller, Intent intent, int userId)
            throws RemoteException {
        try (KkCall c = call(15)) { c.binder(KkAppThread.of(caller)).raw(intent).i(userId).send(); }
    }

    @Override public void finishReceiver(IBinder who, int resultCode, String resultData, Bundle map, boolean abort,
            int flags) throws RemoteException {
        try (KkCall c = call(16)) {
            c.binder(KkAppThread.map(who)).i(resultCode).s(resultData);
            c.data.writeBundle(map);
            c.b(abort).sendOneway();
        }
    }

    // content providers
    @Override public ContentProviderHolder getContentProvider(IApplicationThread caller, String pkg, String name,
            int userId, boolean stable) throws RemoteException {
        try (KkCall c = call(29)) {
            final ContentProviderHolder h = c.binder(KkAppThread.of(caller)).s(name).i(userId).b(stable)
                    .sendOpt(ContentProviderHolder.CREATOR);
            if (h != null) h.provider = KkMedia.of(name, h.provider);
            return h;
        }
    }

    @Override public void publishContentProviders(IApplicationThread caller, List<ContentProviderHolder> providers)
            throws RemoteException {
        try (KkCall c = call(30)) {
            c.binder(KkAppThread.of(caller));
            c.data.writeTypedList(providers);
            c.send();
        }
    }

    @Override public boolean refContentProvider(IBinder connection, int stable, int unstable)
            throws RemoteException {
        try (KkCall c = call(31)) { return c.binder(connection).i(stable).i(unstable).sendBool(); }
    }

    @Override public void removeContentProvider(IBinder connection, boolean stable) throws RemoteException {
        try (KkCall c = call(69)) { c.binder(connection).b(stable).send(); }
    }

    @Override public void unstableProviderDied(IBinder connection) throws RemoteException {
        try (KkCall c = call(151)) { c.binder(connection).send(); }
    }

    @Override public String getProviderMimeType(Uri uri, int userId) throws RemoteException {
        try (KkCall c = call(115)) { return c.raw(uri).i(userId).sendString(); }
    }

    // services
    @Override public ComponentName startService(IApplicationThread caller, Intent service, String type,
            boolean requireForeground, String pkg, int userId) throws RemoteException {
        try (KkCall c = call(34)) {
            return ComponentName.readFromParcel(
                    c.binder(KkAppThread.of(caller)).raw(service).s(type).i(userId).send().reply);
        }
    }

    @Override public int stopService(IApplicationThread caller, Intent service, String type, int userId)
            throws RemoteException {
        try (KkCall c = call(35)) {
            return c.binder(KkAppThread.of(caller)).raw(service).s(type).i(userId).sendInt();
        }
    }

    @Override public boolean stopServiceToken(ComponentName name, IBinder token, int startId)
            throws RemoteException {
        try (KkCall c = call(48)) {
            ComponentName.writeToParcel(name, c.data);
            return c.binder(token).i(startId).sendBool();
        }
    }

    @Override public int bindService(IApplicationThread caller, IBinder token, Intent service, String type,
            IServiceConnection connection, int flags, String pkg, int userId) throws RemoteException {
        try (KkCall c = call(36)) {
            // only first eight flags mean same on KitKat
            return c.binder(KkAppThread.of(caller)).binder(token).raw(service).s(type)
                    .binder(connection.asBinder()).i(flags & 0xff).i(userId).sendInt();
        }
    }

    @Override public int bindIsolatedService(IApplicationThread caller, IBinder token, Intent service, String type,
            IServiceConnection connection, int flags, String instance, String pkg, int userId)
            throws RemoteException {
        return bindService(caller, token, KkInstances.pick(service, instance, connection.asBinder(), userId), type,
                connection, flags, pkg, userId);
    }

    @Override public boolean unbindService(IServiceConnection connection) throws RemoteException {
        KkInstances.release(connection.asBinder());
        try (KkCall c = call(37)) { return c.binder(connection.asBinder()).sendBool(); }
    }

    @Override public void publishService(IBinder token, Intent intent, IBinder service) throws RemoteException {
        try (KkCall c = call(38)) { c.binder(token).raw(intent).binder(service).send(); }
    }

    @Override public void unbindFinished(IBinder token, Intent service, boolean doRebind) throws RemoteException {
        try (KkCall c = call(72)) { c.binder(token).raw(service).b(doRebind).send(); }
    }

    @Override public void serviceDoneExecuting(IBinder token, int type, int startId, int res)
            throws RemoteException {
        try (KkCall c = call(61)) { c.binder(token).i(type).i(startId).i(res).sendOneway(); }
    }

    @Override public IBinder peekService(Intent service, String type, String pkg) throws RemoteException {
        try (KkCall c = call(85)) { return c.raw(service).s(type).send().reply.readStrongBinder(); }
    }

    @Override public List<ActivityManager.RunningServiceInfo> getServices(int max, int flags)
            throws RemoteException {
        try (KkCall c = call(81)) {
            return readCounted(c.i(max).i(flags).send(), ActivityManager.RunningServiceInfo.CREATOR);
        }
    }

    private final KkLimit mForeground = new KkLimit();
    private final android.util.ArrayMap<IBinder, Integer> mForegroundIds = new android.util.ArrayMap<>();

    @Override public void setServiceForeground(ComponentName name, IBinder token, int id, Notification notification,
            int flags, int type) throws RemoteException {
        synchronized (mForeground) {
            final Integer old = mForegroundIds.get(token);
            if (notification == null || id == 0) {  // not in foreground any more
                if (old != null && (flags & 1 /* STOP_FOREGROUND_REMOVE */) == 0) mForeground.flush(token);
                mForeground.drop(token);
                mForegroundIds.remove(token);
                if (old != null && (flags & 1) != 0) KkNotification.forget(null, old);
                foreground(name, token, id, notification, flags);
                return;
            }
            if (old == null || old != id) mForeground.drop(token);
            if (mForegroundIds.size() > 50) mForegroundIds.clear();
            mForegroundIds.put(token, id);
            final Notification copy = notification.clone();
            mForeground.send(token, () -> foreground(name, token, id, copy, flags));
        }
    }

    private void foreground(ComponentName name, IBinder token, int id, Notification notification, int flags)
            throws RemoteException {
        try (KkCall c = call(74)) {
            ComponentName.writeToParcel(name, c.data);
            c.binder(token).i(id).i(notification != null ? 1 : 0);
            if (notification != null) KkNotification.write(notification, c.data, null, id);
            c.b((flags & 1 /* STOP_FOREGROUND_REMOVE */) != 0).send();
        }
    }

    // pending intents
    @Override public IIntentSender getIntentSender(int type, String pkg, IBinder token, String who, int requestCode,
            Intent[] intents, String[] types, int flags, Bundle options, int userId) throws RemoteException {
        try (KkCall c = call(63)) {
            c.i(type == 5 /* foreground service */ ? 4 /* service */ : type).s(pkg).binder(token).s(who)
                    .i(requestCode);
            if (intents != null) {
                c.i(1);
                c.data.writeTypedArray(intents, 0);
                c.data.writeStringArray(types);
            } else {
                c.i(0);
            }
            c.i(flags & ~PendingIntent.FLAG_IMMUTABLE).opt(KkActivityCalls.options(options)).i(userId);
            return IIntentSender.Stub.asInterface(c.send().reply.readStrongBinder());
        }
    }

    @Override public int sendIntentSender(IIntentSender target, IBinder whitelistToken, int code, Intent intent,
            String type, IIntentReceiver finished, String permission, Bundle options) throws RemoteException {
        try (KkCall c = new KkCall(target.asBinder(), "android.content.IIntentSender", 1)) {
            return c.i(code).opt(intent).s(type).binder(b(finished)).s(permission).sendInt();
        }
    }

    @Override public void cancelIntentSender(IIntentSender sender) throws RemoteException {
        try (KkCall c = call(64)) { c.binder(sender.asBinder()).send(); }
    }

    @Override public String getPackageForIntentSender(IIntentSender sender) throws RemoteException {
        try (KkCall c = call(65)) { return c.binder(sender.asBinder()).sendString(); }
    }

    @Override public int getUidForIntentSender(IIntentSender sender) throws RemoteException {
        try (KkCall c = call(93)) { return c.binder(sender.asBinder()).sendInt(); }
    }

    @Override public boolean isIntentSenderTargetedToPackage(IIntentSender sender) throws RemoteException {
        try (KkCall c = call(135)) { return c.binder(sender.asBinder()).sendBool(); }
    }

    @Override public boolean isIntentSenderAnActivity(IIntentSender sender) throws RemoteException {
        try (KkCall c = call(152)) { return c.binder(sender.asBinder()).sendBool(); }
    }
}
