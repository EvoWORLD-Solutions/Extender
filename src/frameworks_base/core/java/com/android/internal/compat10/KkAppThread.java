package com.android.internal.compat10;

import android.app.ActivityManager;
import android.app.ActivityThread;
import android.app.IApplicationThread;
import android.app.IInstrumentationWatcher;
import android.app.ResultInfo;
import android.app.ServiceStartArgs;
import android.app.servertransaction.ActivityConfigurationChangeItem;
import android.app.servertransaction.ActivityLifecycleItem;
import android.app.servertransaction.ActivityRelaunchItem;
import android.app.servertransaction.ActivityResultItem;
import android.app.servertransaction.ClientTransaction;
import android.app.servertransaction.ClientTransactionItem;
import android.app.servertransaction.ConfigurationChangeItem;
import android.app.servertransaction.DestroyActivityItem;
import android.app.servertransaction.LaunchActivityItem;
import android.app.servertransaction.NewIntentItem;
import android.app.servertransaction.PauseActivityItem;
import android.app.servertransaction.ResumeActivityItem;
import android.app.servertransaction.StopActivityItem;
import android.app.servertransaction.WindowVisibilityItem;
import android.content.ComponentName;
import android.content.IIntentReceiver;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.pm.ApplicationInfo;
import android.content.pm.ParceledListSlice;
import android.content.pm.ProviderInfo;
import android.content.pm.ServiceInfo;
import android.content.res.CompatibilityInfo;
import android.content.res.Configuration;
import android.net.Proxy;
import android.net.Uri;
import android.os.Binder;
import android.os.Build;
import android.os.Bundle;
import android.os.Debug;
import android.os.IBinder;
import android.os.Parcel;
import android.os.ParcelFileDescriptor;
import android.os.Process;
import android.os.RemoteException;
import android.util.ArrayMap;
import android.util.Log;
import android.util.MergedConfiguration;

import com.android.internal.content.ReferrerIntent;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * KitKat activity manager see this as IApplicationThread of app. change KitKat order (launch, pause, bind
 * service...) to Android 10 one
 * @hide
 */
final class KkAppThread extends Binder {
    private static final String DESCRIPTOR = "android.app.IApplicationThread";
    private static KkAppThread sInstance;

    private final IApplicationThread mApp;
    private final boolean mTrace = KkServices.trace();

    private KkAppThread(IApplicationThread app) {
        mApp = app;
        attachInterface(null, DESCRIPTOR);
    }

    // binder that KitKat know this process by
    static synchronized IBinder of(IApplicationThread app) {
        if (app == null) return null;
        if (sInstance == null) sInstance = new KkAppThread(app);
        return sInstance;
    }

    // replace binder of app thread, it is used as token too. others stay
    static synchronized IBinder map(IBinder b) {
        return sInstance != null && sInstance.mApp.asBinder() == b ? sInstance : b;
    }

    // index = KitKat number
    private static final int[] PROCESS_STATES = {
            ActivityManager.PROCESS_STATE_PERSISTENT, ActivityManager.PROCESS_STATE_PERSISTENT_UI,
            ActivityManager.PROCESS_STATE_TOP, ActivityManager.PROCESS_STATE_IMPORTANT_FOREGROUND,
            ActivityManager.PROCESS_STATE_IMPORTANT_BACKGROUND, ActivityManager.PROCESS_STATE_BACKUP,
            ActivityManager.PROCESS_STATE_HEAVY_WEIGHT, ActivityManager.PROCESS_STATE_SERVICE,
            ActivityManager.PROCESS_STATE_RECEIVER, ActivityManager.PROCESS_STATE_HOME,
            ActivityManager.PROCESS_STATE_LAST_ACTIVITY, ActivityManager.PROCESS_STATE_CACHED_ACTIVITY,
            ActivityManager.PROCESS_STATE_CACHED_ACTIVITY_CLIENT, ActivityManager.PROCESS_STATE_CACHED_EMPTY};

