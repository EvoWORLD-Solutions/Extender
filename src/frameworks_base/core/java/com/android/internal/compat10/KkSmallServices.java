package com.android.internal.compat10;

import android.app.AlarmManager;
import android.app.IAlarmCompleteListener;
import android.app.IAlarmListener;
import android.app.IAlarmManager;
import android.app.PendingIntent;
import android.content.IContentService;
import android.content.pm.UserInfo;
import android.database.IContentObserver;
import android.media.AudioAttributes;
import android.media.AudioManager;
import android.media.AudioSystem;
import android.media.IAudioFocusDispatcher;
import android.media.IAudioService;
import android.media.audiopolicy.IAudioPolicyCallback;
import android.net.Uri;
import android.os.Binder;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.IPowerManager;
import android.os.IUserManager;
import android.os.IVibratorService;
import android.os.RemoteException;
import android.os.SystemClock;
import android.os.VibrationEffect;
import android.os.WorkSource;
import android.util.ArrayMap;

import com.android.internal.app.IAppOpsCallback;
import com.android.internal.app.IAppOpsService;
import com.android.internal.os.BackgroundThread;

import java.util.Collections;
import java.util.List;

/**
 * service where most calls need only other number (KkTables). here are calls with changed arguments,
 * or new in Android 10
 * @hide
 */
final class KkSmallServices {
    private KkSmallServices() {}

    static final class Power extends IPowerManager.Default {
        private final Binder mBinder = new Binder();
        private final IBinder mRemote;

        Power(IBinder remote) { mRemote = remote; }

        @Override public IBinder asBinder() { return mBinder; }

        @Override public boolean isInteractive() throws RemoteException {
            try (KkCall c = new KkCall(mRemote, "android.os.IPowerManager", 17)) { return c.sendBool(); }
        }
    }

    static final class Alarm extends IAlarmManager.Default {
        private final Binder mBinder = new Binder();
        private final IBinder mRemote;
        private final ArrayMap<IBinder, Runnable> mListeners = new ArrayMap<>();

        Alarm(IBinder remote) { mRemote = remote; }

        @Override public IBinder asBinder() { return mBinder; }

        @Override public void set(String pkg, int type, long at, long window, long interval, int flags,
                PendingIntent operation, IAlarmListener listener, String tag, WorkSource source,
                AlarmManager.AlarmClockInfo clock) throws RemoteException {
            if (listener != null) {
                later(type, at, listener);
                return;
            }
            try (KkCall c = new KkCall(mRemote, "android.app.IAlarmManager", 1)) {
                c.i(type);
                c.data.writeLong(at);
                c.data.writeLong(window);
                c.data.writeLong(interval);
                c.opt(operation).opt(source).send();
            }
        }

        // KitKat has no listener. it work only while app run, so timer inside app is same
        private void later(int type, long at, IAlarmListener listener) {
            final long now = type <= AlarmManager.RTC ? System.currentTimeMillis() : SystemClock.elapsedRealtime();
            final IBinder key = listener.asBinder();
            final Runnable run = new Runnable() {
                @Override public void run() {
                    synchronized (mListeners) {
                        if (mListeners.get(key) != this) return;
                        mListeners.remove(key);
                    }
                    try {
                        listener.doAlarm(new IAlarmCompleteListener.Default());
                    } catch (RemoteException e) {
                        // the same process
                    }
                }
            };
            final Handler handler = BackgroundThread.getHandler();
            synchronized (mListeners) {
                final Runnable old = mListeners.put(key, run);
                if (old != null) handler.removeCallbacks(old);
            }
            handler.postDelayed(run, Math.max(0, at - now));
        }

        @Override public void remove(PendingIntent operation, IAlarmListener listener) throws RemoteException {
            if (listener != null) {
                synchronized (mListeners) {
                    final Runnable old = mListeners.remove(listener.asBinder());
                    if (old != null) BackgroundThread.getHandler().removeCallbacks(old);
                }
            }
            if (operation == null) return;
            try (KkCall c = new KkCall(mRemote, "android.app.IAlarmManager", 4)) { c.opt(operation).send(); }
        }
    }

    static final class Vibrator extends IVibratorService.Default {
        private final Binder mBinder = new Binder();
        private final IBinder mRemote;

        Vibrator(IBinder remote) { mRemote = remote; }

        @Override public IBinder asBinder() { return mBinder; }

        private KkCall call(int code) { return new KkCall(mRemote, "android.os.IVibratorService", code); }

        @Override public void vibrate(int uid, String pkg, VibrationEffect effect, int usage, String reason,
                IBinder token) throws RemoteException {
            if (effect instanceof VibrationEffect.Waveform) {
                final VibrationEffect.Waveform wave = (VibrationEffect.Waveform) effect;
                try (KkCall c = call(3)) {
                    c.i(uid).s(pkg);
                    c.data.writeLongArray(wave.getTimings());
                    c.i(wave.getRepeatIndex()).binder(token).send();
                }
                return;
            }
            // other effects are short click by special hardware
            final long time = effect instanceof VibrationEffect.OneShot ? effect.getDuration() : 20;
            try (KkCall c = call(2)) {
                c.i(uid).s(pkg);
                c.data.writeLong(time);
                c.binder(token).send();
            }
        }
    }

    static final class Audio extends IAudioService.Default {
        private final Binder mBinder = new Binder();
        private final IBinder mRemote;

        Audio(IBinder remote) { mRemote = remote; }

        @Override public IBinder asBinder() { return mBinder; }

        private KkCall call(int code) { return new KkCall(mRemote, "android.media.IAudioService", code); }

