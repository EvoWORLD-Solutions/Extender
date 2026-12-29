package com.android.internal.compat10;

import android.app.PendingIntent;
import android.content.ComponentName;
import android.content.Intent;
import android.content.pm.ParceledListSlice;
import android.media.AudioAttributes;
import android.media.AudioManager;
import android.media.AudioSystem;
import android.media.IAudioService;
import android.media.MediaMetadata;
import android.media.Rating;
import android.media.session.ISession;
import android.media.session.ISessionCallback;
import android.media.session.ISessionController;
import android.media.session.ISessionControllerCallback;
import android.media.session.ISessionManager;
import android.media.session.MediaController;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.net.Uri;
import android.os.Binder;
import android.os.Bundle;
import android.os.IBinder;
import android.os.RemoteCallbackList;
import android.os.RemoteException;
import android.os.ResultReceiver;
import android.os.ServiceManager;
import android.view.KeyEvent;

import java.util.ArrayList;
import java.util.List;

/**
 * media session came after KitKat. here it live in process that made it. app, its other processes and who get the token can
 * control it. KitKat lock screen and headset button do not know it. volume key goes to KitKat audio service
 * @hide
 */
final class KkMediaSession extends ISessionManager.Default {
    private final Binder mBinder = new Binder();
    private final ArrayList<Session> mSessions = new ArrayList<>();  // newest active one get media key

    @Override public IBinder asBinder() { return mBinder; }

    @Override public ISession createSession(String pkg, ISessionCallback cb, String tag, Bundle info, int userId) {
        final Session s = new Session(new Controller(pkg, cb, tag, info));
        synchronized (mSessions) { mSessions.add(s); }
        return (ISession) KkServices.local(s, ISession.class).queryLocalInterface(ISession.class.getName());
    }

    @Override public List<MediaSession.Token> getSessions(ComponentName name, int userId) { return new ArrayList<>(); }

    @Override public ParceledListSlice getSession2Tokens(int userId) { return ParceledListSlice.emptyList(); }

    @Override public void dispatchMediaKeyEvent(String pkg, boolean asSystemService, KeyEvent event, boolean wakeLock)
            throws RemoteException {
        Session to = null;
        synchronized (mSessions) {
            for (Session s : mSessions) if (s.mActive) to = s;
        }
        if (to != null) to.mController.key(event);
    }

    @Override public boolean dispatchMediaKeyEventToSessionAsSystemService(String pkg, MediaSession.Token token, KeyEvent event)
            throws RemoteException {
        return token.getBinder().sendMediaButton(pkg, null, event);
    }

    @Override public void dispatchVolumeKeyEvent(String pkg, String opPkg, boolean asSystemService, KeyEvent event, int stream,
            boolean musicOnly) throws RemoteException {
        int direction;
        switch (event.getKeyCode()) {
            case KeyEvent.KEYCODE_VOLUME_UP: direction = AudioManager.ADJUST_RAISE; break;
            case KeyEvent.KEYCODE_VOLUME_DOWN: direction = AudioManager.ADJUST_LOWER; break;
            default: return;  // KitKat mute by itself
        }
        if (musicOnly && !AudioSystem.isStreamActive(AudioManager.STREAM_MUSIC, 0)) return;
        if (event.getAction() == KeyEvent.ACTION_DOWN) adjust(opPkg, stream, direction, AudioManager.FLAG_SHOW_UI);
        else if (event.getAction() == KeyEvent.ACTION_UP) {
            adjust(opPkg, stream, AudioManager.ADJUST_SAME, AudioManager.FLAG_PLAY_SOUND | AudioManager.FLAG_VIBRATE);
        }
    }

    @Override public void dispatchVolumeKeyEventToSessionAsSystemService(String pkg, String opPkg, MediaSession.Token token,
            KeyEvent event) throws RemoteException {
        dispatchVolumeKeyEvent(pkg, opPkg, true, event, AudioManager.USE_DEFAULT_STREAM_TYPE, false);
    }