    private static int state(Parcel d) {
        final int s = d.readInt();
        return s >= 0 && s < PROCESS_STATES.length ? PROCESS_STATES[s] : ActivityManager.PROCESS_STATE_TOP;
    }

    private static List<ReferrerIntent> intents(Parcel d) {
        final ArrayList<Intent> in = d.createTypedArrayList(Intent.CREATOR);
        if (in == null) return null;
        final ArrayList<ReferrerIntent> out = new ArrayList<>(in.size());
        for (int i = 0; i < in.size(); i++) out.add(new ReferrerIntent(in.get(i), null));
        return out;
    }

    private static Intent intent(Parcel d) { return Intent.CREATOR.createFromParcel(d); }

    private static CompatibilityInfo compat(Parcel d) { return CompatibilityInfo.CREATOR.createFromParcel(d); }

    private static boolean bool(Parcel d) { return d.readInt() != 0; }

    private void run(IBinder token, ClientTransactionItem callback, ActivityLifecycleItem target)
            throws RemoteException {
        final ClientTransaction t = ClientTransaction.obtain(mApp, token);
        if (callback != null) t.addCallback(callback);
        if (target != null) t.setLifecycleStateRequest(target);
        mApp.scheduleTransaction(t);
    }

    private static boolean isResumed(IBinder token) {
        final ActivityThread thread = ActivityThread.currentActivityThread();
        final ActivityThread.ActivityClientRecord r = thread != null ? thread.getActivityClient(token) : null;
        return r != null && r.getLifecycleState() == ActivityLifecycleItem.ON_RESUME;
    }

    @Override
    protected boolean onTransact(int code, Parcel data, Parcel reply, int flags) throws RemoteException {
        if (code > LAST_CALL_TRANSACTION) return super.onTransact(code, data, reply, flags);
        data.enforceInterface(DESCRIPTOR);
        if (mTrace) Log.d(KkServices.TAG, "app thread call " + code);
        try {
            handle(code, data, reply);
        } catch (RuntimeException e) {
            // KitKat does not wait for answer. without log, error is lost
            Log.e(KkServices.TAG, "app thread call " + code + " failed", e);
        }
        return true;
    }

