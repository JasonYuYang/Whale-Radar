package tw.whaleradar.widget;

import android.app.Activity;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.time.ZoneId;
import java.util.List;

/**
 * 點最上面那一行開的頁：那一行本身，和每一張卡的完整推理（動作、理由、事實、推理步驟、反對證據、作廢條件、資料時間）。
 * 內容全部來自已存的 alerts.json，這裡不產生任何判斷，也不連網。
 */
public class AlertsActivity extends Activity {
    private Words words;
    private ZoneId zone;
    private long now;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        words = Words.of(getString(R.string.lang));
        zone = ZoneId.systemDefault();
        now = App.CLOCK.now();
        getWindow().setBackgroundDrawable(new ColorDrawable(getColor(R.color.card)));
        ScrollView scroll = new ScrollView(this);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        MainActivity.padForSystemBars(box, 20);
        scroll.addView(box);
        setContentView(scroll);

        JSONObject view = App.store(this).view();
        JSONObject saved = view.optJSONObject("alerts"), alerts = saved == null ? null : saved.optJSONObject("v");
        Screen screen = Screen.of(view, now, 0, false, zone, words);
        text(box, getString(R.string.alerts_title), 26, true, R.color.ink, 8);

        Live.Line line = Live.line(saved, now);
        if (line == null) {
            text(box, getString(R.string.alerts_never), 15, false, R.color.sub, 14);
        } else {
            text(box, words.risk(line), 18, true, "none".equals(line.code) ? R.color.ink : R.color.warn, 14);
            if (line.dataTime > 0) {
                text(box, getString(R.string.alerts_data, at(line.dataTime),
                        at(Screen.parseInstant(alerts == null ? "" : alerts.optString("goodUntil")))), 13, false, R.color.sub, 4);
            }
        }
        boolean current = Live.current(saved, now);
        // 過期、檔案自己說不完整、或這次沒讀到：下面的內容不是現在的，要明講
        if (line != null && (!current || line.old) && line.dataTime > 0) {
            text(box, getString(current ? R.string.alerts_old : R.string.alerts_stale, at(line.dataTime)), 14, true, R.color.down, 10);
        }
        text(box, getString(R.string.alerts_source), 13, false, R.color.sub, 10);

        if (!screen.consensus.isEmpty()) {
            heading(box, R.string.alerts_sides);
            text(box, screen.consensus, 14, false, R.color.ink, 0);
            text(box, getString(R.string.alerts_sides_note), 12, false, R.color.sub, 4);
        }

        List<JSONObject> cards = Live.cards(alerts);
        heading(box, R.string.alerts_cards);
        if (cards.isEmpty()) text(box, getString(alerts == null ? R.string.alerts_never : R.string.alerts_none), 14, false, R.color.sub, 0);
        for (JSONObject c : cards) card(box, c, current);
        text(box, getString(R.string.disclaimer), 12, false, R.color.sub, 24);
    }

    private void card(LinearLayout box, JSONObject c, boolean current) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(getColor(R.color.btn));
        bg.setCornerRadius(dp(14));
        card.setBackground(bg);
        card.setPadding(dp(14), dp(12), dp(14), dp(14));
        int ink = current ? R.color.ink : R.color.sub;
        // 還沒有代碼的舊檔：急跌的卡看得出來，其餘的只寫幣名
        String kind = words.cardKind(c.optString("code", "risk".equals(c.optString("level")) ? "risk" : ""));
        text(card, c.optString("coin") + (kind.isEmpty() ? "" : "　" + kind), 17, true,
                current && "risk".equals(c.optString("level")) ? R.color.warn : ink, 0);

        part(card, R.string.alerts_act, ink);
        text(card, c.optString("act"), 15, true, ink, 2);
        part(card, R.string.alerts_why, ink);
        text(card, c.optString("why"), 14, false, ink, 2);

        part(card, R.string.alerts_facts, ink);
        JSONArray facts = c.optJSONArray("facts");
        for (int i = 0; facts != null && i < facts.length(); i++) {
            JSONObject f = facts.optJSONObject(i);
            if (f == null) continue;
            String who = f.optString("who");
            text(card, "· " + f.optString("t") + "　" + (who.length() >= 10 ? who.substring(0, 6) + "…" + who.substring(who.length() - 4) + "　" : "")
                    + f.optString("text"), 13.5f, false, ink, 3);
        }
        if (c.optInt("more") > 0) text(card, getString(R.string.alerts_more, c.optInt("more")), 12, false, R.color.sub, 3);

        part(card, R.string.alerts_steps, ink);
        JSONArray steps = c.optJSONArray("steps");
        for (int i = 0; steps != null && i < steps.length(); i++) {
            JSONObject s = steps.optJSONObject(i);
            if (s == null) continue;
            text(card, (i + 1) + ". " + s.optString("q"), 13.5f, true, ink, 6);
            if (!s.optString("a").isEmpty()) text(card, s.optString("a"), 13.5f, false, ink, 2);
            JSONArray list = s.optJSONArray("list");
            for (int k = 0; list != null && k < list.length(); k++) {
                JSONObject x = list.optJSONObject(k);
                if (x == null) continue;
                text(card, "· " + x.optString("kind") + "：" + x.optString("text"), 13.5f, false, ink, 3);
                text(card, "　" + getString(x.optBoolean("pass") ? R.string.alerts_pass : R.string.alerts_fail) + x.optString("why"), 12.5f, false, R.color.sub, 1);
            }
        }

        part(card, R.string.alerts_against, ink);
        JSONArray against = c.optJSONArray("against");
        for (int i = 0; against != null && i < against.length(); i++) text(card, "· " + against.optString(i), 13.5f, false, ink, 3);

        part(card, R.string.alerts_drop, ink);
        text(card, getString(R.string.alerts_until, c.optString("drop"), c.optString("until")), 13.5f, false, ink, 2);

        part(card, R.string.alerts_time, ink);
        text(card, at(Screen.parseInstant(c.optString("dataTime"))), 13.5f, false, current ? R.color.ink : R.color.down, 2);

        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        p.topMargin = dp(12);
        box.addView(card, p);
    }

    private String at(long ms) {
        return ms <= 0 ? "—" : words.md(ms, zone) + " " + Screen.hm(ms, zone);
    }

    private void part(LinearLayout box, int res, int color) {
        text(box, getString(res), 12, true, color == R.color.ink ? R.color.accent : R.color.sub, 12);
    }

    private void heading(LinearLayout box, int res) {
        text(box, getString(res), 17, true, R.color.ink, 24);
    }

    private int dp(float v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    private TextView text(LinearLayout box, String s, float sp, boolean bold, int color, int topDp) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(sp);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setTextColor(getColor(color));
        t.setLineSpacing(0, 1.15f);
        t.setPadding(0, dp(topDp), 0, 0);
        box.addView(t);
        return t;
    }
}
