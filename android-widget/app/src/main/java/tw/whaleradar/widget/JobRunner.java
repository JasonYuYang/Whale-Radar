package tw.whaleradar.widget;

import java.util.HashMap;
import java.util.Map;

/** 背景工作的開始與停止。和 Android 的 JobService 分開，才能在 JVM 上測。 */
final class JobRunner {
    private static final class Job {
        final Store.Run run = new Store.Run();
        final boolean manual;
        final long busyId;
        boolean over;

        Job(boolean manual, long busyId) {
            this.manual = manual;
            this.busyId = busyId;
        }
    }

    private final Store store;
    private final Updater updater;
    private final Map<Integer, Job> jobs = new HashMap<>();

    JobRunner(Store store, Updater updater) {
        this.store = store;
        this.updater = updater;
    }

    /**
     * @param manual   按鈕觸發的（被系統中斷時要重排）
     * @param finished 跑完時呼叫一次；被停止的工作不會呼叫
     */
    Thread start(int jobId, boolean manual, long busyId, Runnable finished) {
        Job job = new Job(manual, busyId);
        synchronized (jobs) {
            jobs.put(jobId, job);
        }
        Thread t = new Thread(() -> {
            updater.run(busyId, job.run);
            // 和 stop() 鎖同一個：不會在被停止之後才回報完成
            synchronized (jobs) {
                if (jobs.get(jobId) == job) jobs.remove(jobId);
                if (store.stopped(job.run)) return;
                job.over = true;
                finished.run();
            }
        });
        t.start();
        return t;
    }

    /**
     * 系統要求停止：那次更新之後不會再寫入。
     *
     * @return 要不要請系統重排。按鈕觸發的要；週期性的等下一次就好。
     */
    boolean stop(int jobId) {
        Job job;
        synchronized (jobs) {
            job = jobs.remove(jobId);
            if (job == null || job.over) return false;
            store.stop(job.run);
        }
        // 週期性的不重排，「更新中」現在就拿掉；按鈕的留著等重排（最多 60 秒）
        if (!job.manual) store.done(job.busyId);
        updater.redraw();
        return job.manual;
    }
}
