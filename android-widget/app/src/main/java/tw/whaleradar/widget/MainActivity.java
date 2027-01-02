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

/** 只是說明頁：這個 App 的功能都在主畫面小工具上。 */
public class MainActivity extends Activity {
    private TextView restrictedText;
    private TextView restrictedButton;
    private TextView risk;
    private Ui ui;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().setBackgroundDrawable(new ColorDrawable(getColor(R.color.card)));
        Words words = Words.of(getString(R.string.lang));
        ui = new Ui(this, 1f, 18, 28);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        padForSystemBars(box, 20);

        ui.text(box, getString(R.string.help_page_title), 26, true, R.color.ink, 8);

        // 背景被限制時小工具不會更新，這件事比說明重要，放最上面
        restrictedText = ui.text(box, getString(R.string.main_restricted), 15, false, R.color.down, 18);
        restrictedButton = new TextView(this);
        restrictedButton.setText(R.string.main_settings);
        restrictedButton.setTextSize(15);
        restrictedButton.setTypeface(Typeface.DEFAULT_BOLD);
        restrictedButton.setTextColor(getColor(R.color.accent));
        restrictedButton.setGravity(Gravity.CENTER);
        restrictedButton.setPadding(0, ui.dp(13), 0, ui.dp(13));
        restrictedButton.setBackground(round(R.color.btn, 12, 0));
        restrictedButton.setOnClickListener(v -> openSettings());
        box.addView(restrictedButton, margin(10, 0));

        // 那一行風險：小工具上點它會開完整推理；Android 8–11 的小工具放不下那一行，從這裡進去
        risk = ui.label("", 15, true, R.color.ink);
        risk.setPadding(ui.dp(14), ui.dp(12), ui.dp(14), ui.dp(4));
        TextView more = ui.label(getString(R.string.alerts_open), 13, true, R.color.accent);
        more.setPadding(ui.dp(14), 0, ui.dp(14), ui.dp(12));
        LinearLayout riskCard = new LinearLayout(this);
        riskCard.setOrientation(LinearLayout.VERTICAL);
        riskCard.setBackground(round(R.color.btn, 14, 0));
        riskCard.addView(risk);
        riskCard.addView(more);
        riskCard.setOnClickListener(v -> startActivity(new Intent(this, AlertsActivity.class)));
        box.addView(riskCard, margin(16, 0));

        // 30 天個人追蹤只有這一個入口：結果不放在小工具和名單旁邊
        LinearLayout followCard = new LinearLayout(this);
        followCard.setOrientation(LinearLayout.VERTICAL);
        followCard.setBackground(round(R.color.btn, 14, 0));
        followCard.setPadding(ui.dp(14), ui.dp(12), ui.dp(14), ui.dp(12));
        followCard.addView(ui.label(getString(R.string.follow_title), 15, true, R.color.ink));
        followCard.addView(ui.label(getString(R.string.follow_open), 13, true, R.color.accent));
        followCard.setOnClickListener(v -> startActivity(new Intent(this, FollowActivity.class)));
        box.addView(followCard, margin(10, 0));

        // 還沒放小工具的人是來加入的：按鈕放最上面。已經放了的人是來看說明的：按鈕放圖解後面
        boolean fresh = !Jobs.hasWidgets(this);
        if (fresh) addSection(box);

        // 圖解：一列和小工具一樣的示例，每個數字標上編號，下面照編號解釋
        box.addView(demo(words), margin(14, 0));
        String[] legend = getResources().getStringArray(R.array.help_legend);
        ui.heading(box, R.string.help_legend_title);
        for (int i = 0; i < legend.length; i++) numbered(box, i + 1, legend[i], R.color.accent);

        if (!fresh) addSection(box);