    @Override public void dispatchAdjustVolume(String pkg, String opPkg, int stream, int delta, int flags) throws RemoteException {
        adjust(opPkg, stream, delta, flags);
    }

    private static IAudioService audio() { return IAudioService.Stub.asInterface(ServiceManager.getService("audio")); }

    private static void adjust(String pkg, int stream, int direction, int flags) throws RemoteException {
        audio().adjustSuggestedStreamVolume(direction, stream, flags & 0x1f /* KitKat's */, pkg, pkg);
    }

    private final class Session extends ISession.Default {
        private final Binder mBinder = new Binder();
        final Controller mController;
        volatile boolean mActive;

        Session(Controller c) { mController = c; }

        @Override public IBinder asBinder() { return mBinder; }
        @Override public ISessionController getController() { return mController; }
        @Override public void setFlags(int flags) { mController.mFlags = flags; }

        @Override public void setActive(boolean active) {
            mActive = active;
            if (!active) return;
            synchronized (mSessions) {
                if (mSessions.remove(this)) mSessions.add(this);
            }
        }

        @Override public void destroySession() {
            mActive = false;
            synchronized (mSessions) { mSessions.remove(this); }
            mController.tell(cb -> cb.onSessionDestroyed());
            mController.mCallbacks.kill();
        }

        @Override public void sendEvent(String event, Bundle data) { mController.tell(cb -> cb.onEvent(event, data)); }
        @Override public void setLaunchPendingIntent(PendingIntent pi) { mController.mLaunch = pi; }

        @Override public void setMetadata(MediaMetadata metadata, long duration, String description) {
            mController.mMetadata = metadata;
            mController.tell(cb -> cb.onMetadataChanged(metadata));
        }

        @Override public void setPlaybackState(PlaybackState state) {
            mController.mState = state;
            mController.tell(cb -> cb.onPlaybackStateChanged(state));
        }

        @Override public void setQueue(ParceledListSlice queue) {
            mController.mQueue = queue;
            mController.tell(cb -> cb.onQueueChanged(queue));
        }

        @Override public void setQueueTitle(CharSequence title) {
            mController.mQueueTitle = title;
            mController.tell(cb -> cb.onQueueTitleChanged(title));
        }

        @Override public void setExtras(Bundle extras) {
            mController.mExtras = extras;
            mController.tell(cb -> cb.onExtrasChanged(extras));
        }

        @Override public void setRatingType(int type) { mController.mRatingType = type; }

        @Override public void setPlaybackToLocal(AudioAttributes attributes) {
            mController.mAttributes = attributes;
            mController.mRemoteMax = -1;
        }

        @Override public void setPlaybackToRemote(int control, int max) {
            mController.mRemoteControl = control;
            mController.mRemoteMax = max;
        }

        @Override public void setCurrentVolume(int volume) { mController.mRemoteVolume = volume; }
    }

    private interface Tell {
        void to(ISessionControllerCallback cb) throws RemoteException;
    }

    // controller talk to this, from other process too. so it must be real Stub
    private static final class Controller extends ISessionController.Stub {
        final RemoteCallbackList<ISessionControllerCallback> mCallbacks = new RemoteCallbackList<>();
        private final String mPackage, mTag;
        private final ISessionCallback mOwner;
        private final Bundle mInfo;
        volatile long mFlags;
        volatile PendingIntent mLaunch;
        volatile MediaMetadata mMetadata;
        volatile PlaybackState mState;
        volatile ParceledListSlice mQueue;
        volatile CharSequence mQueueTitle;
        volatile Bundle mExtras;
        volatile int mRatingType, mRemoteControl, mRemoteMax = -1, mRemoteVolume;
        volatile AudioAttributes mAttributes = new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).build();
        private int mSequence;

        Controller(String pkg, ISessionCallback owner, String tag, Bundle info) {
            mPackage = pkg;
            mOwner = owner;
            mTag = tag;
            mInfo = info;
        }

