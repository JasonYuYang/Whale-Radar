package tw.whaleradar.widget;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Bundle;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.Locale;

/** 點小工具的一行開的明細頁：評分明細、目前每一筆持倉、近 30 天成交。 */
public class TraderActivity extends Activity {
    static final String EXTRA_ADDRESS = "address", EXTRA_NAME = "name";
    private static final long DAY_MS = 24 * 3600 * 1000L;
    private static final int MAX_PAGES = 3, MAX_LINES = 150;
    /** HIP-3 的市場要另外查；目前只知道這一個。 */
    private static final String OTHER_DEX = "xyz";

    private Words words;
    private LinearLayout positions, trades;
    private volatile boolean gone;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        String address = getIntent().getStringExtra(EXTRA_ADDRESS);
        if (address == null || address.isEmpty()) {
            finish();
            return;
        }
        words = Words.of(getString(R.string.lang));
        // 背景和文字都用會跟著深淺色變的顏色，深色模式才不會變成白底白字
        getWindow().setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(getColor(R.color.card)));
        ScrollView scroll = new ScrollView(this);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        MainActivity.padForSystemBars(box, 20);
        scroll.addView(box);
        setContentView(scroll);

        JSONObject saved = App.store(this).view();
        JSONObject d = Store.detail(saved, address);
        // 名單切換之後沒有評分：換成「他怎麼交易」
        boolean listed = Live.listMode(saved);
        JSONObject live = saved.optJSONObject("addr") == null ? null : saved.optJSONObject("addr").optJSONObject(address);
        String side = d == null ? "" : words.sideLabel(Screen.sideOnRow(d.optJSONObject("side"), live == null ? null : live.optJSONObject("pos")));
        String name = getIntent().getStringExtra(EXTRA_NAME);
        text(box, name == null || name.isEmpty() ? address.substring(0, Math.min(6, address.length())) : name, 24, true, R.color.ink, 0);
        if (d != null && listed) {
            JSONObject rank = saved.optJSONObject("rank");
            text(box, words.place(String.valueOf(d.opt("rank")), side) + " · " + words.scorable(String.valueOf(rank.opt("ranked")), String.valueOf(rank.opt("total"))), 15, false, R.color.sub, 2);
        } else if (d != null) {
            text(box, words.sub(String.valueOf(d.opt("rank")), String.valueOf(d.opt("score"))), 15, false, R.color.sub, 2);
        }
        TextView full = text(box, address, 12, false, R.color.sub, 4);
        full.setTextIsSelectable(true);

        Button open = new Button(this);
        open.setText(R.string.trader_open);
        open.setAllCaps(false);
        open.setOnClickListener(v -> {
            try {
                startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse("https://app.hyperliquid.xyz/explorer/address/" + address)));
            } catch (ActivityNotFoundException ignored) {
            }
        });
        box.addView(open);

        // 跟單前要知道的事放最上面：先知道這是哪一種帳戶，再看分數
        JSONObject info = d == null ? null : d.optJSONObject("info");
        heading(box, R.string.trader_know);
        if (info == null) {
            text(box, getString(R.string.trader_know_none), 14, false, R.color.sub, 0);
        } else {
            List<Notes.Note> warn = Notes.warnings(info, ZoneId.systemDefault(), words);
            String unread = Notes.unread(info, words);
            if (!unread.isEmpty()) text(box, "⚠ " + unread, 14, true, R.color.warn, 6);
            for (Notes.Note n : warn) text(box, "⚠ " + n.tag + "　" + n.line, 14, true, R.color.warn, 6);
            if (warn.isEmpty() && unread.isEmpty()) text(box, getString(R.string.trader_know_clear), 14, false, R.color.sub, 0);
            for (String f : Notes.facts(info, ZoneId.systemDefault(), words, !listed)) text(box, "· " + f, 13, false, R.color.ink, 6);
            text(box, getString(listed ? R.string.trader_know_when_list : R.string.trader_know_when), 12, false, R.color.sub, 6);
        }

        if (listed) {
            heading(box, R.string.trader_habits);
            for (String h : Notes.habits(d, side, ZoneId.systemDefault(), words)) text(box, "· " + h, 14, false, R.color.ink, 4);
            if (d == null) text(box, getString(R.string.trader_habits_none), 14, false, R.color.sub, 0);
            text(box, getString(R.string.trader_habits_note), 12, false, R.color.sub, 6);
        } else {
        heading(box, R.string.trader_score);
        if (d == null || d.optJSONObject("parts") == null) {
            text(box, getString(R.string.trader_score_none), 14, false, R.color.sub, 0);
        } else {
            JSONObject p = d.optJSONObject("parts");
            score(box, getString(R.string.trader_sharpe, num(d.optDouble("sharpe"), 2)), p.optInt("sharpe"));
            score(box, getString(R.string.trader_dd, num(d.optDouble("drawdown"), 1)), p.optInt("drawdown"));
            score(box, getString(R.string.trader_risk, num(d.optDouble("leverage"), 1)), p.optInt("risk"));
            score(box, getString(R.string.trader_win, num(d.optDouble("winDays"), 0)), p.optInt("consistency"));
            text(box, getString(R.string.trader_days, d.optInt("days")), 12, false, R.color.sub, 6);
        }
        }

        heading(box, R.string.trader_positions);
        positions = section(box);
        heading(box, R.string.trader_trades);
        trades = section(box);
        text(box, getString(R.string.disclaimer), 12, false, R.color.sub, 24);

        new Thread(() -> loadPositions(address)).start();
        new Thread(() -> loadTrades(address)).start();
    }

    @Override
    protected void onDestroy() {
        gone = true;
        super.onDestroy();
    }

    private LinearLayout section(LinearLayout box) {
        LinearLayout s = new LinearLayout(this);
        s.setOrientation(LinearLayout.VERTICAL);
        text(s, getString(R.string.trader_loading), 14, false, R.color.sub, 0);
        box.addView(s);
        return s;
    }

    private void show(LinearLayout section, Runnable fill) {
        runOnUiThread(() -> {
            if (gone) return;
            section.removeAllViews();
            fill.run();
        });
    }

    private void loadPositions(String address) {
        Trader.Account main;
        try {
            main = Trader.account(Api.accountState(Api.NET, address, null));
        } catch (Exception e) {
            show(positions, () -> text(positions, getString(R.string.trader_unavailable), 14, false, R.color.down, 0));
            return;
        }
        Trader.Account other = null;
        try {
            other = Trader.account(Api.accountState(Api.NET, address, OTHER_DEX));
        } catch (Exception ignored) {
        }
        Trader.Account o = other;
        show(positions, () -> {
            text(positions, getString(R.string.trader_account, words.money(main.equity), words.money(main.notional)), 14, false, R.color.ink, 0);
            if (main.positions.isEmpty()) text(positions, getString(R.string.trader_flat), 14, false, R.color.sub, 6);
            for (Trader.Pos p : main.positions) position(p);
            if (o == null) {
                text(positions, getString(R.string.trader_other_fail), 12, false, R.color.stale, 10);
            } else if (!o.positions.isEmpty()) {
                text(positions, getString(R.string.trader_other, OTHER_DEX) + "　"
                        + getString(R.string.trader_account, words.money(o.equity), words.money(o.notional)), 13, true, R.color.sub, 14);
                for (Trader.Pos p : o.positions) position(p);
            }
        });
    }

    private void position(Trader.Pos p) {
        text(positions, getString(R.string.trader_pos_head, words.side(p.isLong), p.coin, words.money(p.value), p.leverage),
                15, true, p.isLong ? R.color.up : R.color.down, 12);
        text(positions, getString(R.string.trader_pos_px, price(p.entry), price(p.mark), words.signed(p.upnl)),
                13, false, p.upnl < 0 ? R.color.down : R.color.ink, 2);
        // 資金費：API 的數字是付出去的，顯示成對他的盈虧（付出是負的）
        text(positions, getString(R.string.trader_pos_liq,
                        p.liqPct == null ? getString(R.string.trader_no_liq) : Screen.percent(p.liqPct), words.signed(-p.funding)),
                13, false, p.liqPct != null && p.liqPct < 10 ? R.color.down : R.color.sub, 2);
    }

    private void loadTrades(String address) {
        List<Trader.Trade> list;
        int count;
        long earliest = Long.MAX_VALUE;
        ZoneId zone = ZoneId.systemDefault();
        try {
            JSONArray fills = Api.fills(Api.NET, address, System.currentTimeMillis() - 30 * DAY_MS, MAX_PAGES);
            count = fills.length();
            for (int i = 0; i < count; i++) earliest = Math.min(earliest, fills.getJSONObject(i).getLong("time"));
            list = Trader.trades(fills, zone);
        } catch (Exception e) {
            show(trades, () -> text(trades, getString(R.string.trader_unavailable), 14, false, R.color.down, 0));
            return;
        }
        long first = earliest;
        show(trades, () -> {
            if (list.isEmpty()) {
                text(trades, getString(R.string.trader_trades_none), 14, false, R.color.sub, 0);
                return;
            }
            double fees = 0;
            for (Trader.Trade t : list) fees += t.fee;
            text(trades, getString(R.string.trader_trades_sum, words.signed(Trader.realized(list)), words.money(fees), count),
                    14, false, R.color.ink, 0);
            int shown = 0;
            for (Trader.Trade t : list) {
                if (shown++ >= MAX_LINES) break;
                String line = getString(R.string.trader_trade_row, words.md(t.last, zone), words.dir(t.dir), t.coin,
                        words.money(t.notional), price(t.avgPx()));
                if (t.pnl != 0) line += "　" + getString(R.string.trader_trade_pnl, words.signed(t.pnl));
                text(trades, line, 13, false, t.pnl < 0 ? R.color.down : t.pnl > 0 ? R.color.up : R.color.ink, 8);
            }
            text(trades, getString(R.string.trader_trades_note, MAX_PAGES * Api.FILL_PAGE,
                    words.md(first, zone) + " " + Screen.hm(first, zone)), 12, false, R.color.sub, 12);
        });
    }

    private void score(LinearLayout box, String what, int beats) {
        text(box, what + "　·　" + getString(R.string.trader_beats, beats), 14, false, R.color.ink, 4);
    }

    private void heading(LinearLayout box, int res) {
        text(box, getString(res), 17, true, R.color.ink, 24);
    }

    private TextView text(LinearLayout box, String s, float sp, boolean bold, int color, int topDp) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(sp);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setTextColor(getColor(color));
        t.setPadding(0, Math.round(topDp * getResources().getDisplayMetrics().density), 0, 0);
        box.addView(t);
        return t;
    }

    private static String num(double v, int digits) {
        return Double.isNaN(v) ? "—" : String.format(Locale.US, "%." + digits + "f", v);
    }

    /** 價格：大的不要小數，小的留到看得出差別。 */
    static String price(double v) {
        double a = Math.abs(v);
        return a >= 1000 ? String.format(Locale.US, "%,.0f", v)
                : a >= 1 ? String.format(Locale.US, "%,.2f", v)
                : String.format(Locale.US, "%.4g", v);
    }
}
