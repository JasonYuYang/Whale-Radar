package tw.whaleradar.widget;

import android.app.Activity;
import android.appwidget.AppWidgetManager;
import android.content.ComponentName;
import android.os.Bundle;
import android.view.Gravity;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

/** 只是說明頁：這個 App 的功能都在主畫面小工具上。 */
public class MainActivity extends Activity {
    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        int pad = Math.round(24 * getResources().getDisplayMetrics().density);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER_VERTICAL);
        box.setPadding(pad, pad, pad, pad);
        box.setFitsSystemWindows(true);

        TextView text = new TextView(this);
        text.setTextSize(16);
        text.setText("大戶輪動雷達是主畫面小工具。\n\n長按主畫面空白處 → 小工具 → 大戶輪動雷達，"
                + "選中尺寸（前 3 人）或大尺寸（6 人）。\n\n加入後每 15 分鐘在背景自動更新，不必打開這個 App。");
        box.addView(text);

        AppWidgetManager m = AppWidgetManager.getInstance(this);
        if (m.isRequestPinAppWidgetSupported()) {
            box.addView(pinButton(m, "加入中尺寸", MediumWidget.class));
            box.addView(pinButton(m, "加入大尺寸", LargeWidget.class));
        }
        setContentView(box);
    }

    private Button pinButton(AppWidgetManager m, String label, Class<?> provider) {
        Button b = new Button(this);
        b.setText(label);
        b.setOnClickListener(v -> m.requestPinAppWidget(new ComponentName(this, provider), null, null));
        return b;
    }
}
