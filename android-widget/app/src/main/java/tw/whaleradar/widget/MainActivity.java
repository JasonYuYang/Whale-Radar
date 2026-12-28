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
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONObject;

/** 只是說明頁：這個 App 的功能都在主畫面小工具上。 */
public class MainActivity extends Activity {
    private TextView restrictedText;
    private TextView restrictedButton;
    private TextView risk;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().setBackgroundDrawable(new ColorDrawable(getColor(R.color.card)));
        Words words = Words.of(getString(R.string.lang));
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        padForSystemBars(box, 20);

        text(box, getString(R.string.help_page_title), 26, true, R.color.ink, 8);

        // 背景被限制時小工具不會更新，這件事比說明重要，放最上面
        restrictedText = text(box, getString(R.string.main_restricted), 15, false, R.color.down, 18);
        restrictedButton = new TextView(this);
        restrictedButton.setText(R.string.main_settings);
        restrictedButton.setTextSize(15);
        restrictedButton.setTypeface(Typeface.DEFAULT_BOLD);
        restrictedButton.setTextColor(getColor(R.color.accent));
        restrictedButton.setGravity(Gravity.CENTER);
        restrictedButton.setPadding(0, dp(13), 0, dp(13));
        restrictedButton.setBackground(round(R.color.btn, 12, 0));
        restrictedButton.setOnClickListener(v -> openSettings());
        box.addView(restrictedButton, margin(10, 0));

        // 那一行風險：小工具上點它會開完整推理；Android 8–11 的小工具放不下那一行，從這裡進去
        risk = label("", 15, true, R.color.ink);
        risk.setPadding(dp(14), dp(12), dp(14), dp(4));
        TextView more = label(getString(R.string.alerts_open), 13, true, R.color.accent);
        more.setPadding(dp(14), 0, dp(14), dp(12));
        LinearLayout riskCard = new LinearLayout(this);
        riskCard.setOrientation(LinearLayout.VERTICAL);
        riskCard.setBackground(round(R.color.btn, 14, 0));
        riskCard.addView(risk);
        riskCard.addView(more);
        riskCard.setOnClickListener(v -> startActivity(new Intent(this, AlertsActivity.class)));
        box.addView(riskCard, margin(16, 0));

        // 還沒放小工具的人是來加入的：按鈕放最上面。已經放了的人是來看說明的：按鈕放圖解後面
        boolean fresh = !Jobs.hasWidgets(this);
        if (fresh) addSection(box);

        // 圖解：一列和小工具一樣的示例，每個數字標上編號，下面照編號解釋
        box.addView(demo(words), margin(14, 0));
        String[] legend = getResources().getStringArray(R.array.help_legend);
        heading(box, R.string.help_legend_title);
        for (int i = 0; i < legend.length; i++) numbered(box, i + 1, legend[i], R.color.accent);

        if (!fresh) addSection(box);

        // 橘色警示：一張卡，一列一項，左邊是畫面上的字、右邊是意思
        heading(box, R.string.help_flags_title);
        text(box, getString(R.string.help_flags_intro), 14, false, R.color.ink, 0);
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(round(R.color.btn, 14, 0));
        String[] flags = getResources().getStringArray(R.array.help_flags);
        for (int i = 0; i < flags.length; i++) {
            if (i > 0) {
                View line = new View(this);
                line.setBackgroundColor(getColor(R.color.line));
                card.addView(line, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, Math.max(1, dp(1) / 2)));
            }
            String[] kv = flags[i].split("\\|", 2);
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setPadding(dp(14), dp(12), dp(14), dp(12));
            TextView k = label(kv[0], 13, true, R.color.warn);
            row.addView(k, new LinearLayout.LayoutParams(dp(92), LinearLayout.LayoutParams.WRAP_CONTENT));
            TextView v = label(kv.length > 1 ? kv[1] : "", 14, false, R.color.ink);
            v.setLineSpacing(0, 1.15f);
            row.addView(v, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
            card.addView(row);
        }
        box.addView(card, margin(10, 0));
        text(box, getString(R.string.help_flags_note), 13, false, R.color.sub, 10);

        heading(box, R.string.help_use_title);
        String[] steps = getResources().getStringArray(R.array.help_steps);
        for (int i = 0; i < steps.length; i++) numbered(box, i + 1, steps[i], R.color.ink);

        heading(box, R.string.help_title);
        text(box, getString(R.string.help_what), 14.5f, false, R.color.ink, 0).setLineSpacing(0, 1.2f);
        text(box, getString(R.string.disclaimer), 12, false, R.color.sub, 20);