        // 橘色警示：一張卡，一列一項，左邊是畫面上的字、右邊是意思
        ui.heading(box, R.string.help_flags_title);
        ui.text(box, getString(R.string.help_flags_intro), 14, false, R.color.ink, 0);
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(round(R.color.btn, 14, 0));
        String[] flags = getResources().getStringArray(R.array.help_flags);
        for (int i = 0; i < flags.length; i++) {
            if (i > 0) {
                View line = new View(this);
                line.setBackgroundColor(getColor(R.color.line));
                card.addView(line, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, Math.max(1, ui.dp(1) / 2)));
            }
            String[] kv = flags[i].split("\\|", 2);
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setPadding(ui.dp(14), ui.dp(12), ui.dp(14), ui.dp(12));
            TextView k = ui.label(kv[0], 13, true, R.color.warn);
            row.addView(k, new LinearLayout.LayoutParams(ui.dp(92), LinearLayout.LayoutParams.WRAP_CONTENT));
            TextView v = ui.label(kv.length > 1 ? kv[1] : "", 14, false, R.color.ink);
            v.setLineSpacing(0, 1.15f);
            row.addView(v, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
            card.addView(row);
        }
        box.addView(card, margin(10, 0));
        ui.text(box, getString(R.string.help_flags_note), 13, false, R.color.sub, 10);

        ui.heading(box, R.string.help_use_title);
        String[] steps = getResources().getStringArray(R.array.help_steps);
        for (int i = 0; i < steps.length; i++) numbered(box, i + 1, steps[i], R.color.ink);

        ui.heading(box, R.string.help_title);
        ui.text(box, getString(R.string.help_what), 14.5f, false, R.color.ink, 0).setLineSpacing(0, 1.2f);
        ui.text(box, getString(R.string.disclaimer), 12, false, R.color.sub, 20);

