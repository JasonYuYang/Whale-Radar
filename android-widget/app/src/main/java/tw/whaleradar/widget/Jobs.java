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
import android.os.Handler;
import android.os.Looper;
import android.os.PersistableBundle;
import android.os.SystemClock;

import java.time.LocalDate;
import java.time.ZoneId;

/** 背景排程：每 15 分鐘（Android 允許的最短週期）更新、按鈕立刻更新、午夜重畫。 */
final class Jobs {
    static final String ACTION_REFRESH = "tw.whaleradar.widget.REFRESH";
    static final String ACTION_MIDNIGHT = "tw.whaleradar.widget.MIDNIGHT";
    static final String ACTION_BUSY_TIMEOUT = "tw.whaleradar.widget.BUSY_TIMEOUT";
    static final String EXTRA_BUSY = "busy";
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final Object BUSY_TOKEN = new Object();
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

    /** 立刻做一次更新（按鈕、剛加入小工具）。這裡只顯示「更新中」並排工作；序號等真正開始讀才領。 */
    static void updateNow(Context context) {
        Context c = context.getApplicationContext();
        long busyId = App.updater(c).announce();
        PersistableBundle extras = new PersistableBundle();
        extras.putLong(EXTRA_BUSY, busyId);
        ComponentName job = new ComponentName(c, UpdateJob.class);
        int id = 100 + (int) (busyId % 100_000);
        JobScheduler js = c.getSystemService(JobScheduler.class);
        // 先試「加急」工作；額度用完就改排一般工作；都不行才直接開執行緒
        boolean ok = Build.VERSION.SDK_INT >= 31
                && schedule(js, new JobInfo.Builder(id, job).setExtras(extras).setExpedited(true));
        if (!ok) ok = schedule(js, new JobInfo.Builder(id, job).setExtras(extras).setOverrideDeadline(0));
        if (!ok) new Thread(() -> App.updater(c).run(busyId, new Store.Run())).start();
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

    /**
     * 「更新中」到期時要主動重畫（改成「更新失敗」）。鬧鐘在行程被關掉後仍會響；
     * 行程還活著時另外用 Handler 再保險一次。
     *
     * @param deadline 最早到期的時間（elapsedRealtime）；0 表示目前沒有「更新中」
     */
    static void scheduleBusyTimeout(Context c, long deadline, long elapsed) {
        AlarmManager am = c.getSystemService(AlarmManager.class);
        PendingIntent pi = PendingIntent.getBroadcast(c, 2,
                new Intent(c, EventReceiver.class).setAction(ACTION_BUSY_TIMEOUT),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        MAIN.removeCallbacksAndMessages(BUSY_TOKEN);
        if (deadline == 0) {
            am.cancel(pi);
            return;
        }
        long at = deadline + 250;
        MAIN.postAtTime(() -> Render.all(c), BUSY_TOKEN, SystemClock.uptimeMillis() + (at - elapsed));
        try {
            if (Build.VERSION.SDK_INT < 31 || am.canScheduleExactAlarms()) {
                am.setExactAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, at, pi);
                return;
            }
        } catch (SecurityException ignored) {
        }
        am.setWindow(AlarmManager.ELAPSED_REALTIME_WAKEUP, at, 1_000, pi);
    }

    static void cancelAll(Context c) {
        c.getSystemService(JobScheduler.class).cancel(PERIODIC_ID);
        AlarmManager am = c.getSystemService(AlarmManager.class);
        am.cancel(PendingIntent.getBroadcast(c, 1,
                new Intent(c, EventReceiver.class).setAction(ACTION_MIDNIGHT),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE));
        am.cancel(PendingIntent.getBroadcast(c, 2,
                new Intent(c, EventReceiver.class).setAction(ACTION_BUSY_TIMEOUT),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE));
    }
}