        android.widget.ScrollView scroll = new android.widget.ScrollView(this);
        scroll.addView(box);
        setContentView(scroll);
    }

    /** 加到主畫面：兩張有尺寸示意的卡，並排。 */
    private void addSection(LinearLayout box) {
        AppWidgetManager m = AppWidgetManager.getInstance(this);
        heading(box, R.string.help_add_title);
        if (m.isRequestPinAppWidgetSupported()) {
            LinearLayout tiles = new LinearLayout(this);
            tiles.setOrientation(LinearLayout.HORIZONTAL);
            tiles.addView(tile(m, R.string.main_add_large, R.string.help_tile_large, 44, true, LargeWidget.class), weight(0, 6));
            tiles.addView(tile(m, R.string.main_add_medium, R.string.help_tile_medium, 24, false, MediumWidget.class), weight(6, 0));
            box.addView(tiles, margin(4, 0));
        }
        text(box, getString(R.string.help_add_hint), 13, false, R.color.sub, 10);
    }

    /** 一列和小工具一樣的示例，數字是示例、不是真資料，所以標「示例」。 */
    private View demo(Words w) {
        LinearLayout wrap = new LinearLayout(this);
        wrap.setOrientation(LinearLayout.VERTICAL);
        wrap.setBackground(round(R.color.btn, 16, 0));
        wrap.setPadding(dp(10), dp(10), dp(10), dp(12));
        wrap.addView(label(getString(R.string.sample_tag), 11, true, R.color.sub));

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setBackground(round(R.color.card, 12, 0));
        row.setPadding(dp(12), dp(10), dp(10), dp(10));

        LinearLayout left = new LinearLayout(this);
        left.setOrientation(LinearLayout.VERTICAL);
        left.addView(marked(label("0xdcd6", 15, true, R.color.ink), 1));
        left.addView(marked(label(w.place("2", w.sideLabel("偏空")), 11.5f, false, R.color.sub), 2));
        left.addView(marked(label(getString(R.string.help_demo_tag), 10.5f, true, R.color.warn), 6));
        row.addView(left, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));

        android.widget.ImageView spark = new android.widget.ImageView(this);
        spark.setImageResource(R.drawable.spark_up);
        spark.setColorFilter(getColor(R.color.up_line));
        row.addView(under(spark, 3, dp(44), dp(20)));

        LinearLayout value = new LinearLayout(this);
        value.setOrientation(LinearLayout.VERTICAL);
        value.setGravity(Gravity.END);
        value.addView(label(w.money(1_450_000), 14, true, R.color.ink));
        TextView pill = label(w.side(false) + " HYPE +1", 10.5f, true, R.color.pill_ink);
        pill.setBackgroundResource(R.drawable.pill_down);
        pill.setPadding(dp(5), dp(1), dp(5), dp(1));
        value.addView(pill);
        row.addView(under(value, 4, LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        row.addView(under(label("74.5%", 12, true, R.color.sub), 5, LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        wrap.addView(row, margin(6, 0));
        return wrap;
    }

    /** 編號後面接文字。 */
    private View marked(TextView t, int n) {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.HORIZONTAL);
        l.setGravity(Gravity.CENTER_VERTICAL);
        l.setPadding(0, dp(1), 0, dp(1));
        // 編號放前面：螢幕窄、字放大時被截掉的是文字尾巴，不是編號
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(side(10), side(10));
        p.rightMargin = dp(4);
        l.addView(badge(n, R.color.accent, 10), p);
        t.setSingleLine(true);
        t.setEllipsize(android.text.TextUtils.TruncateAt.END);
        l.addView(t);
        return l;
    }

    /** 編號放在內容上面，置中。 */
    private View under(View v, int n, int w, int h) {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        l.setGravity(Gravity.CENTER_HORIZONTAL);
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(side(10), side(10));
        p.bottomMargin = dp(3);
        l.addView(badge(n, R.color.accent, 10), p);
        l.addView(v, new LinearLayout.LayoutParams(w, h));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.leftMargin = dp(8);
        l.setLayoutParams(lp);
        return l;
    }

    private TextView badge(int n, int color, float sp) {
        TextView b = label(String.valueOf(n), sp, true, R.color.card);
        b.setGravity(Gravity.CENTER);
        b.setIncludeFontPadding(false);
        GradientDrawable d = new GradientDrawable();
        d.setShape(GradientDrawable.OVAL);
        d.setColor(getColor(color));
        b.setBackground(d);
        return b;
    }

    /** 「標題|說明」一列：前面是編號，標題粗體。 */
    private void numbered(LinearLayout box, int n, String item, int color) {
        String[] kv = item.split("\\|", 2);
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        // 不對齊基線：對齊基線時圓點會被往下推，推多少看手機字型，Samsung 的字型會推到列的外面被切掉
        row.setBaselineAligned(false);
        TextView t = label("", 14.5f, false, R.color.ink);
        t.setLineSpacing(0, 1.2f);
        // 圓點對第一行文字的中線，用這支手機實際字型的行高算
        android.graphics.Paint.FontMetricsInt fm = t.getPaint().getFontMetricsInt();
        LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(side(12), side(12));
        bp.rightMargin = dp(10);
        bp.topMargin = Math.max(0, (fm.descent - fm.ascent - side(12)) / 2 + (fm.ascent - fm.top));
        row.addView(badge(n, color, 12), bp);
        android.text.SpannableString s = new android.text.SpannableString(kv.length > 1 ? kv[0] + "　" + kv[1] : kv[0]);
        if (kv.length > 1) s.setSpan(new android.text.style.StyleSpan(Typeface.BOLD), 0, kv[0].length(), 0);
        t.setText(s);
        row.addView(t, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        box.addView(row, margin(12, 0));
    }

    /** 加入小工具的卡：上面一塊示意尺寸，下面是名稱和一句說明。 */
    private View tile(AppWidgetManager m, int title, int sub, int blockDp, boolean primary, Class<?> provider) {
        LinearLayout t = new LinearLayout(this);
        t.setOrientation(LinearLayout.VERTICAL);
        t.setGravity(Gravity.CENTER_HORIZONTAL);
        t.setPadding(dp(10), dp(14), dp(10), dp(12));
        t.setBackground(round(primary ? R.color.accent : R.color.btn, 14, 0));
        int ink = primary ? R.color.card : R.color.ink;
        FrameLayout slot = new FrameLayout(this);
        View block = new View(this);
        GradientDrawable d = round(ink, 6, 0);
        d.setAlpha(primary ? 230 : 70);
        block.setBackground(d);
        slot.addView(block, new FrameLayout.LayoutParams(dp(44), dp(blockDp), Gravity.CENTER));
        t.addView(slot, new LinearLayout.LayoutParams(dp(44), dp(44)));
        TextView name = label(getString(title), 15, true, ink);
        name.setGravity(Gravity.CENTER);
        name.setPadding(0, dp(8), 0, 0);
        t.addView(name);
        TextView s = label(getString(sub), 12, false, ink);
        s.setGravity(Gravity.CENTER);
        s.setAlpha(primary ? 0.85f : 0.6f);
        t.addView(s);
        t.setContentDescription(getString(title));
        t.setOnClickListener(v -> m.requestPinAppWidget(new ComponentName(this, provider), null, null));
        return t;
    }

    private void heading(LinearLayout box, int res) {
        text(box, getString(res), 18, true, R.color.ink, 28);
    }

    private TextView label(String s, float sp, boolean bold, int color) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(getColor(color));
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }

    private TextView text(LinearLayout box, String s, float sp, boolean bold, int color, int topDp) {
        TextView t = label(s, sp, bold, color);
        box.addView(t, margin(topDp, 0));
        return t;
    }

    private LinearLayout.LayoutParams margin(int topDp, int bottomDp) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        p.topMargin = dp(topDp);
        p.bottomMargin = dp(bottomDp);
        return p;
    }

    private LinearLayout.LayoutParams weight(int leftDp, int rightDp) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1);
        p.leftMargin = dp(leftDp);
        p.rightMargin = dp(rightDp);
        return p;
    }

    private GradientDrawable round(int color, int radiusDp, int unused) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(getColor(color));
        d.setCornerRadius(dp(radiusDp));
        return d;
    }

    /** 編號圓點的邊長跟著字級走：使用者把系統字體放大時不會切到數字。 */
    private int side(float sp) {
        return Math.round(android.util.TypedValue.applyDimension(android.util.TypedValue.COMPLEX_UNIT_SP, sp * 1.6f, getResources().getDisplayMetrics()));
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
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
        // 那一行風險每次回到這一頁都重讀已存的檔，不停在開啟當時的樣子
        JSONObject view = App.store(this).view();
        Screen now = Screen.of(view, App.CLOCK.now(), 0, false, java.time.ZoneId.systemDefault(), Words.of(getString(R.string.lang)));
        risk.setText(now.risk.isEmpty() ? getString(R.string.alerts_never) : now.risk);
        risk.setTextColor(getColor(now.riskWarn ? R.color.warn : R.color.ink));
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
}
