package com.android.internal.compat10;

import android.app.ActivityThread;
import android.app.Application;
import android.app.job.IJobCallback;
import android.app.job.IJobScheduler;
import android.app.job.IJobService;
import android.app.job.JobInfo;
import android.app.job.JobParameters;
import android.app.job.JobScheduler;
import android.app.job.JobWorkItem;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.ServiceConnection;
import android.content.pm.ParceledListSlice;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkInfo;
import android.os.BatteryManager;
import android.os.Binder;
import android.os.Build;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.os.Parcel;
import android.os.PowerManager;
import android.os.RemoteException;
import android.os.SystemClock;
import android.util.AtomicFile;
import android.util.Log;
import android.util.SparseArray;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;

/**
 * background job (JobScheduler, WorkManager, JobIntentService). KitKat has none, so each process keep and run its own
 * if process end, waiting job is kept in file and go on at next start. nothing start the
 * process for a job, and only process that scheduled it know it. job that wait for changed Uri does not run
 * @hide
 */
final class KkJobs extends IJobScheduler.Default {
    private static final int MAX_RUNNING = 6;
    private static final long MAX_RUN_MS = 10 * 60 * 1000;  // same as Android 10
    private static final long STOP_MS = 8 * 1000;
    private static final long LOOK_AGAIN_MS = 60 * 1000;
    private static final int FILE_VERSION = 1;

    private static final class Job {
        JobInfo info;
        long earliest, latest = Long.MAX_VALUE;  // elapsed realtime
        int failures;
        final ArrayList<JobWorkItem> waiting = new ArrayList<>();
        final ArrayList<JobWorkItem> given = new ArrayList<>();
        int lastWork;
        Run run;
    }

    // one run of a job. answer of app come here
    private final class Run extends IJobCallback.Stub implements ServiceConnection {
        final Job job;
        final long started = SystemClock.elapsedRealtime();
        IJobService service;
        JobParameters params;
        PowerManager.WakeLock wake;
        boolean bound, stopping;
        final Runnable timeout = () -> stop(this, JobParameters.REASON_TIMEOUT);
        final Runnable giveUp = () -> finish(this, true);

        Run(Job job) { this.job = job; }

        @Override public void onServiceConnected(ComponentName name, IBinder binder) {
            synchronized (mLock) {
                if (job.run != this || service != null) return;
                service = IJobService.Stub.asInterface(binder);
                Network network = null;
                try {
                    if (job.info.getNetworkType() != JobInfo.NETWORK_TYPE_NONE) {
                        network = context().getSystemService(ConnectivityManager.class).getActiveNetwork();
                    }
                } catch (RuntimeException e) {
                    Log.w(KkServices.TAG, "network of a job", e);
                }
                params = new JobParameters(this, job.info.getId(), job.info.getExtras(), job.info.getTransientExtras(),
                        job.info.getClipData(), job.info.getClipGrantFlags(),
                        !job.info.isPeriodic() && SystemClock.elapsedRealtime() >= job.latest, null, null, network);
            }
            try {
                service.startJob(params);
            } catch (RemoteException e) {
                finish(this, true);
            }
        }

        @Override public void onServiceDisconnected(ComponentName name) { finish(this, true); }
        @Override public void onBindingDied(ComponentName name) { finish(this, true); }
        @Override public void onNullBinding(ComponentName name) { finish(this, false); }

        @Override public void acknowledgeStartMessage(int id, boolean ongoing) {
            if (!ongoing) finish(this, false);
        }
        @Override public void acknowledgeStopMessage(int id, boolean reschedule) { finish(this, reschedule); }
        @Override public void jobFinished(int id, boolean reschedule) { finish(this, reschedule); }

