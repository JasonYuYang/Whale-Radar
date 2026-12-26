package tw.whaleradar.widget;

import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.Context;
import android.os.Bundle;

abstract class RadarWidget extends AppWidgetProvider {
    @Override
    public void onUpdate(Context context, AppWidgetManager manager, int[] ids) {
        Context c = context.getApplicationContext();
        Jobs.ensurePeriodic(c);
        // 剛加入、或背景排程被系統拖延時，順便補一次更新
        if (System.currentTimeMillis() - Store.lastBegin(c) > 5 * 60 * 1000L) Jobs.updateNow(c);
        else Render.all(c);
    }

    @Override
    public void onAppWidgetOptionsChanged(Context context, AppWidgetManager manager, int id, Bundle options) {
        Render.all(context.getApplicationContext());
    }

    @Override
    public void onDisabled(Context context) {
        Context c = context.getApplicationContext();
        if (!Jobs.hasWidgets(c)) Jobs.cancelAll(c);
    }
}
