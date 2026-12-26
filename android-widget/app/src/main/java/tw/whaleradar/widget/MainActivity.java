package tw.whaleradar.widget;

import android.app.Activity;
import android.app.ActivityManager;
import android.appwidget.AppWidgetManager;
import android.content.ActivityNotFoundException;
import android.content.ComponentName;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.view.WindowInsets;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

/** 只是說明頁：這個 App 的功能都在主畫面小工具上。 */
public class MainActivity extends Activity {
    private TextView restrictedText;
    private Button restrictedButton;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        int pad = Math.round(24 * getResources().getDisplayMetrics().density);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER_VERTICAL);
        // 邊距 = 系統邊距（狀態列、導覽列、瀏海）+ 24dp
        box.setPadding(pad, pad, pad, pad);
        box.setOnApplyWindowInsetsListener((v, insets) -> {
            int left, top, right, bottom;
            if (Build.VERSION.SDK_INT >= 30) {
                android.graphics.Insets i = insets.getInsets(
                        WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                left = i.left;
                top = i.top;
                right = i.right;
                bottom = i.bottom;
            } else {
                left = insets.getSystemWindowInsetLeft();
                top = insets.getSystemWindowInsetTop();
                right = insets.getSystemWindowInsetRight();
                bottom = insets.getSystemWindowInsetBottom();
            }
            v.setPadding(left + pad, top + pad, right + pad, bottom + pad);
            return insets;
        });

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

        restrictedText = new TextView(this);
        restrictedText.setTextSize(16);
        restrictedText.setTextColor(Screen.DOWN);
        restrictedText.setPadding(0, pad, 0, 0);
        restrictedText.setText("這個 App 的背景活動目前被限制，小工具不會自動更新，按 ↻ 也可能沒反應。"
                + "請到設定把電池用量改成「不受限制」或「最佳化」。");
        box.addView(restrictedText);
        restrictedButton = new Button(this);
        restrictedButton.setText("前往設定");
        restrictedButton.setOnClickListener(v -> openSettings());
        box.addView(restrictedButton);

        setContentView(box);
    }

    @Override
    protected void onResume() {
        super.onResume();
        // 從設定回來時重新判斷
        boolean restricted = Build.VERSION.SDK_INT >= 28
                && getSystemService(ActivityManager.class).isBackgroundRestricted();
        int visibility = restricted ? View.VISIBLE : View.GONE;
        restrictedText.setVisibility(visibility);
        restrictedButton.setVisibility(visibility);
    }

    private void openSettings() {
        try {
            startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.fromParts("package", getPackageName(), null)));
        } catch (ActivityNotFoundException e) {
            startActivity(new Intent(Settings.ACTION_SETTINGS));
        }
    }

    private Button pinButton(AppWidgetManager m, String label, Class<?> provider) {
        Button b = new Button(this);
        b.setText(label);
        b.setOnClickListener(v -> m.requestPinAppWidget(new ComponentName(this, provider), null, null));
        return b;
    }
}