        @Override public JobWorkItem dequeueWork(int id) {
            synchronized (mLock) {
                if (job.run != this || stopping) return null;
                if (!job.waiting.isEmpty()) {
                    final JobWorkItem work = job.waiting.remove(0);
                    work.setWorkId(++job.lastWork);
                    work.bumpDeliveryCount();
                    job.given.add(work);
                    return work;
                }
                if (!job.given.isEmpty()) return null;
            }
            finish(this, false);  // Android 10 end the job when last work is done
            return null;
        }

        @Override public boolean completeWork(int id, int workId) {
            synchronized (mLock) {
                for (int i = 0; i < job.given.size(); i++) {
                    if (job.given.get(i).getWorkId() != workId) continue;
                    job.given.remove(i);
                    save();
                    return true;
                }
            }
            return false;
        }
    }

    private static KkJobs sInstance;

    private final Binder mBinder = new Binder();
    private final Object mLock = new Object();
    private final SparseArray<Job> mJobs = new SparseArray<>();
    private final Handler mHandler;
    private final Runnable mLook = this::look;
    private boolean mLoaded;

    private KkJobs() {
        final HandlerThread thread = new HandlerThread("compat10 jobs", android.os.Process.THREAD_PRIORITY_BACKGROUND);
        thread.start();
        mHandler = new Handler(thread.getLooper());
        lookIn(0);
    }

    static synchronized KkJobs get() {
        if (sInstance == null) sInstance = new KkJobs();
        return sInstance;
    }

    // main thread call this when app is set up. job from last process go on
    static void resume() {
        try {
            final File f = file();
            if (f != null && f.exists()) get();
        } catch (RuntimeException e) {
            Log.w(KkServices.TAG, "jobs not resumed", e);
        }
    }

    @Override public IBinder asBinder() { return mBinder; }

    // app ask here

    @Override public int schedule(JobInfo info) { return add(info, null); }
    @Override public int enqueue(JobInfo info, JobWorkItem work) { return add(info, work); }
    @Override public int scheduleAsPackage(JobInfo info, String pkg, int userId, String tag) { return add(info, null); }

    private int add(JobInfo info, JobWorkItem work) {
        Run old = null;
        synchronized (mLock) {
            load();
            Job job = mJobs.get(info.getId());
            if (work != null && job != null && info.equals(job.info)) {
                job.waiting.add(work);
            } else {
                final Job fresh = new Job();
                fresh.info = info;
                window(fresh);
                if (job != null) {
                    old = job.run;
                    if (work != null) {  // work handed in already stay
                        fresh.waiting.addAll(job.given);
                        fresh.waiting.addAll(job.waiting);
                        fresh.lastWork = job.lastWork;
                    }
                }
                if (work != null) fresh.waiting.add(work);
                mJobs.put(info.getId(), fresh);
            }
            save();
        }
        if (old != null) stop(old, JobParameters.REASON_CANCELED);
        lookIn(0);
        return JobScheduler.RESULT_SUCCESS;
    }

    @Override public void cancel(int id) {
        final Job job;
        synchronized (mLock) {
            load();
            job = mJobs.get(id);
            if (job == null) return;
            mJobs.remove(id);
            save();
        }
        if (job.run != null) stop(job.run, JobParameters.REASON_CANCELED);
    }

    @Override public void cancelAll() {
        final ArrayList<Integer> ids = new ArrayList<>();
        synchronized (mLock) {
            load();
            for (int i = 0; i < mJobs.size(); i++) ids.add(mJobs.keyAt(i));
        }
        for (int id : ids) cancel(id);
    }

    @Override public ParceledListSlice getAllPendingJobs() { return new ParceledListSlice<>(infos(false)); }

    @Override public JobInfo getPendingJob(int id) {
        synchronized (mLock) {
            load();
            final Job job = mJobs.get(id);
            return job != null ? job.info : null;
        }
    }

    @Override public List<JobInfo> getStartedJobs() { return infos(true); }
    @Override public ParceledListSlice getAllJobSnapshots() { return ParceledListSlice.emptyList(); }