        @Override public int requestAudioFocus(AudioAttributes attributes, int duration, IBinder cb,
                IAudioFocusDispatcher dispatcher, String client, String pkg, int flags, IAudioPolicyCallback policy,
                int sdk) throws RemoteException {
            int stream = attributes != null ? AudioAttributes.toLegacyStreamType(attributes)
                    : AudioManager.STREAM_MUSIC;
            if (stream < 0 || stream > AudioSystem.STREAM_DTMF) stream = AudioManager.STREAM_MUSIC;
            try (KkCall c = call(41)) {
                return c.i(stream).i(duration).binder(cb).binder(dispatcher != null ? dispatcher.asBinder() : null)
                        .s(client).s(pkg).sendInt();
            }
        }

        @Override public int getRingerModeExternal() throws RemoteException {
            try (KkCall c = call(23)) { return c.sendInt(); }
        }

        @Override public int getRingerModeInternal() throws RemoteException { return getRingerModeExternal(); }

        @Override public void setRingerModeExternal(int mode, String caller) throws RemoteException {
            try (KkCall c = call(22)) { c.i(mode).send(); }
        }

        @Override public int getUiSoundsStreamType() { return AudioManager.STREAM_SYSTEM; }
    }

    static final class Content extends IContentService.Default {
        private final Binder mBinder = new Binder();
        private final IBinder mRemote;

        Content(IBinder remote) { mRemote = remote; }

        @Override public IBinder asBinder() { return mBinder; }

        @Override public void notifyChange(Uri uri, IContentObserver observer, boolean wantsSelf, int flags,
                int userId, int sdk, String pkg) throws RemoteException {
            try (KkCall c = new KkCall(mRemote, "android.content.IContentService", 3)) {
                c.opt(uri).binder(observer != null ? observer.asBinder() : null).b(wantsSelf).b((flags & 1) != 0)
                        .i(userId).send();
            }
        }
    }

    static final class User extends IUserManager.Default {
        private final Binder mBinder = new Binder();
        private final IBinder mRemote;

        User(IBinder remote) { mRemote = remote; }

        @Override public IBinder asBinder() { return mBinder; }

        // KitKat has no encrypted storage per user, so running user is always unlocked
        @Override public boolean isUserUnlocked(int userId) { return true; }

        @Override public boolean isUserUnlockingOrUnlocked(int userId) { return true; }

        @Override public boolean isUserRunning(int userId) { return true; }

        @Override public int getCredentialOwnerProfile(int userId) { return userId; }

        // only company admin set this. never null on Android 10
        @Override public Bundle getApplicationRestrictions(String pkg) { return new Bundle(); }

        @Override public Bundle getApplicationRestrictionsForUser(String pkg, int userId) { return new Bundle(); }

        @Override public int[] getProfileIds(int userId, boolean enabledOnly) { return new int[] {userId}; }

        // KitKat tell this only to system app
        @Override public UserInfo getUserInfo(int userId) {
            return new UserInfo(userId, "", userId == 0 ? UserInfo.FLAG_PRIMARY | UserInfo.FLAG_ADMIN
                    | UserInfo.FLAG_INITIALIZED : UserInfo.FLAG_INITIALIZED);
        }

        @Override public List<UserInfo> getProfiles(int userId, boolean enabledOnly) {
            return Collections.singletonList(getUserInfo(userId));
        }

        @Override public boolean hasUserRestriction(String key, int userId) throws RemoteException {
            try (KkCall c = new KkCall(mRemote, "android.os.IUserManager", 14)) {
                final Bundle all = c.i(userId).sendOpt(Bundle.CREATOR);
                return all != null && all.getBoolean(key);
            }
        }
    }

    static final class AppOps extends IAppOpsService.Default {
        private static final int KITKAT_OPS = 43;
        private final Binder mBinder = new Binder();
        private final IBinder mRemote;

        AppOps(IBinder remote) { mRemote = remote; }

        @Override public IBinder asBinder() { return mBinder; }

        private KkCall call(int code) {
            return new KkCall(mRemote, "com.android.internal.app.IAppOpsService", code);
        }

        // operation that KitKat does not know is allowed (0)
        @Override public int checkOperation(int op, int uid, String pkg) throws RemoteException {
            if (op >= KITKAT_OPS) return 0;
            try (KkCall c = call(1)) { return c.i(op).i(uid).s(pkg).sendInt(); }
        }

        @Override public int checkOperationRaw(int op, int uid, String pkg) throws RemoteException {
            return checkOperation(op, uid, pkg);
        }

        @Override public int noteOperation(int op, int uid, String pkg) throws RemoteException {
            if (op >= KITKAT_OPS) return 0;
            try (KkCall c = call(2)) { return c.i(op).i(uid).s(pkg).sendInt(); }
        }

        @Override public int startOperation(IBinder token, int op, int uid, String pkg, boolean ifDefault)
                throws RemoteException {
            if (op >= KITKAT_OPS) return 0;
            try (KkCall c = call(3)) { return c.binder(token).i(op).i(uid).s(pkg).sendInt(); }
        }

        @Override public void finishOperation(IBinder token, int op, int uid, String pkg) throws RemoteException {
            if (op >= KITKAT_OPS) return;
            try (KkCall c = call(4)) { c.binder(token).i(op).i(uid).s(pkg).send(); }
        }

        // TODO: KitKat callback has other arguments
        @Override public void startWatchingMode(int op, String pkg, IAppOpsCallback callback) {}

        @Override public void stopWatchingMode(IAppOpsCallback callback) {}
    }
}
