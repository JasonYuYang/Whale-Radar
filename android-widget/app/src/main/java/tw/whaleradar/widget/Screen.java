package tw.whaleradar.widget;

import org.json.JSONArray;
import org.json.JSONObject;

import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 畫面上要出現的文字和顏色，從存下來的資料算出來。不依賴 Android，可以直接在 JVM 上測。
 * 每個數字都來自 Store，這裡不產生任何數字。
 */
final class Screen {
    static final long EXPIRE_MS = 36 * 3600 * 1000L;

    /** 顏色的角色；實際的色碼依深色／淺色模式由 Render 決定。 */
    enum Tone { INK, SUB, UP, DOWN, OLD }

    /** 一行要顯示的文字與顏色。 */
    static final class Row {
        /** 名字；下面一行是名次和分數；資料是舊的時候再多一行。 */
        String address = "";
        String name, sub, stale = "";
        /** 跟單前要知道的警示，例如「對沖 95% · 逆勢加倉」；沒有就是空字串。 */
        String tag = "";
        /** sub 去掉名次剩下的那一段（分數，或名單寫的方向）：高度不夠時和「舊」併成一行用；併行之後 sub 整行用「舊」的顏色。 */
        String brief;
        boolean subStale;
        /** 金額，或「空倉」「讀不到」。 */
        String value = "";
        Tone valueTone = Tone.SUB;
        /** 色塊：「做多 BTC 另 2 個」；沒有倉位就是空字串。 */
        String pill = "";
        /** 放不下時用的短寫：「另 9 個」變成「+9」。 */
        String briefPill = "";
        Tone pillTone = Tone.UP;
        /** 離強平：百分比、「無」、「—」（空倉），讀不到就是空字串。 */
        String liq = "";
        Tone liqTone = Tone.SUB;
        JSONArray curve;
        Tone curveTone = Tone.OLD;
    }

    boolean failed, busy;
    /** 「10:42 讀到」。 */
    String read;
    /** 排名日期那一段（可能是紅的）和後面的帳戶數。 */
    String rankDate = "", rankRest = "";
    boolean rankDateRed;
    /** 沒有任何一行可顯示時，中間的那句話。 */
    String message = "";
    /** 最上面那一行風險：只在這裡算一次，小工具、說明頁、推理頁都用這一份。 */
    static final class RiskLine {
        final Live.Line line;
        /** 那一句話本身。 */
        final String text;
        /** 小工具上的一行：那一句話，這次沒讀到新的就再加上「舊」和資料時間。 */
        final String shown;
        /** 要不要用警示的顏色（資料不完整、或有風險）。 */
        final boolean warn;

        private RiskLine(Live.Line line, long now, ZoneId zone, Words w) {
            this.line = line;
            text = w.risk(line);
            shown = text + (line.old && line.dataTime > 0 ? " · " + w.stale(when(line.dataTime, now, zone, w)) : "");
            warn = line.warn();
        }
    }

    /** @return 從來沒讀過 alerts.json 就是 null（不顯示）。字來自檔案，這裡不判斷 */
    static RiskLine riskLine(JSONObject savedAlerts, long now, ZoneId zone, Words w) {
        Live.Line line = Live.line(savedAlerts, now);
        return line == null ? null : new RiskLine(line, now, zone, w);
    }

    /** 最上面那一行風險；從來沒讀過 alerts.json 就是 null。 */
    RiskLine riskLine;
    /** riskLine 的 shown 和 warn；沒有那一行就是空字串。 */
    String risk = "";
    boolean riskWarn;
    /** 榜上的人是不是同一個方向（放在明細頁）；沒有這項資料就是空字串。 */
    String consensus = "";
    final List<Row> rows = new ArrayList<>();

    static Screen of(Store.View s, long now, int maxRows, boolean busy, ZoneId zone, Words w) {
        Screen v = new Screen();
        v.failed = s.failed();
        v.busy = busy;
        v.read = s.readAt() > 0 ? w.read(when(s.readAt(), now, zone, w)) : w.notReadYet();

        v.riskLine = riskLine(s.alerts, now, zone, w);
        if (v.riskLine != null) {
            v.risk = v.riskLine.shown;
            v.riskWarn = v.riskLine.warn;
        }
        Board board = s.board;
        if (board == null) {
            v.rankRest = s.tried() ? w.rankingUnavailable() : "";
        } else if (board.source == Board.Source.LIST) {
            // 名單切換後：選人的日期、可評分的人數；名單太久沒更新、或這次沒讀到，日期那一段是紅的
            v.rankDateRed = now - board.dataTime > Live.LIST_OLD_MS || !board.fresh;
            v.rankDate = w.listed(w.md(board.at, zone), v.rankDateRed);
            v.rankRest = w.scorable(board.pool, board.total);
            v.consensus = w.sides(board.tally());
        } else {
            if (board.at > 0) {
                v.rankDateRed = now - board.at > EXPIRE_MS;
                v.rankDate = w.ranking(w.md(board.at, zone), v.rankDateRed);
            } else {
                // 日期看不懂就不能當成新的
                v.rankDateRed = true;
                v.rankDate = w.rankingDateUnknown();
            }
            v.rankRest = board.pool + "/" + board.total;
            v.consensus = Notes.consensus(board.consensus, w);
        }

        for (Board.Entry e : board == null ? new ArrayList<Board.Entry>() : board.fitting(maxRows)) {
            Row r = row(e, s.account(e.address), zone, w);
            Board.Entry d = board.detail(e.address);
            r.tag = Notes.tag(d == null ? null : d.info(), w);
            v.rows.add(r);
        }
        if (v.rows.isEmpty()) {
            v.message = busy ? w.updating() : board != null ? w.emptyBoard()
                    : s.tried() ? w.rankingUnavailable() : w.noDataYet();
        }
        return v;
    }