    private void handle(int code, Parcel d, Parcel reply) throws RemoteException {
        switch (code) {
            case 1: {  // pause
                final IBinder token = d.readStrongBinder();
                run(token, null, PauseActivityItem.obtain(bool(d), bool(d), d.readInt(), false));
                break;
            }
            case 3: {  // stop
                final IBinder token = d.readStrongBinder();
                run(token, null, StopActivityItem.obtain(bool(d), d.readInt()));
                break;
            }
            case 4: {  // window visibility
                final IBinder token = d.readStrongBinder();
                run(token, WindowVisibilityItem.obtain(bool(d)), null);
                break;
            }
            case 5: {  // resume
                final IBinder token = d.readStrongBinder();
                run(token, null, ResumeActivityItem.obtain(state(d), bool(d)));
                break;
            }
            case 6: {  // results from other activities
                final IBinder token = d.readStrongBinder();
                run(token, ActivityResultItem.obtain(d.createTypedArrayList(ResultInfo.CREATOR)), null);
                break;
            }
            case 7:
                launch(d);
                break;
            case 8: {  // new intents
                final List<ReferrerIntent> intents = intents(d);
                final IBinder token = d.readStrongBinder();
                run(token, NewIntentItem.obtain(intents, isResumed(token)), null);
                break;
            }
            case 9: {  // destroy
                final IBinder token = d.readStrongBinder();
                run(token, null, DestroyActivityItem.obtain(bool(d), d.readInt()));
                break;
            }
            case 10:  // receiver from manifest
                mApp.scheduleReceiver(intent(d), ActivityInfo.CREATOR.createFromParcel(d), compat(d), d.readInt(),
                        d.readString(), d.readBundle(), bool(d), d.readInt(), state(d));
                break;
            case 11:
                mApp.scheduleCreateService(d.readStrongBinder(), ServiceInfo.CREATOR.createFromParcel(d), compat(d),
                        state(d));
                break;
            case 12:
                mApp.scheduleStopService(d.readStrongBinder());
                break;
            case 13:
                bind(d);
                break;
            case 14:
                mApp.scheduleExit();
                break;
            case 16:
                run(null, ConfigurationChangeItem.obtain(KkDark.read(d)), null);
                break;
            case 17: {  // service start
                final IBinder token = d.readStrongBinder();
                final ServiceStartArgs args = new ServiceStartArgs(bool(d), d.readInt(), d.readInt(),
                        bool(d) ? intent(d) : null);
                mApp.scheduleServiceArgs(token, new ParceledListSlice<>(Collections.singletonList(args)));
                break;
            }
            case 18:
                mApp.updateTimeZone();
                break;
            case 19:
                mApp.processInBackground();
                break;
            case 20:
                mApp.scheduleBindService(d.readStrongBinder(), intent(d), bool(d), state(d));
                break;
            case 21:
                mApp.scheduleUnbindService(d.readStrongBinder(), intent(d));
                break;
            case 23:
                mApp.scheduleRegisteredReceiver(IIntentReceiver.Stub.asInterface(d.readStrongBinder()), intent(d),
                        d.readInt(), d.readString(), d.readBundle(), bool(d), bool(d), d.readInt(), state(d));
                break;
            case 24:
                mApp.scheduleLowMemory();
                break;
            case 25:
                run(d.readStrongBinder(), ActivityConfigurationChangeItem.obtain(new Configuration()), null);
                break;
            case 26:
                relaunch(d);
                break;
            case 27:
                mApp.scheduleSleeping(d.readStrongBinder(), bool(d));
                break;
            case 29:
                mApp.setSchedulingGroup(d.readInt());
                break;
            case 33:
                mApp.scheduleSuicide();
                break;
            case 34:
                mApp.dispatchPackageBroadcast(d.readInt(), d.readStringArray());
                break;
            case 35:
                mApp.scheduleCrash(d.readString());
                break;
            case 38:
                mApp.clearDnsCache();
                break;
            case 39: {
                final String host = d.readString();
                final String port = d.readString();
                final String exclude = d.readString();
                final String pac = d.readString();
                Proxy.setHttpProxySystemProperty(host, port, exclude, pac != null ? Uri.parse(pac) : Uri.EMPTY);
                break;
            }
            case 40:
                mApp.setCoreSettings(d.readBundle());
                break;
            case 41:
                mApp.updatePackageCompatibilityInfo(d.readString(), compat(d));
                break;
            case 42:
                mApp.scheduleTrimMemory(d.readInt());
                break;
            case 43: {  // memory statistics, only call that KitKat wait for
                final Debug.MemoryInfo info = new Debug.MemoryInfo();
                Debug.getMemoryInfo(info);
                reply.writeNoException();
                info.writeToParcel(reply, 0);
                break;
            }
            case 47:
                mApp.unstableProviderDied(d.readStrongBinder());
                break;
            case 49:
                mApp.scheduleTranslucentConversionComplete(d.readStrongBinder(), bool(d));
                break;
            case 50:
                mApp.setProcessState(state(d));
                break;
            case 51:
                mApp.scheduleInstallProvider(ProviderInfo.CREATOR.createFromParcel(d));
                break;
            default:
                KkServices.missing("IApplicationThread call " + code);
        }
    }

