package com.compat10.hello;

import android.annotation.TargetApi;
import android.app.job.JobInfo;
import android.app.job.JobParameters;
import android.app.job.JobScheduler;
import android.app.job.JobService;
import android.app.job.JobWorkItem;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.util.Log;

// background job: work handed in (same as JobIntentService), one need network, one is cancelled in time,
// one ask to run again. log only ("job:")
@TargetApi(26)
public class TestJob extends JobService {
    private static boolean sAgain;

    static String start(Context c) {
        final JobScheduler s = c.getSystemService(JobScheduler.class);
        final ComponentName me = new ComponentName(c, TestJob.class);
        final JobInfo work = new JobInfo.Builder(1, me).setOverrideDeadline(0).build();
        s.enqueue(work, new JobWorkItem(new Intent("one")));
        s.enqueue(work, new JobWorkItem(new Intent("two")));
        s.schedule(new JobInfo.Builder(2, me).setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).setMinimumLatency(1000).build());
        s.schedule(new JobInfo.Builder(3, me).setMinimumLatency(3000).build());
        final int waiting = s.getAllPendingJobs().size();
        s.cancel(3);
        s.schedule(new JobInfo.Builder(4, me).setBackoffCriteria(10000, JobInfo.BACKOFF_POLICY_LINEAR).build());
        s.schedule(new JobInfo.Builder(5, me).setMinimumLatency(25000).build());  // for next process
        if (waiting < 2) throw new IllegalStateException(waiting + " jobs waiting");
        return waiting + " jobs waiting";
    }

    @Override public boolean onStartJob(final JobParameters p) {
        Log.i("compat10hello", "job: " + p.getJobId() + " runs in " + android.os.Process.myPid()
                + (p.getJobId() == 2 ? ", network " + p.getNetwork() : ""));
        if (p.getJobId() == 1) {
            new Thread(() -> {
                for (JobWorkItem w; (w = p.dequeueWork()) != null; ) {
                    Log.i("compat10hello", "job: work " + w.getIntent().getAction());
                    p.completeWork(w);
                }
                Log.i("compat10hello", "job: no more work");
            }).start();
            return true;
        }
        if (p.getJobId() == 4) {
            Log.i("compat10hello", "job: 4 " + (sAgain ? "came again" : "asks to run again"));
            jobFinished(p, !sAgain);
            sAgain = true;
            return true;
        }
        return false;
    }

    @Override public boolean onStopJob(JobParameters p) {
        Log.i("compat10hello", "job: " + p.getJobId() + " stopped");
        return true;
    }
}
