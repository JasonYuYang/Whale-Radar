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
        /** 分數本身（名單切換後是方向），給擠的時候併行用；併行之後 sub 整行用「舊」的顏色。 */
        String score;
        /** 名單切換後這一行沒有分數。 */
        boolean listed;
        boolean subStale;
        /** 金額，或「空倉」「讀不到」。 */
        String value = "";
        Tone valueTone = Tone.SUB;
        /** 色塊：「做多 BTC +2」；沒有倉位就是空字串。 */
        String pill = "";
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
    /** 最上面那一行風險；從來沒讀過 alerts.json 就是空字串。字來自檔案，這裡不判斷。 */
    String risk = "";
    /** 那一行要不要用警示的顏色（資料不完整、或有風險）。 */
    boolean riskWarn;
    /** 榜上的人是不是同一個方向（放在明細頁）；沒有這項資料就是空字串。 */
    String consensus = "";
    final List<Row> rows = new ArrayList<>();

    static Screen of(JSONObject s, long now, int maxRows, boolean busy, ZoneId zone, Words w) {
        Screen v = new Screen();
        v.failed = s.optBoolean("failed");
        v.busy = busy;
        long readAt = s.optLong("readAt");
        v.read = readAt > 0 ? w.read(when(readAt, now, zone, w)) : w.notReadYet();

        Live.Line line = Live.line(s.optJSONObject("alerts"), now);
        if (line != null) {
            v.risk = w.risk(line) + (line.old && line.dataTime > 0 ? " · " + w.stale(when(line.dataTime, now, zone, w)) : "");
            v.riskWarn = !"none".equals(line.code);
        }
        JSONObject rank = s.optJSONObject("rank");
        boolean listed = Live.listMode(s);
        if (listed) {
            // 名單切換後：選人的日期、可評分的人數；名單太久沒更新、或這次沒讀到，日期那一段是紅的
            long at = parseInstant(rank.optString("rankedAt")), data = parseInstant(rank.optString("dataTime"));
            v.rankDateRed = now - data > Live.LIST_OLD_MS || !rank.optBoolean("fresh");
            v.rankDate = w.listed(w.md(at, zone), v.rankDateRed);
            v.rankRest = w.scorable(str(rank, "ranked"), str(rank, "total"));
        } else if (rank == null) {
            v.rankRest = s.optLong("trySeq") > 0 ? w.rankingUnavailable() : "";
        } else {
            long rankedAt = parseInstant(rank.optString("rankedAt"));
            if (rankedAt > 0) {
                v.rankDateRed = now - rankedAt > EXPIRE_MS;
                v.rankDate = w.ranking(w.md(rankedAt, zone), v.rankDateRed);
            } else {
                // 日期看不懂就不能當成新的
                v.rankDateRed = true;
                v.rankDate = w.rankingDateUnknown();
            }
            v.rankRest = str(rank, "ranked") + "/" + str(rank, "total");
        }

        v.consensus = listed ? w.sides(Live.sides(s)) : Notes.consensus(rank, w);
        JSONArray board = Store.board(s);
        JSONObject addrs = s.optJSONObject("addr");
        for (int i = 0; board != null && i < board.length() && v.rows.size() < maxRows; i++) {
            JSONObject e = board.optJSONObject(i);
            if (e == null) continue;
            String address = Store.address(e);
            Row r = row(e, address.isEmpty(), addrs == null ? null : addrs.optJSONObject(address), zone, w, listed);
            r.address = address;
            JSONObject d = Store.detail(s, address);
            r.tag = Notes.tag(d == null ? null : d.optJSONObject("info"), w);
            v.rows.add(r);
        }
        if (v.rows.isEmpty()) {
            v.message = busy ? w.updating() : rank != null ? w.emptyBoard()
                    : s.optLong("trySeq") > 0 ? w.rankingUnavailable() : w.noDataYet();
        }
        return v;
    }

    private static Row row(JSONObject e, boolean noAddress, JSONObject a, ZoneId zone, Words w, boolean listed) {
        Row r = new Row();
        // 名次、名字、分數照排名檔顯示
        r.name = str(e, "name");
        JSONObject pos = a == null ? null : a.optJSONObject("pos");
        r.listed = listed;
        if (listed) {
            // 沒有總分：名次，和所有市場的多空、現貨相抵後的淨方向
            r.score = w.sideLabel(sideOnRow(e.optJSONObject("side"), pos));
            r.sub = w.place(str(e, "rank"), r.score);
        } else {
            r.score = str(e, "score");
            r.sub = w.sub(str(e, "rank"), r.score);
        }

        if (noAddress) {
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
                r.pill = w.side(isLong) + " " + pos.optString("coin") + (n > 1 ? " +" + (n - 1) : "");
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

    /**
     * 這一行要寫的方向。方向算了所有市場和現貨，但這一行的最大倉只有主市場的：
     * 兩者方向相反時寫「淨多／淨空」，才不會出現「偏空」旁邊是一筆做多的倉位。
     */
    static String sideOnRow(JSONObject side, JSONObject pos) {
        String dir = side == null ? "unknown" : side.optString("dir"), label = side == null ? "方向不明" : side.optString("label");
        boolean isLong = "long".equals(dir);
        if ((isLong || "short".equals(dir)) && pos != null && pos.optInt("n") > 0 && "L".equals(pos.optString("side")) != isLong) {
            return isLong ? "淨多" : "淨空";
        }
        return label;
    }

    // ---- 文字格式 ----

    private static String str(JSONObject o, String key) {
        return o.isNull(key) ? "" : String.valueOf(o.opt(key));
    }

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