    private void launch(Parcel d) throws RemoteException {
        final Intent intent = intent(d);
        final IBinder token = d.readStrongBinder();
        final int ident = d.readInt();
        final ActivityInfo info = ActivityInfo.CREATOR.createFromParcel(d);
        final Configuration config = KkDark.read(d);
        final CompatibilityInfo compat = compat(d);
        final int state = state(d);
        final Bundle saved = d.readBundle();
        final List<ResultInfo> results = d.createTypedArrayList(ResultInfo.CREATOR);
        final List<ReferrerIntent> newIntents = intents(d);
        final boolean notResumed = bool(d);
        final boolean forward = bool(d);
        KkInfo.prepare(info.applicationInfo);
        run(token, LaunchActivityItem.obtain(intent, ident, info, config, new Configuration(), compat,
                null /* referrer */, null, state, saved, null, results, newIntents, forward, null, null),
                notResumed ? PauseActivityItem.obtain() : ResumeActivityItem.obtain(forward));
    }

    private void relaunch(Parcel d) throws RemoteException {
        final IBinder token = d.readStrongBinder();
        final List<ResultInfo> results = d.createTypedArrayList(ResultInfo.CREATOR);
        final List<ReferrerIntent> newIntents = intents(d);
        final int changes = d.readInt();
        final boolean notResumed = bool(d);
        Configuration config = bool(d) ? KkDark.read(d) : null;
        if (config == null) config = ActivityManager.getService().getConfiguration();
        run(token, ActivityRelaunchItem.obtain(results, newIntents, changes,
                new MergedConfiguration(config, new Configuration()), false),
                notResumed ? PauseActivityItem.obtain() : ResumeActivityItem.obtain(false));
    }

    // KitKat send these services along (package, window, alarm). isolated process can not ask for them, KitKat service
    // manager refuse. others look up when needed
    private static ArrayMap<String, IBinder> services(HashMap<?, ?> sent) {
        if (sent == null || !Process.isIsolated()) return null;
        final ArrayMap<String, IBinder> out = new ArrayMap<>();
        for (Map.Entry<?, ?> e : sent.entrySet()) {
            final String name = (String) e.getKey();
            if (e.getValue() != null) out.put(name, KkServices.wrap(name, (IBinder) e.getValue()));
        }
        return out;
    }

    private void bind(Parcel d) throws RemoteException {
        final String process = d.readString();
        final ApplicationInfo info = ApplicationInfo.CREATOR.createFromParcel(d);
        final List<ProviderInfo> providers = d.createTypedArrayList(ProviderInfo.CREATOR);
        final ComponentName test = bool(d) ? new ComponentName(d) : null;
        d.readString();  // profiler: file name, descriptor, auto stop
        if (bool(d)) android.os.FileUtils.closeQuietly(ParcelFileDescriptor.CREATOR.createFromParcel(d));
        d.readInt();
        final Bundle testArgs = d.readBundle();
        final IBinder watcher = d.readStrongBinder();
        d.readStrongBinder();  // UI automation
        final int debugMode = d.readInt();
        d.readInt();  // OpenGL trace
        final boolean restrictedBackup = bool(d);
        final boolean persistent = bool(d);
        final Configuration config = KkDark.read(d);
        final CompatibilityInfo compat = compat(d);
        final ArrayMap<String, IBinder> services = services(d.readHashMap(null));
        final Bundle coreSettings = d.readBundle();
        KkInfo.prepare(info);
        if (providers != null) {
            for (int i = 0; i < providers.size(); i++) KkInfo.prepare(providers.get(i).applicationInfo);
        }
        Log.i(KkServices.TAG, "binding " + process + " (" + info.packageName + ", target SDK "
                + info.targetSdkVersion + ")");
        mApp.bindApplication(process, info, providers, test, null, testArgs,
                IInstrumentationWatcher.Stub.asInterface(watcher), null, debugMode, false, false, restrictedBackup,
                persistent, config, compat, services, coreSettings != null ? coreSettings : new Bundle(),
                Build.UNKNOWN, null, null);
        new android.os.Handler(android.os.Looper.getMainLooper()).post(KkJobs::resume);  // after application is made
    }
}
