package tw.whaleradar.widget;

import android.app.job.JobParameters;
import android.app.job.JobService;
import android.content.Context;
import android.os.PersistableBundle;

public class UpdateJob extends JobService {
    @Override
    public boolean onStartJob(JobParameters params) {
        Context c = getApplicationContext();
        PersistableBundle x = params.getExtras();
        // 按鈕觸發的在按下時就已經顯示「更新中」；週期性的現在才開始
        boolean manual = x.containsKey(Jobs.EXTRA_BUSY);
        long busyId = manual ? x.getLong(Jobs.EXTRA_BUSY) : App.updater(c).announce();
        App.runner(c).start(params.getJobId(), manual, busyId, () -> jobFinished(params, false));
        return true;
    }

    @Override
    public boolean onStopJob(JobParameters params) {
        // 停掉那次更新（之後不會寫入）；按鈕觸發的請系統重排
        return App.runner(getApplicationContext()).stop(params.getJobId());
    }
}