        void tell(Tell what) {
            synchronized (mCallbacks) {
                for (int i = mCallbacks.beginBroadcast() - 1; i >= 0; i--) {
                    try {
                        what.to(mCallbacks.getBroadcastItem(i));
                    } catch (RemoteException ignored) {  // gone
                    }
                }
                mCallbacks.finishBroadcast();
            }
        }

        private static Intent button(KeyEvent event) {
            return new Intent(Intent.ACTION_MEDIA_BUTTON).putExtra(Intent.EXTRA_KEY_EVENT, event);
        }

        void key(KeyEvent event) throws RemoteException {
            final int sequence;
            synchronized (this) { sequence = mSequence++; }
            mOwner.onMediaButton(mPackage, getCallingPid(), getCallingUid(), button(event), sequence, null);
        }

        private int stream() {
            final int s = AudioAttributes.toLegacyStreamType(mAttributes);
            return s < 0 || s > AudioSystem.STREAM_DTMF ? AudioManager.STREAM_MUSIC : s;
        }

        @Override public void sendCommand(String pkg, ISessionControllerCallback c, String command, Bundle args, ResultReceiver cb)
                throws RemoteException {
            mOwner.onCommand(pkg, getCallingPid(), getCallingUid(), c, command, args, cb);
        }

        @Override public boolean sendMediaButton(String pkg, ISessionControllerCallback c, KeyEvent event) throws RemoteException {
            mOwner.onMediaButtonFromController(pkg, getCallingPid(), getCallingUid(), c, button(event));
            return true;
        }

        @Override public void registerCallback(String pkg, ISessionControllerCallback cb) { mCallbacks.register(cb); }
        @Override public void unregisterCallback(ISessionControllerCallback cb) { mCallbacks.unregister(cb); }
        @Override public String getPackageName() { return mPackage; }
        @Override public String getTag() { return mTag; }
        @Override public Bundle getSessionInfo() { return mInfo; }
        @Override public PendingIntent getLaunchPendingIntent() { return mLaunch; }
        @Override public long getFlags() { return mFlags; }

        @Override public MediaController.PlaybackInfo getVolumeAttributes() throws RemoteException {
            if (mRemoteMax >= 0) {
                return new MediaController.PlaybackInfo(MediaController.PlaybackInfo.PLAYBACK_TYPE_REMOTE, mRemoteControl, mRemoteMax,
                        mRemoteVolume, mAttributes);
            }
            final long id = clearCallingIdentity();
            try {
                return new MediaController.PlaybackInfo(MediaController.PlaybackInfo.PLAYBACK_TYPE_LOCAL,
                        2 /* VolumeProvider.VOLUME_CONTROL_ABSOLUTE */, audio().getStreamMaxVolume(stream()),
                        audio().getStreamVolume(stream()), mAttributes);
            } finally {
                restoreCallingIdentity(id);
            }
        }

        @Override public void adjustVolume(String pkg, String opPkg, ISessionControllerCallback c, int direction, int flags)
                throws RemoteException {
            if (mRemoteMax >= 0) {
                mOwner.onAdjustVolume(pkg, getCallingPid(), getCallingUid(), c, direction);
                return;
            }
            final long id = clearCallingIdentity();
            try {
                audio().adjustStreamVolume(stream(), direction, flags & 0x1f, mPackage);
            } finally {
                restoreCallingIdentity(id);
            }
        }

        @Override public void setVolumeTo(String pkg, String opPkg, ISessionControllerCallback c, int value, int flags)
                throws RemoteException {
            if (mRemoteMax >= 0) {
                mOwner.onSetVolumeTo(pkg, getCallingPid(), getCallingUid(), c, value);
                return;
            }
            final long id = clearCallingIdentity();
            try {
                audio().setStreamVolume(stream(), value, flags & 0x1f, mPackage);
            } finally {
                restoreCallingIdentity(id);
            }
        }

