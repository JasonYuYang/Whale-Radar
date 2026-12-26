package tw.whaleradar.widget;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** 按鈕、午夜、改時間／時區、開機。 */
public class EventReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        Context c = context.getApplicationContext();
        if (!Jobs.hasWidgets(c)) return;
        if (Jobs.ACTION_REFRESH.equals(intent.getAction())) {
            Jobs.updateNow(c);
            return;
        }
        // 其餘都只是重畫：讓不是今天的時間帶上日期、重新判斷排名是否過期
        Jobs.ensurePeriodic(c);
        Render.all(c);
    }
}
