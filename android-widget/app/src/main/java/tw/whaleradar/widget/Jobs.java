package tw.whaleradar.widget;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.app.job.JobInfo;
import android.app.job.JobScheduler;
import android.appwidget.AppWidgetManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.PersistableBundle;

import java.time.LocalDate;
import java.time.ZoneId;

/** 背景排程：每 15 分鐘（Android 允許的最短週期）更新、按鈕立刻更新、午夜重畫。 */
final class Jobs {
    static final String ACTION_REFRESH = "tw.whaleradar.widget.REFRESH";
    static final String ACTION_MIDNIGHT = "tw.whaleradar.widget.MIDNIGHT";
    private static final int PERIODIC_ID = 1;
    private static final long PERIOD_MS = 15 * 60 * 1000L;

    private Jobs() {}

    static boolean hasWidgets(Context c) {
        AppWidgetManager m = AppWidgetManager.getInstance(c);
        return m.getAppWidgetIds(new ComponentName(c, MediumWidget.class)).length > 0
                || m.getAppWidgetIds(new ComponentName(c, LargeWidget.class)).length > 0;
    }

    static void ensurePeriodic(Context c) {
        JobScheduler js = c.getSystemService(JobScheduler.class);
        if (js.getPendingJob(PERIODIC_ID) != null) return;
        js.schedule(new JobInfo.Builder(PERIODIC_ID, new ComponentName(c, UpdateJob.class))
                .setPeriodic(PERIOD_MS)
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                .setPersisted(true)
                .build());
    }

    /** 立刻做一次更新（按鈕、剛加入小工具）。 */
    static void updateNow(Context context) {
        Context c = context.getApplicationContext();
        long seq = Updater.begin(c);
        PersistableBundle extras = new PersistableBundle();
        extras.putLong("seq", seq);
        extras.putLong("proc", Updater.PROC);
        ComponentName job = new ComponentName(c, UpdateJob.class);
        int id = 100 + (int) (seq % 100_000);
        JobScheduler js = c.getSystemService(JobScheduler.class);
        // 先試「加急」工作；額度用完就改排一般工作；都不行才直接開執行緒
        boolean ok = Build.VERSION.SDK_INT >= 31
                && schedule(js, new JobInfo.Builder(id, job).setExtras(extras).setExpedited(true));
        if (!ok) ok = schedule(js, new JobInfo.Builder(id, job).setExtras(extras).setOverrideDeadline(0));
        if (!ok) new Thread(() -> Updater.run(c, seq)).start();
    }

    private static boolean schedule(JobScheduler js, JobInfo.Builder b) {
        try {
            return js.schedule(b.build()) == JobScheduler.RESULT_SUCCESS;
        } catch (RuntimeException e) {
            return false;
        }
    }

    static void scheduleMidnight(Context c) {
        AlarmManager am = c.getSystemService(AlarmManager.class);
        PendingIntent pi = PendingIntent.getBroadcast(c, 1,
                new Intent(c, EventReceiver.class).setAction(ACTION_MIDNIGHT),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        long at = LocalDate.now().plusDays(1).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli() + 500;
        try {
            if (Build.VERSION.SDK_INT < 31 || am.canScheduleExactAlarms()) {
                am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi);
                return;
            }
        } catch (SecurityException ignored) {
        }
        am.setWindow(AlarmManager.RTC_WAKEUP, at, 60_000, pi);
    }

    static void cancelAll(Context c) {
        c.getSystemService(JobScheduler.class).cancel(PERIODIC_ID);
        c.getSystemService(AlarmManager.class).cancel(PendingIntent.getBroadcast(c, 1,
                new Intent(c, EventReceiver.class).setAction(ACTION_MIDNIGHT),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE));
    }
}
