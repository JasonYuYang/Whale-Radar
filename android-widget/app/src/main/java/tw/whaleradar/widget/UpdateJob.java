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
        // 按鈕觸發的更新已經在按下時領了序號；行程若中途被回收就重新領
        long seq = x.getLong("proc", 0) == Updater.PROC && x.getLong("seq", 0) > 0
                ? x.getLong("seq")
                : Updater.begin(c);
        new Thread(() -> {
            Updater.run(c, seq);
            jobFinished(params, false);
        }).start();
        return true;
    }

    @Override
    public boolean onStopJob(JobParameters params) {
        return false; // 已經在跑的更新會自己跑完
    }
}
