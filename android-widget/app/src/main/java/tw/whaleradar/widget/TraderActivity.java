package tw.whaleradar.widget;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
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
    private Ui ui;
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
        ui = new Ui(this, 1f, 17, 24);
        // 背景和文字都用會跟著深淺色變的顏色，深色模式才不會變成白底白字
        getWindow().setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(getColor(R.color.card)));
        ScrollView scroll = new ScrollView(this);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        MainActivity.padForSystemBars(box, 20);
        scroll.addView(box);
        setContentView(scroll);

        Store.View view = App.store(this).view();
        Board board = view.board;
        Board.Entry d = board == null ? null : board.detail(address);
        JSONObject account = view.account(address), pos = account == null ? null : account.optJSONObject("pos");
        // 名單切換之後沒有評分：換成「他怎麼交易」。整頁只在這裡分一次
        boolean listed = board != null && board.source == Board.Source.LIST;
        String name = getIntent().getStringExtra(EXTRA_NAME);
        ui.text(box, name == null || name.isEmpty() ? address.substring(0, Math.min(6, address.length())) : name, 24, true, R.color.ink, 0);
        if (d != null) {
            ui.text(box, Screen.sub(d, pos, words) + (listed ? " · " + words.scorable(board.pool, board.total) : ""), 15, false, R.color.sub, 2);
        }
        TextView full = ui.text(box, address, 12, false, R.color.sub, 4);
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
        JSONObject info = d == null ? null : d.info();
        ZoneId zone = ZoneId.systemDefault();
        if (listed) {
            // 持倉時間寫在「他怎麼交易」，上面就不重複
            List<String> facts = Notes.book(info, words);
            facts.addAll(Notes.record(info, zone, words));
            know(box, info, facts, R.string.trader_know_when_list);
            ui.heading(box, R.string.trader_day);
            for (String s : Notes.day(d == null ? null : d.file, board.changeUsd, words)) ui.text(box, "· " + s, 14, false, R.color.ink, 4);
            ui.text(box, getString(R.string.trader_day_note, board.dataTime > 0 ? words.md(board.dataTime, zone) + " " + Screen.hm(board.dataTime, zone) : "—"), 12, false, R.color.sub, 6);
            habits(box, d, d == null ? "" : Screen.brief(d, pos, words), zone);
        } else {
            know(box, info, Notes.facts(info, zone, words), R.string.trader_know_when);
            score(box, d == null ? null : d.file);
        }

        ui.heading(box, R.string.trader_positions);
        positions = section(box);
        ui.heading(box, R.string.trader_trades);
        trades = section(box);
        ui.text(box, getString(R.string.disclaimer), 12, false, R.color.sub, 24);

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
        ui.text(s, getString(R.string.trader_loading), 14, false, R.color.sub, 0);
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
            show(positions, () -> ui.text(positions, getString(R.string.trader_unavailable), 14, false, R.color.down, 0));
            return;
        }
        Trader.Account other = null;
        try {
            other = Trader.account(Api.accountState(Api.NET, address, OTHER_DEX));
        } catch (Exception ignored) {
        }
        Trader.Account o = other;
        show(positions, () -> {
            ui.text(positions, getString(R.string.trader_account, words.money(main.equity), words.money(main.notional)), 14, false, R.color.ink, 0);
            if (main.positions.isEmpty()) ui.text(positions, getString(R.string.trader_flat), 14, false, R.color.sub, 6);
            for (Trader.Pos p : main.positions) position(p);
            if (o == null) {
                ui.text(positions, getString(R.string.trader_other_fail), 12, false, R.color.stale, 10);
            } else if (!o.positions.isEmpty()) {
                ui.text(positions, getString(R.string.trader_other, OTHER_DEX) + "　"
                        + getString(R.string.trader_account, words.money(o.equity), words.money(o.notional)), 13, true, R.color.sub, 14);
                for (Trader.Pos p : o.positions) position(p);
            }
        });
    }

    private void position(Trader.Pos p) {
        ui.text(positions, getString(R.string.trader_pos_head, words.side(p.isLong), p.coin, words.money(p.value), p.leverage),
                15, true, p.isLong ? R.color.up : R.color.down, 12);
        ui.text(positions, getString(R.string.trader_pos_px, price(p.entry), price(p.mark), words.signed(p.upnl)),
                13, false, p.upnl < 0 ? R.color.down : R.color.ink, 2);
        // 資金費：API 的數字是付出去的，顯示成對他的盈虧（付出是負的）
        ui.text(positions, getString(R.string.trader_pos_liq,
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
            show(trades, () -> ui.text(trades, getString(R.string.trader_unavailable), 14, false, R.color.down, 0));
            return;
        }
        long first = earliest;
        show(trades, () -> {
            if (list.isEmpty()) {
                ui.text(trades, getString(R.string.trader_trades_none), 14, false, R.color.sub, 0);
                return;
            }
            double fees = 0;
            for (Trader.Trade t : list) fees += t.fee;
            ui.text(trades, getString(R.string.trader_trades_sum, words.signed(Trader.realized(list)), words.money(fees), count),
                    14, false, R.color.ink, 0);
            int shown = 0;
            for (Trader.Trade t : list) {
                if (shown++ >= MAX_LINES) break;
                String line = getString(R.string.trader_trade_row, words.md(t.last, zone), words.dir(t.dir), t.coin,
                        words.money(t.notional), price(t.avgPx()));
                if (t.pnl != 0) line += "　" + getString(R.string.trader_trade_pnl, words.signed(t.pnl));
                ui.text(trades, line, 13, false, t.pnl < 0 ? R.color.down : t.pnl > 0 ? R.color.up : R.color.ink, 8);
            }
            ui.text(trades, getString(R.string.trader_trades_note, MAX_PAGES * Api.FILL_PAGE,
                    words.md(first, zone) + " " + Screen.hm(first, zone)), 12, false, R.color.sub, 12);
        });
    }

    /** 跟單前要知道的事：沒讀到的項目、警示、不帶評價的事實。 */
    private void know(LinearLayout box, JSONObject info, List<String> facts, int whenRes) {
        ui.heading(box, R.string.trader_know);
        if (info == null) {
            ui.text(box, getString(R.string.trader_know_none), 14, false, R.color.sub, 0);
            return;
        }
        List<Notes.Note> warn = Notes.warnings(info, ZoneId.systemDefault(), words);
        String unread = Notes.unread(info, words);
        if (!unread.isEmpty()) ui.text(box, "⚠ " + unread, 14, true, R.color.warn, 6);
        for (Notes.Note n : warn) ui.text(box, "⚠ " + n.tag + "　" + n.line, 14, true, R.color.warn, 6);
        if (warn.isEmpty() && unread.isEmpty()) ui.text(box, getString(R.string.trader_know_clear), 14, false, R.color.sub, 0);
        for (String f : facts) ui.text(box, "· " + f, 13, false, R.color.ink, 6);
        ui.text(box, getString(whenRes), 12, false, R.color.sub, 6);
    }

    /** 名單切換後：他怎麼交易（習慣，不是成績）。 */
    private void habits(LinearLayout box, Board.Entry d, String side, ZoneId zone) {
        ui.heading(box, R.string.trader_habits);
        for (String h : Notes.habits(d, side, zone, words)) ui.text(box, "· " + h, 14, false, R.color.ink, 4);
        if (d == null) ui.text(box, getString(R.string.trader_habits_none), 14, false, R.color.sub, 0);
        ui.text(box, getString(R.string.trader_habits_note), 12, false, R.color.sub, 6);
    }

    /** 切換前：排名檔的評分明細。 */
    private void score(LinearLayout box, JSONObject d) {
        ui.heading(box, R.string.trader_score);
        JSONObject p = d == null ? null : d.optJSONObject("parts");
        if (p == null) {
            ui.text(box, getString(R.string.trader_score_none), 14, false, R.color.sub, 0);
            return;
        }
        part(box, getString(R.string.trader_sharpe, num(d.optDouble("sharpe"), 2)), p.optInt("sharpe"));
        part(box, getString(R.string.trader_dd, num(d.optDouble("drawdown"), 1)), p.optInt("drawdown"));
        part(box, getString(R.string.trader_risk, num(d.optDouble("leverage"), 1)), p.optInt("risk"));
        part(box, getString(R.string.trader_win, num(d.optDouble("winDays"), 0)), p.optInt("consistency"));
        ui.text(box, getString(R.string.trader_days, d.optInt("days")), 12, false, R.color.sub, 6);
    }

    private void part(LinearLayout box, String what, int beats) {
        ui.text(box, what + "　·　" + getString(R.string.trader_beats, beats), 14, false, R.color.ink, 4);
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
