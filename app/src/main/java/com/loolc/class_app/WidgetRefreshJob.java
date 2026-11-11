package com.loolc.class_app;

import android.app.job.JobInfo;
import android.app.job.JobParameters;
import android.app.job.JobScheduler;
import android.app.job.JobService;
import android.content.ComponentName;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.os.PersistableBundle;
import android.os.SystemClock;
import android.util.Log;

import org.json.JSONObject;

import java.time.LocalDate;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

/** 系统调度每日课程同步及桌面组件更新。 */
public final class WidgetRefreshJob extends JobService {
    private static final int WIDGET_JOB = 0x4c4f4f4c;
    private static final int DAILY_JOB = 0x4c4f4f4d;
    private static final int BOUNDARY_JOB = 0x4c4f4f4f;
    private static final String BOUNDARY_AT = "boundary_at";
    private static final String CLOCK_OFFSET = "clock_offset";
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Map<Integer, Run> runs = new ConcurrentHashMap<>();

    static synchronized void ensureDaily(Context context) {
        if (new WidgetScheduleStore(context).meta() == null) return;
        JobScheduler scheduler = (JobScheduler) context.getSystemService(Context.JOB_SCHEDULER_SERVICE);
        if (scheduler == null || scheduler.getPendingJob(DAILY_JOB) != null) return;
        scheduler.schedule(new JobInfo.Builder(DAILY_JOB, new ComponentName(context, WidgetRefreshJob.class))
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                .setPeriodic(TimeUnit.DAYS.toMillis(1), TimeUnit.HOURS.toMillis(4))
                .setBackoffCriteria(TimeUnit.MINUTES.toMillis(30), JobInfo.BACKOFF_POLICY_EXPONENTIAL)
                .setPersisted(true)
                .build());
    }

    static synchronized void enqueue(Context context) {
        if (ScheduleWidgetProvider.ids(context).length == 0) return;
        JobScheduler scheduler = (JobScheduler) context.getSystemService(Context.JOB_SCHEDULER_SERVICE);
        if (scheduler == null || scheduler.getPendingJob(WIDGET_JOB) != null) return;
        scheduler.schedule(new JobInfo.Builder(WIDGET_JOB, new ComponentName(context, WidgetRefreshJob.class))
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                .setBackoffCriteria(TimeUnit.MINUTES.toMillis(30), JobInfo.BACKOFF_POLICY_EXPONENTIAL)
                .build());
    }

    static synchronized void scheduleBoundary(Context context, long boundaryAt) {
        JobScheduler scheduler = context.getSystemService(JobScheduler.class);
        if (scheduler == null) return;
        try {
            long now = System.currentTimeMillis();
            long clockOffset = now - SystemClock.elapsedRealtime();
            JobInfo pending = scheduler.getPendingJob(BOUNDARY_JOB);
            if (pending != null && pending.getExtras().getLong(BOUNDARY_AT) == boundaryAt
                    && Math.abs(pending.getExtras().getLong(CLOCK_OFFSET) - clockOffset) < 1000L) return;

            PersistableBundle extras = new PersistableBundle();
            extras.putLong(BOUNDARY_AT, boundaryAt);
            extras.putLong(CLOCK_OFFSET, clockOffset);
            JobInfo job = new JobInfo.Builder(BOUNDARY_JOB, new ComponentName(context, WidgetRefreshJob.class))
                    .setMinimumLatency(Math.max(0L, boundaryAt - now))
                    .setPersisted(true)
                    .setExtras(extras)
                    .build();
            if (scheduler.schedule(job) != JobScheduler.RESULT_SUCCESS) {
                Log.w("loolc-widget", "Unable to schedule widget boundary job");
            }
        } catch (RuntimeException exception) {
            Log.w("loolc-widget", "Unable to schedule widget boundary job", exception);
        }
    }

    static synchronized void cancelBoundary(Context context) {
        JobScheduler scheduler = context.getSystemService(JobScheduler.class);
        if (scheduler != null) scheduler.cancel(BOUNDARY_JOB);
    }

    static synchronized void cancel(Context context) {
        JobScheduler scheduler = (JobScheduler) context.getSystemService(Context.JOB_SCHEDULER_SERVICE);
        if (scheduler != null) {
            scheduler.cancel(WIDGET_JOB);
            scheduler.cancel(BOUNDARY_JOB);
        }
    }

    static synchronized void cancelAll(Context context) {
        JobScheduler scheduler = (JobScheduler) context.getSystemService(Context.JOB_SCHEDULER_SERVICE);
        if (scheduler != null) {
            scheduler.cancel(WIDGET_JOB);
            scheduler.cancel(DAILY_JOB);
        }
    }

    @Override public boolean onStartJob(JobParameters params) {
        if (params.getJobId() == BOUNDARY_JOB) {
            ScheduleWidgetProvider.updateAll(this);
            return false;
        }
        Run run = new Run(params);
        runs.put(params.getJobId(), run);
        run.task = executor.submit(() -> {
            boolean retry = false;
            try {
                SchoolClient client = SchoolClient.getInstance(this);
                boolean daily = params.getJobId() == DAILY_JOB;
                JSONObject meta = (daily ? client.refreshSession() : client.session()).getJSONObject("meta");
                ensureDaily(this);
                WidgetScheduleStore store = new WidgetScheduleStore(this);
                LocalDate today = LocalDate.now();
                int currentWeek = store.weekFor(today);
                Set<Integer> weeks = new LinkedHashSet<>();
                weeks.add(currentWeek);
                weeks.add(daily ? currentWeek + 1 : store.weekFor(today.plusDays(1)));
                for (int week : weeks) {
                    if (Thread.currentThread().isInterrupted()) break;
                    if (week >= 1 && week <= meta.optInt("totalWeeks")) {
                        JSONObject snapshot = client.schedule(week, daily);
                        if (snapshot.getJSONArray("warnings").length() > 0) retry = true;
                    }
                }
            } catch (ApiError exception) {
                if (exception.status == 401) cancelAll(this);
                else retry = true;
            } catch (Exception exception) {
                retry = true;
            } finally {
                ScheduleWidgetProvider.updateAll(this);
                boolean needsRetry = retry;
                main.post(() -> {
                    if (runs.remove(params.getJobId(), run)) jobFinished(params, needsRetry);
                });
            }
        });
        return true;
    }

    @Override public boolean onStopJob(JobParameters params) {
        Run run = runs.get(params.getJobId());
        if (run != null && run.params == params && runs.remove(params.getJobId(), run)) {
            if (run.task != null) run.task.cancel(true);
        }
        return new WidgetScheduleStore(this).meta() != null
                && (params.getJobId() == DAILY_JOB || ScheduleWidgetProvider.ids(this).length > 0);
    }

    @Override public void onDestroy() {
        executor.shutdownNow();
        runs.clear();
        main.removeCallbacksAndMessages(null);
        super.onDestroy();
    }

    private static final class Run {
        final JobParameters params;
        volatile Future<?> task;
        Run(JobParameters params) { this.params = params; }
    }
}
