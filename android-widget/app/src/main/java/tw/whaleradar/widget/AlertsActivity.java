package tw.whaleradar.widget;

import android.app.Activity;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.widget.LinearLayout;
import android.widget.ScrollView;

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
    private Ui ui;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        words = Words.of(getString(R.string.lang));
        zone = ZoneId.systemDefault();
        ui = new Ui(this, 1.15f, 17, 24);
        getWindow().setBackgroundDrawable(new ColorDrawable(getColor(R.color.card)));
        ScrollView scroll = new ScrollView(this);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        MainActivity.padForSystemBars(box, 20);
        scroll.addView(box);
        setContentView(scroll);

        Store.View view = App.store(this).view();
        JSONObject alerts = view.alerts == null ? null : view.alerts.optJSONObject("v");
        // 那一行和各邊人數都用 Screen 算好的，這一頁不自己再算一次
        Screen screen = Screen.of(view, App.CLOCK.now(), 0, false, zone, words);
        Screen.RiskLine risk = screen.riskLine;
        ui.text(box, getString(R.string.alerts_title), 26, true, R.color.ink, 8);

        boolean current = risk != null && risk.line.current();
        if (risk == null) {
            ui.text(box, getString(R.string.alerts_never), 15, false, R.color.sub, 14);
        } else {
            ui.text(box, risk.text, 18, true, risk.warn ? R.color.warn : R.color.ink, 14);
            if (risk.line.dataTime > 0) {
                ui.text(box, getString(R.string.alerts_data, at(risk.line.dataTime), at(risk.line.goodUntil)), 13, false, R.color.sub, 4);
                // 過期、檔案自己說不完整、或這次沒讀到：下面的內容不是現在的，要明講
                if (!current || risk.line.old) {
                    ui.text(box, getString(current ? R.string.alerts_old : R.string.alerts_stale, at(risk.line.dataTime)), 14, true, R.color.down, 10);
                }
            }
        }
        ui.text(box, getString(R.string.alerts_source), 13, false, R.color.sub, 10);

        if (!screen.consensus.isEmpty()) {
            ui.heading(box, R.string.alerts_sides);
            ui.text(box, screen.consensus, 14, false, R.color.ink, 0);
            ui.text(box, getString(R.string.alerts_sides_note), 12, false, R.color.sub, 4);
        }

        List<Live.Card> cards = Live.cards(alerts);
        ui.heading(box, R.string.alerts_cards);
        if (cards.isEmpty()) ui.text(box, getString(alerts == null ? R.string.alerts_never : R.string.alerts_none), 14, false, R.color.sub, 0);
        // 1.7.3 之前的檔案，卡片上的時間是 UTC，而且沒寫
        String cardZone = getString(alerts != null && "Asia/Taipei".equals(alerts.optString("cardTimes")) ? R.string.zone_taipei : R.string.zone_utc);
        for (Live.Card c : cards) card(box, c, current, cardZone);
        ui.text(box, getString(R.string.disclaimer), 12, false, R.color.sub, 24);
    }

    private void card(LinearLayout box, Live.Card c, boolean current, String cardZone) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(getColor(R.color.btn));
        bg.setCornerRadius(ui.dp(14));
        card.setBackground(bg);
        card.setPadding(ui.dp(14), ui.dp(12), ui.dp(14), ui.dp(14));
        int ink = current ? R.color.ink : R.color.sub;
        String kind = words.cardKind(c.code);
        ui.text(card, c.coin + (kind.isEmpty() ? "" : "　" + kind), 17, true, current && c.risk ? R.color.warn : ink, 0);

        part(card, R.string.alerts_act, ink);
        ui.text(card, c.act, 15, true, ink, 2);
        part(card, R.string.alerts_why, ink);
        ui.text(card, c.why, 14, false, ink, 2);

        part(card, getString(R.string.alerts_facts, cardZone), ink);
        for (Live.Fact f : c.facts) {
            String who = f.who.length() >= 10 ? f.who.substring(0, 6) + "…" + f.who.substring(f.who.length() - 4) + "　" : "";
            ui.text(card, "· " + f.t + "　" + who + f.text, 13.5f, false, ink, 3);
        }
        if (c.more > 0) ui.text(card, getString(R.string.alerts_more, c.more), 12, false, R.color.sub, 3);

        part(card, R.string.alerts_steps, ink);
        int n = 0;
        for (Live.Step s : c.steps) {
            ui.text(card, ++n + ". " + s.q, 13.5f, true, ink, 6);
            if (!s.a.isEmpty()) ui.text(card, s.a, 13.5f, false, ink, 2);
            for (Live.Check x : s.list) {
                ui.text(card, "· " + x.kind + "：" + x.text, 13.5f, false, ink, 3);
                ui.text(card, "　" + getString(x.pass ? R.string.alerts_pass : R.string.alerts_fail) + x.why, 12.5f, false, R.color.sub, 1);
            }
        }

        part(card, R.string.alerts_against, ink);
        for (String a : c.against) ui.text(card, "· " + a, 13.5f, false, ink, 3);

        part(card, R.string.alerts_drop, ink);
        ui.text(card, getString(R.string.alerts_until, c.drop, c.until, cardZone), 13.5f, false, ink, 2);

        part(card, R.string.alerts_time, ink);
        ui.text(card, at(c.dataTime), 13.5f, false, current ? R.color.ink : R.color.down, 2);

        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        p.topMargin = ui.dp(12);
        box.addView(card, p);
    }

    private String at(long ms) {
        return ms <= 0 ? "—" : words.md(ms, zone) + " " + Screen.hm(ms, zone);
    }

    private void part(LinearLayout box, int res, int color) {
        part(box, getString(res), color);
    }

    private void part(LinearLayout box, String text, int color) {
        ui.text(box, text, 12, true, color == R.color.ink ? R.color.accent : R.color.sub, 12);
    }
}
