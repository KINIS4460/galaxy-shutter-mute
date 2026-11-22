package com.shuttermute.app;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.job.JobInfo;
import android.app.job.JobParameters;
import android.app.job.JobScheduler;
import android.app.job.JobService;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;

public class GuardJobService extends JobService {
    private static final int JOB_PERIODIC = 100;
    private static final int JOB_SOON = 101;
    private static final String CHANNEL = "guard";

    public static boolean isEnabled(Context c) {
        return AdbHelper.prefs(c).getBoolean("guard", true);
    }

    public static void setEnabled(Context c, boolean on) {
        AdbHelper.prefs(c).edit().putBoolean("guard", on).apply();
        if (on) {
            schedule(c);
            checkSoon(c);
        } else {
            JobScheduler js = c.getSystemService(JobScheduler.class);
            js.cancel(JOB_PERIODIC);
            js.cancel(JOB_SOON);
        }
    }

    public static void schedule(Context c) {
        if (!isEnabled(c) || !AdbHelper.isPaired(c)) return;
        JobScheduler js = c.getSystemService(JobScheduler.class);
        if (js.getPendingJob(JOB_PERIODIC) != null) return;
        js.schedule(new JobInfo.Builder(JOB_PERIODIC, new ComponentName(c, GuardJobService.class))
                .setPeriodic(60 * 60 * 1000L, 20 * 60 * 1000L)
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_UNMETERED)
                .setPersisted(true)
                .build());
    }

    public static void checkSoon(Context c) {
        if (!isEnabled(c) || !AdbHelper.isPaired(c)) return;
        JobScheduler js = c.getSystemService(JobScheduler.class);
        js.schedule(new JobInfo.Builder(JOB_SOON, new ComponentName(c, GuardJobService.class))
                .setMinimumLatency(20_000)
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_UNMETERED)
                .setBackoffCriteria(5 * 60 * 1000L, JobInfo.BACKOFF_POLICY_EXPONENTIAL)
                .build());
    }

    @Override
    public boolean onStartJob(JobParameters params) {
        if (!isEnabled(this) || !AdbHelper.isPaired(this)) return false;
        new Thread(() -> {
            boolean retry = false;
            try {
                String v = AdbHelper.readValueDirect(this);
                if (v == null) v = AdbHelper.readValue(this);
                if (!"0".equals(v)) {
                    String nv = AdbHelper.setShutterMuted(this, true);
                    if ("0".equals(nv)) notify("셔터음이 다시 켜져 있어서 자동으로 껐어요.");
                    else retry = params.getJobId() == JOB_SOON;
                }
            } catch (Exception e) {
                if (params.getJobId() == JOB_SOON) retry = true;
                else notifyFailOnce(e.getMessage());
            }
            jobFinished(params, retry);
        }).start();
        return true;
    }

    @Override
    public boolean onStopJob(JobParameters params) {
        return true;
    }

    private void notifyFailOnce(String msg) {
        long last = AdbHelper.prefs(this).getLong("lastFail", 0);
        if (System.currentTimeMillis() - last < 12 * 60 * 60 * 1000L) return;
        AdbHelper.prefs(this).edit().putLong("lastFail", System.currentTimeMillis()).apply();
        notify("셔터음이 켜져 있는데 자동으로 끄지 못했어요. 앱을 열어주세요.\n" + msg);
    }

    private void notify(String text) {
        NotificationManager nm = getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel(CHANNEL, "자동 보호", NotificationManager.IMPORTANCE_DEFAULT));
        PendingIntent open = PendingIntent.getActivity(this, 3, new Intent(this, MainActivity.class),
                PendingIntent.FLAG_IMMUTABLE);
        nm.notify(10, new Notification.Builder(this, CHANNEL)
                .setSmallIcon(R.drawable.ic_stat)
                .setContentTitle("카메라 무음")
                .setContentText(text)
                .setStyle(new Notification.BigTextStyle().bigText(text))
                .setContentIntent(open)
                .setAutoCancel(true)
                .build());
    }
}