        android.widget.ScrollView scroll = new android.widget.ScrollView(this);
        scroll.addView(box);
        setContentView(scroll);
    }

    /** 加到主畫面：兩張有尺寸示意的卡，並排。 */
    private void addSection(LinearLayout box) {
        AppWidgetManager m = AppWidgetManager.getInstance(this);
        ui.heading(box, R.string.help_add_title);
        if (m.isRequestPinAppWidgetSupported()) {
            LinearLayout tiles = new LinearLayout(this);
            tiles.setOrientation(LinearLayout.HORIZONTAL);
            tiles.addView(tile(m, R.string.main_add_large, R.string.help_tile_large, 44, true, LargeWidget.class), weight(0, 6));
            tiles.addView(tile(m, R.string.main_add_medium, R.string.help_tile_medium, 24, false, MediumWidget.class), weight(6, 0));
            box.addView(tiles, margin(4, 0));
        }
        ui.text(box, getString(R.string.help_add_hint), 13, false, R.color.sub, 10);
    }

    /** 一列和小工具一樣的示例，數字是示例、不是真資料，所以標「示例」。 */
    private View demo(Words w) {
        LinearLayout wrap = new LinearLayout(this);
        wrap.setOrientation(LinearLayout.VERTICAL);
        wrap.setBackground(round(R.color.btn, 16, 0));
        wrap.setPadding(ui.dp(10), ui.dp(10), ui.dp(10), ui.dp(12));
        wrap.addView(ui.label(getString(R.string.sample_tag), 11, true, R.color.sub));

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setBackground(round(R.color.card, 12, 0));
        row.setPadding(ui.dp(12), ui.dp(10), ui.dp(10), ui.dp(10));

        LinearLayout left = new LinearLayout(this);
        left.setOrientation(LinearLayout.VERTICAL);
        left.addView(marked(ui.label("0xdcd6", 15, true, R.color.ink), 1));
        left.addView(marked(ui.label(w.place("2", w.sideLabel(Side.SHORT)) + " · " + w.onList(5), 11.5f, false, R.color.sub), 2));
        left.addView(marked(ui.label(getString(R.string.help_demo_tag), 10.5f, true, R.color.warn), 6));
        row.addView(left, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));

        android.widget.ImageView spark = new android.widget.ImageView(this);
        spark.setImageResource(R.drawable.spark_up);
        spark.setColorFilter(getColor(R.color.up_line));
        row.addView(under(spark, 3, ui.dp(44), ui.dp(20)));

        LinearLayout value = new LinearLayout(this);
        value.setOrientation(LinearLayout.VERTICAL);
        value.setGravity(Gravity.END);
        value.addView(ui.label(w.money(1_450_000), 14, true, R.color.ink));
        TextView pill = ui.label(w.side(false) + " HYPE" + w.more(1), 10.5f, true, R.color.pill_ink);
        pill.setBackgroundResource(R.drawable.pill_down);
        pill.setPadding(ui.dp(5), ui.dp(1), ui.dp(5), ui.dp(1));
        value.addView(pill);
        row.addView(under(value, 4, LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        row.addView(under(ui.label("74.5%", 12, true, R.color.sub), 5, LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        wrap.addView(row, margin(6, 0));
        return wrap;
    }

    /** 編號後面接文字。 */
    private View marked(TextView t, int n) {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.HORIZONTAL);
        l.setGravity(Gravity.CENTER_VERTICAL);
        l.setPadding(0, ui.dp(1), 0, ui.dp(1));
        // 編號放前面：螢幕窄、字放大時被截掉的是文字尾巴，不是編號
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(side(10), side(10));
        p.rightMargin = ui.dp(4);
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
        p.bottomMargin = ui.dp(3);
        l.addView(badge(n, R.color.accent, 10), p);
        l.addView(v, new LinearLayout.LayoutParams(w, h));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.leftMargin = ui.dp(8);
        l.setLayoutParams(lp);
        return l;
    }

    private TextView badge(int n, int color, float sp) {
        TextView b = ui.label(String.valueOf(n), sp, true, R.color.card);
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
        TextView t = ui.label("", 14.5f, false, R.color.ink);
        t.setLineSpacing(0, 1.2f);
        // 圓點對第一行文字的中線，用這支手機實際字型的行高算
        android.graphics.Paint.FontMetricsInt fm = t.getPaint().getFontMetricsInt();
        LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(side(12), side(12));
        bp.rightMargin = ui.dp(10);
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
        t.setPadding(ui.dp(10), ui.dp(14), ui.dp(10), ui.dp(12));
        t.setBackground(round(primary ? R.color.accent : R.color.btn, 14, 0));
        int ink = primary ? R.color.card : R.color.ink;
        FrameLayout slot = new FrameLayout(this);
        View block = new View(this);
        GradientDrawable d = round(ink, 6, 0);
        d.setAlpha(primary ? 230 : 70);
        block.setBackground(d);
        slot.addView(block, new FrameLayout.LayoutParams(ui.dp(44), ui.dp(blockDp), Gravity.CENTER));
        t.addView(slot, new LinearLayout.LayoutParams(ui.dp(44), ui.dp(44)));
        TextView name = ui.label(getString(title), 15, true, ink);
        name.setGravity(Gravity.CENTER);
        name.setPadding(0, ui.dp(8), 0, 0);
        t.addView(name);
        TextView s = ui.label(getString(sub), 12, false, ink);
        s.setGravity(Gravity.CENTER);
        s.setAlpha(primary ? 0.85f : 0.6f);
        t.addView(s);
        t.setContentDescription(getString(title));
        t.setOnClickListener(v -> m.requestPinAppWidget(new ComponentName(this, provider), null, null));
        return t;
    }

    private LinearLayout.LayoutParams margin(int topDp, int bottomDp) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        p.topMargin = ui.dp(topDp);
        p.bottomMargin = ui.dp(bottomDp);
        return p;
    }

    private LinearLayout.LayoutParams weight(int leftDp, int rightDp) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1);
        p.leftMargin = ui.dp(leftDp);
        p.rightMargin = ui.dp(rightDp);
        return p;
    }

    private GradientDrawable round(int color, int radiusDp, int unused) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(getColor(color));
        d.setCornerRadius(ui.dp(radiusDp));
        return d;
    }

    /** 編號圓點的邊長跟著字級走：使用者把系統字體放大時不會切到數字。 */
    private int side(float sp) {
        return Math.round(android.util.TypedValue.applyDimension(android.util.TypedValue.COMPLEX_UNIT_SP, sp * 1.6f, getResources().getDisplayMetrics()));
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
        Screen.RiskLine line = Screen.riskLine(App.store(this).loadAlerts(), App.CLOCK.now(), java.time.ZoneId.systemDefault(), Words.of(getString(R.string.lang)));
        risk.setText(line == null ? getString(R.string.alerts_never) : line.shown);
        risk.setTextColor(getColor(line != null && line.warn ? R.color.warn : R.color.ink));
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
