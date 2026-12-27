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
        getWindow().setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(getColor(R.color.card)));
        int pad = Math.round(24 * getResources().getDisplayMetrics().density);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        padForSystemBars(box, 24);

        TextView text = new TextView(this);
        text.setTextSize(16);
        text.setTextColor(getColor(R.color.ink));
        text.setText(R.string.main_intro);
        box.addView(text);

        AppWidgetManager m = AppWidgetManager.getInstance(this);
        if (m.isRequestPinAppWidgetSupported()) {
            box.addView(pinButton(m, getString(R.string.main_add_medium), MediumWidget.class));
            box.addView(pinButton(m, getString(R.string.main_add_large), LargeWidget.class));
        }

        restrictedText = new TextView(this);
        restrictedText.setTextSize(16);
        restrictedText.setTextColor(getColor(R.color.down));
        restrictedText.setPadding(0, pad, 0, 0);
        restrictedText.setText(R.string.main_restricted);
        box.addView(restrictedText);
        restrictedButton = new Button(this);
        restrictedButton.setText(R.string.main_settings);
        restrictedButton.setOnClickListener(v -> openSettings());
        box.addView(restrictedButton);

        // 說明：這是什麼、每個數字的意思、怎麼用
        section(box, R.string.help_title, R.string.help_what);
        section(box, R.string.help_legend_title, R.string.help_legend);
        section(box, R.string.help_flags_title, R.string.help_flags);
        section(box, R.string.help_use_title, R.string.help_use);
        TextView note = new TextView(this);
        note.setTextSize(12);
        note.setTextColor(getColor(R.color.sub));
        note.setPadding(0, pad, 0, 0);
        note.setText(R.string.disclaimer);
        box.addView(note);

        android.widget.ScrollView scroll = new android.widget.ScrollView(this);
        scroll.addView(box);
        setContentView(scroll);
    }

    private void section(LinearLayout box, int title, int body) {
        int pad = Math.round(24 * getResources().getDisplayMetrics().density);
        TextView t = new TextView(this);
        t.setTextSize(19);
        t.setTextColor(getColor(R.color.ink));
        t.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        t.setPadding(0, pad, 0, pad / 3);
        t.setText(title);
        box.addView(t);
        TextView b = new TextView(this);
        b.setTextSize(15);
        b.setTextColor(getColor(R.color.ink));
        b.setLineSpacing(0, 1.15f);
        b.setText(body);
        box.addView(b);
    }

    /** 邊距 = 系統邊距（狀態列、導覽列、瀏海）+ dp。 */
    static void padForSystemBars(View box, int dp) {
        int pad = Math.round(dp * box.getResources().getDisplayMetrics().density);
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
    }

    @Override
    protected void onResume() {
        super.onResume();
        // 從設定回來時重新判斷
        boolean restricted = Jobs.restricted(this);
        // 順便重畫：逾時的「更新中」在這裡拿掉
        if (Jobs.hasWidgets(this)) Render.all(getApplicationContext());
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