        @Override public void prepare(String p, ISessionControllerCallback c) throws RemoteException {
            mOwner.onPrepare(p, getCallingPid(), getCallingUid(), c);
        }
        @Override public void prepareFromMediaId(String p, ISessionControllerCallback c, String id, Bundle b) throws RemoteException {
            mOwner.onPrepareFromMediaId(p, getCallingPid(), getCallingUid(), c, id, b);
        }
        @Override public void prepareFromSearch(String p, ISessionControllerCallback c, String s, Bundle b) throws RemoteException {
            mOwner.onPrepareFromSearch(p, getCallingPid(), getCallingUid(), c, s, b);
        }
        @Override public void prepareFromUri(String p, ISessionControllerCallback c, Uri u, Bundle b) throws RemoteException {
            mOwner.onPrepareFromUri(p, getCallingPid(), getCallingUid(), c, u, b);
        }
        @Override public void play(String p, ISessionControllerCallback c) throws RemoteException {
            mOwner.onPlay(p, getCallingPid(), getCallingUid(), c);
        }
        @Override public void playFromMediaId(String p, ISessionControllerCallback c, String id, Bundle b) throws RemoteException {
            mOwner.onPlayFromMediaId(p, getCallingPid(), getCallingUid(), c, id, b);
        }
        @Override public void playFromSearch(String p, ISessionControllerCallback c, String s, Bundle b) throws RemoteException {
            mOwner.onPlayFromSearch(p, getCallingPid(), getCallingUid(), c, s, b);
        }
        @Override public void playFromUri(String p, ISessionControllerCallback c, Uri u, Bundle b) throws RemoteException {
            mOwner.onPlayFromUri(p, getCallingPid(), getCallingUid(), c, u, b);
        }
        @Override public void skipToQueueItem(String p, ISessionControllerCallback c, long id) throws RemoteException {
            mOwner.onSkipToTrack(p, getCallingPid(), getCallingUid(), c, id);
        }
        @Override public void pause(String p, ISessionControllerCallback c) throws RemoteException {
            mOwner.onPause(p, getCallingPid(), getCallingUid(), c);
        }
        @Override public void stop(String p, ISessionControllerCallback c) throws RemoteException {
            mOwner.onStop(p, getCallingPid(), getCallingUid(), c);
        }
        @Override public void next(String p, ISessionControllerCallback c) throws RemoteException {
            mOwner.onNext(p, getCallingPid(), getCallingUid(), c);
        }
        @Override public void previous(String p, ISessionControllerCallback c) throws RemoteException {
            mOwner.onPrevious(p, getCallingPid(), getCallingUid(), c);
        }
        @Override public void fastForward(String p, ISessionControllerCallback c) throws RemoteException {
            mOwner.onFastForward(p, getCallingPid(), getCallingUid(), c);
        }
        @Override public void rewind(String p, ISessionControllerCallback c) throws RemoteException {
            mOwner.onRewind(p, getCallingPid(), getCallingUid(), c);
        }
        @Override public void seekTo(String p, ISessionControllerCallback c, long pos) throws RemoteException {
            mOwner.onSeekTo(p, getCallingPid(), getCallingUid(), c, pos);
        }
        @Override public void rate(String p, ISessionControllerCallback c, Rating rating) throws RemoteException {
            mOwner.onRate(p, getCallingPid(), getCallingUid(), c, rating);
        }
        @Override public void setPlaybackSpeed(String p, ISessionControllerCallback c, float speed) throws RemoteException {
            mOwner.onSetPlaybackSpeed(p, getCallingPid(), getCallingUid(), c, speed);
        }
        @Override public void sendCustomAction(String p, ISessionControllerCallback c, String action, Bundle args)
                throws RemoteException {
            mOwner.onCustomAction(p, getCallingPid(), getCallingUid(), c, action, args);
        }
        @Override public MediaMetadata getMetadata() { return mMetadata; }
        @Override public PlaybackState getPlaybackState() { return mState; }
        @Override public ParceledListSlice getQueue() { return mQueue; }
        @Override public CharSequence getQueueTitle() { return mQueueTitle; }
        @Override public Bundle getExtras() { return mExtras; }
        @Override public int getRatingType() { return mRatingType; }
    }
}