    private List<JobInfo> infos(boolean running) {
        final ArrayList<JobInfo> out = new ArrayList<>();
        synchronized (mLock) {
            load();
            for (int i = 0; i < mJobs.size(); i++) {
                if (!running || mJobs.valueAt(i).run != null) out.add(mJobs.valueAt(i).info);
            }
        }
        return out;
    }

    // run job

    private static void window(Job job) {
        final long now = SystemClock.elapsedRealtime();
        final JobInfo info = job.info;
        if (info.isPeriodic()) {
            job.latest = now + info.getIntervalMillis();
            job.earliest = job.latest - info.getFlexMillis();
        } else {
            job.earliest = info.hasEarlyConstraint() ? now + info.getMinLatencyMillis() : now;
            job.latest = info.hasLateConstraint() ? now + info.getMaxExecutionDelayMillis() : Long.MAX_VALUE;
        }
    }

    private void lookIn(long ms) {
        mHandler.removeCallbacks(mLook);
        mHandler.postDelayed(mLook, ms);
    }

    private void look() {
        final Context context = context();
        if (context == null) {  // app is still in set up
            lookIn(500);
            return;
        }
        final ArrayList<Run> start = new ArrayList<>();
        long next = Long.MAX_VALUE;
        synchronized (mLock) {
            load();
            final long now = SystemClock.elapsedRealtime();
            int running = 0;
            for (int i = 0; i < mJobs.size(); i++) {
                if (mJobs.valueAt(i).run != null) running++;
            }
            for (int i = 0; i < mJobs.size(); i++) {
                final Job job = mJobs.valueAt(i);
                if (job.run != null || job.info.getTriggerContentUris() != null) continue;
                final boolean late = !job.info.isPeriodic() && now >= job.latest;
                if (!late && now < job.earliest) {
                    next = Math.min(next, job.earliest - now);
                } else if (running < MAX_RUNNING && (late || allowed(context, job.info))) {
                    running++;
                    job.run = new Run(job);
                    start.add(job.run);
                } else {
                    next = Math.min(next, LOOK_AGAIN_MS);
                    if (!job.info.isPeriodic() && job.latest > now) next = Math.min(next, job.latest - now);
                }
            }
        }
        for (Run run : start) start(context, run);
        if (next != Long.MAX_VALUE) lookIn(Math.min(next, 30 * LOOK_AGAIN_MS));
    }

    private static boolean allowed(Context context, JobInfo info) {
        try {
            final int type = info.getNetworkType();
            if (type != JobInfo.NETWORK_TYPE_NONE) {
                final NetworkInfo net = context.getSystemService(ConnectivityManager.class).getActiveNetworkInfo();
                if (net == null || !net.isConnected()) return false;
                final boolean mobile = net.getType() == ConnectivityManager.TYPE_MOBILE;
                if (type == JobInfo.NETWORK_TYPE_UNMETERED && mobile) return false;
                if (type == JobInfo.NETWORK_TYPE_CELLULAR && !mobile) return false;
                if (type == JobInfo.NETWORK_TYPE_NOT_ROAMING && net.isRoaming()) return false;
            }
            if (info.isRequireDeviceIdle() && context.getSystemService(PowerManager.class).isInteractive()) return false;
            if (info.isRequireCharging() || info.isRequireBatteryNotLow()) {
                final Intent battery = context.registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
                if (battery == null) return true;
                final boolean plugged = battery.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0;
                if (info.isRequireCharging() && !plugged) return false;
                if (info.isRequireBatteryNotLow() && !plugged && battery.getIntExtra(BatteryManager.EXTRA_LEVEL, 100) <= 15) {
                    return false;
                }
            }
        } catch (RuntimeException e) {  // for example no permission to see network
            Log.w(KkServices.TAG, "conditions of job " + info.getId(), e);
        }
        return true;
    }