    /** 主市場最大倉是不是做多；沒有倉位（或沒讀到）是 null。 */
    static Boolean topLong(JSONObject pos) {
        return pos == null || pos.optInt("n") == 0 ? null : "L".equals(pos.optString("side"));
    }

    /** 名字下面那一行去掉名次剩下的：排名檔是分數；名單沒有總分，是所有市場的多空、現貨相抵後的淨方向。 */
    static String brief(Board.Entry e, JSONObject pos, Words w) {
        return e.side == null ? w.score(e.score) : w.sideLabel(e.side.beside(topLong(pos)));
    }

    /** 名單內的人在方向後面寫「名單 N 天」；名單外的人不寫。 */
    private static String mark(Board.Entry e, Words w) {
        return e.side != null && e.listed ? " · " + w.onList(e.days) : "";
    }

    /** 名字下面那一行：名次，和分數或方向；名單內的人再加上在名單上幾天。 */
    static String sub(Board.Entry e, JSONObject pos, Words w) {
        return e.side == null ? w.sub(e.rank, e.score) : w.place(e.rank, brief(e, pos, w)) + mark(e, w);
    }

    private static Row row(Board.Entry e, JSONObject a, ZoneId zone, Words w) {
        Row r = new Row();
        // 名次、名字、分數（或方向）照檔案顯示
        r.address = e.address;
        r.name = e.name;
        JSONObject pos = a == null ? null : a.optJSONObject("pos");
        r.brief = brief(e, pos, w) + mark(e, w);
        r.sub = sub(e, pos, w);

        if (e.address.isEmpty()) {
            // 排名檔這一項沒有地址，沒辦法讀
            r.value = w.unavailable();
        } else if (pos == null) {
            // 這個地址從來沒成功讀到過倉位
            if (a != null && a.optLong("posTry") > 0) r.value = w.unavailable();
        } else {
            int n = pos.optInt("n");
            if (n == 0) {
                r.value = w.noPosition();
                r.liq = "—";
            } else {
                boolean isLong = "L".equals(pos.optString("side"));
                r.value = w.money(pos.optDouble("value"));
                r.valueTone = Tone.INK;
                String held = w.side(isLong) + " " + pos.optString("coin");
                r.pill = held + w.more(n - 1);
                r.briefPill = held + (n > 1 ? " +" + (n - 1) : "");
                r.pillTone = isLong ? Tone.UP : Tone.DOWN;
                if (pos.has("liq")) {
                    double pct = pos.optDouble("liq");
                    r.liq = percent(pct);
                    if (pct < 10) r.liqTone = Tone.DOWN;
                } else {
                    r.liq = w.noLiquidationPrice();
                }
            }
            if (!a.optBoolean("posFresh")) {
                long at = a.optLong("posAt");
                r.stale = w.stale(w.md(at, zone) + " " + hm(at, zone));
            }
        }
        JSONArray curve = a == null ? null : a.optJSONArray("curve");
        if (curve != null && curve.length() >= 2) {
            r.curve = curve;
            r.curveTone = !a.optBoolean("curveFresh") ? Tone.OLD
                    : curve.optDouble(curve.length() - 1) >= 0 ? Tone.UP : Tone.DOWN;
        }
        return r;
    }

    // ---- 文字格式 ----

    private static ZonedDateTime local(long ms, ZoneId zone) {
        return Instant.ofEpochMilli(ms).atZone(zone);
    }

    static String hm(long ms, ZoneId zone) {
        ZonedDateTime t = local(ms, zone);
        return String.format(Locale.US, "%02d:%02d", t.getHour(), t.getMinute());
    }

    /** 今天只寫 HH:MM；不是今天就加日期。 */
    static String when(long ms, long now, ZoneId zone, Words w) {
        LocalDate day = local(ms, zone).toLocalDate();
        return day.equals(local(now, zone).toLocalDate()) ? hm(ms, zone) : w.md(ms, zone) + " " + hm(ms, zone);
    }

    static long parseInstant(String iso) {
        try {
            return Instant.parse(iso).toEpochMilli();
        } catch (Exception e) {
            try {
                return OffsetDateTime.parse(iso).toInstant().toEpochMilli();
            } catch (Exception e2) {
                return 0;
            }
        }
    }

    /** 無條件捨去，所以 9.96% 顯示 9.9%，不會寫成 10.0% 卻標紅。 */
    static String percent(double v) {
        return v >= 100
                ? String.format(Locale.US, "%.0f%%", Math.floor(v))
                : String.format(Locale.US, "%.1f%%", Math.floor(v * 10) / 10);
    }
}