    private void start(Context context, Run run) {
        final ComponentName name = run.job.info.getService();
        if (KkServices.trace()) Log.i(KkServices.TAG, "job " + run.job.info.getId() + " starts: " + name.flattenToShortString());
        try {
            final PowerManager.WakeLock wake = context.getSystemService(PowerManager.class)
                    .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "compat10:job");
            wake.setReferenceCounted(false);
            wake.acquire(MAX_RUN_MS + STOP_MS);
            run.wake = wake;
        } catch (RuntimeException e) {
            // app has no such permission. phone can sleep during job
        }
        boolean ok = false;
        try {
            ok = context.bindService(new Intent().setComponent(name), Context.BIND_AUTO_CREATE, mHandler::post, run);
            run.bound = true;
        } catch (RuntimeException e) {
            Log.w(KkServices.TAG, "job service " + name, e);
        }
        if (!ok) {
            Log.w(KkServices.TAG, "job " + run.job.info.getId() + " dropped, no service " + name.flattenToShortString());
            synchronized (mLock) {
                run.job.waiting.clear();
            }
            finish(run, false);
            return;
        }
        mHandler.postDelayed(run.timeout, MAX_RUN_MS);
    }

    private void stop(Run run, int reason) {
        final IJobService service;
        synchronized (mLock) {
            if (run.job.run != run || run.stopping) return;
            run.stopping = true;
            service = run.service;
        }
        if (service == null) {
            finish(run, true);
            return;
        }
        mHandler.postDelayed(run.giveUp, STOP_MS);
        try {
            run.params.setStopReason(reason, null);
            service.stopJob(run.params);
        } catch (RemoteException e) {
            finish(run, true);
        }
    }

    private void finish(Run run, boolean again) {
        final Job job = run.job;
        synchronized (mLock) {
            if (job.run != run) return;
            job.run = null;
            mHandler.removeCallbacks(run.timeout);
            mHandler.removeCallbacks(run.giveUp);
            if (mJobs.get(job.info.getId()) == job) {  // not cancelled or replaced since then
                if (again) {
                    job.waiting.addAll(0, job.given);
                    job.failures++;
                    final long first = Math.max(job.info.getInitialBackoffMillis(), JobInfo.getMinBackoffMillis());
                    final long wait = job.info.getBackoffPolicy() == JobInfo.BACKOFF_POLICY_LINEAR
                            ? first * job.failures : first << Math.min(job.failures - 1, 20);
                    job.earliest = SystemClock.elapsedRealtime() + Math.min(wait, JobInfo.MAX_BACKOFF_DELAY_MILLIS);
                    job.latest = Long.MAX_VALUE;
                } else if (job.info.isPeriodic()) {
                    job.failures = 0;
                    job.earliest = Math.max(job.latest, run.started) + job.info.getIntervalMillis() - job.info.getFlexMillis();
                    job.latest = Math.max(job.latest, run.started) + job.info.getIntervalMillis();
                } else if (job.waiting.isEmpty()) {
                    mJobs.remove(job.info.getId());
                }  // else: new work came while job was ending, so run once more
                job.given.clear();
                save();
            }
        }
        if (KkServices.trace()) {
            Log.i(KkServices.TAG, "job " + job.info.getId() + " ends after " + (SystemClock.elapsedRealtime() - run.started)
                    + " ms" + (again ? ", again later" : ""));
        }
        mHandler.post(() -> {
            try {
                if (run.bound) context().unbindService(run);
            } catch (RuntimeException e) {
                Log.w(KkServices.TAG, "job service not released", e);
            }
            if (run.wake != null) run.wake.release();
        });
        lookIn(0);
    }

    // file

    private static Context context() { return ActivityThread.currentApplication(); }

    private static File file() {
        final Application app = ActivityThread.currentApplication();
        if (app == null || android.os.Process.isIsolated()) return null;
        return new File(app.getNoBackupFilesDir(), "compat10_jobs_"
                + ActivityThread.currentProcessName().replace(':', '_').replace('/', '_'));
    }

    // job survive phone restart only if app asked. data format is only for one build
    private static String build() { return Build.VERSION.INCREMENTAL + new File("/system/framework/framework.jar").lastModified(); }

    private static String boot() {
        try {
            return new String(Files.readAllBytes(new File("/proc/sys/kernel/random/boot_id").toPath())).trim();
        } catch (Exception e) {
            return "";
        }
    }

    private void load() {
        if (mLoaded) return;
        final File f = file();
        if (f == null) return;
        mLoaded = true;
        if (!f.exists()) return;
        final Parcel p = Parcel.obtain();
        try {
            final byte[] data = new AtomicFile(f).readFully();
            p.unmarshall(data, 0, data.length);
            p.setDataPosition(0);
            if (p.readInt() != FILE_VERSION || !build().equals(p.readString())) return;
            final boolean sameBoot = boot().equals(p.readString());
            final long shift = SystemClock.elapsedRealtime() - System.currentTimeMillis();
            final ClassLoader loader = context().getClassLoader();
            for (int count = p.readInt(); count > 0; count--) {
                final int size = p.readInt(), end = p.dataPosition() + size;
                final Job job = new Job();
                job.info = JobInfo.CREATOR.createFromParcel(p);
                job.earliest = p.readLong() + shift;
                final long latest = p.readLong();
                job.latest = latest == Long.MAX_VALUE ? latest : latest + shift;
                job.failures = p.readInt();
                p.readTypedList(job.waiting, JobWorkItem.CREATOR);
                for (JobWorkItem work : job.waiting) {
                    if (work.getIntent() != null) work.getIntent().setExtrasClassLoader(loader);
                }
                p.setDataPosition(end);
                if ((sameBoot || job.info.isPersisted()) && mJobs.get(job.info.getId()) == null) mJobs.put(job.info.getId(), job);
            }
            if (KkServices.trace()) Log.i(KkServices.TAG, mJobs.size() + " jobs from before");
        } catch (Exception e) {
            Log.w(KkServices.TAG, "jobs not readable", e);
        } finally {
            p.recycle();
        }
    }

    private void save() {
        final File f = file();
        if (f == null) return;
        final Parcel all = Parcel.obtain();
        final AtomicFile a = new AtomicFile(f);
        FileOutputStream out = null;
        try {
            all.writeInt(FILE_VERSION);
            all.writeString(build());
            all.writeString(boot());
            final int countAt = all.dataPosition();
            all.writeInt(0);
            int count = 0;
            final long shift = System.currentTimeMillis() - SystemClock.elapsedRealtime();
            for (int i = 0; i < mJobs.size(); i++) {
                final Job job = mJobs.valueAt(i);
                final Parcel one = Parcel.obtain();
                try {
                    job.info.writeToParcel(one, 0);
                    one.writeLong(job.earliest + shift);
                    one.writeLong(job.latest == Long.MAX_VALUE ? job.latest : job.latest + shift);
                    one.writeInt(job.failures);
                    final ArrayList<JobWorkItem> work = new ArrayList<>(job.given);
                    work.addAll(job.waiting);
                    one.writeTypedList(work);
                    one.marshall();  // refuse data that live only in this process
                    all.writeInt(one.dataSize());
                    all.appendFrom(one, 0, one.dataSize());
                    count++;
                } catch (RuntimeException e) {
                    Log.w(KkServices.TAG, "job " + job.info.getId() + " cannot outlive this process: " + e.getMessage());
                } finally {
                    one.recycle();
                }
            }
            all.setDataPosition(countAt);
            all.writeInt(count);
            all.setDataPosition(all.dataSize());
            out = a.startWrite();
            out.write(all.marshall());
            a.finishWrite(out);
        } catch (Exception e) {
            if (out != null) a.failWrite(out);
            Log.w(KkServices.TAG, "jobs not saved", e);
        } finally {
            all.recycle();
        }
    }
}
