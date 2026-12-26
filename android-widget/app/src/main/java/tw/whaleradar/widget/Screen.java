package tw.whaleradar.widget;

import org.json.JSONArray;
import org.json.JSONObject;

import java.math.BigDecimal;
import java.math.RoundingMode;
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
    static final int INK = 0xFF111111, SUB = 0xFF666666, UP = 0xFF0A7D32, DOWN = 0xFFC62828, OLD = 0xFF9E9E9E;
    static final long EXPIRE_MS = 36 * 3600 * 1000L;

    /** 一行要顯示的文字與顏色。 */
    static final class Row {
        String name, score, pos = "", liq = "", stale = "";
        int posColor = OLD, liqColor = SUB, curveColor;
        JSONArray curve;
    }

    boolean failed, busy;
    /** 「HH:MM 讀到」。 */
    String read;
    /** 排名日期那一段（可能是紅的）和後面的帳戶數。 */
    String rankDate = "", rankRest = "";
    boolean rankDateRed;
    /** 沒有任何一行可顯示時，中間的那句話。 */
    String message = "";
    final List<Row> rows = new ArrayList<>();

    static Screen of(JSONObject s, long now, int maxRows, boolean busy, ZoneId zone) {
        Screen v = new Screen();
        v.failed = s.optBoolean("failed");
        v.busy = busy;
        long readAt = s.optLong("readAt");
        v.read = readAt > 0 ? when(readAt, now, zone) + " 讀到" : "尚未讀到";

        JSONObject rank = s.optJSONObject("rank");
        if (rank == null) {
            v.rankRest = s.optLong("trySeq") > 0 ? "讀不到排名" : "";
        } else {
            long rankedAt = parseInstant(rank.optString("rankedAt"));
            if (rankedAt > 0) {
                v.rankDateRed = now - rankedAt > EXPIRE_MS;
                v.rankDate = md(rankedAt, zone) + " 排名" + (v.rankDateRed ? " 過期" : "");
            } else {
                // 日期看不懂就不能當成新的
                v.rankDateRed = true;
                v.rankDate = "排名日期不明";
            }
            v.rankRest = "・" + str(rank, "ranked") + "/" + str(rank, "total") + " 個帳戶";
        }

        JSONArray board = Store.board(s);
        JSONObject addrs = s.optJSONObject("addr");
        for (int i = 0; board != null && i < board.length() && v.rows.size() < maxRows; i++) {
            JSONObject e = board.optJSONObject(i);
            if (e == null) continue;
            String address = Store.address(e);
            v.rows.add(row(e, address.isEmpty(), addrs == null ? null : addrs.optJSONObject(address), zone));
        }
        if (v.rows.isEmpty()) {
            v.message = busy ? "更新中" : rank != null ? "排名檔裡沒有帳戶"
                    : s.optLong("trySeq") > 0 ? "讀不到排名" : "尚未讀到資料";
        }
        return v;
    }

    private static Row row(JSONObject e, boolean noAddress, JSONObject a, ZoneId zone) {
        Row r = new Row();
        // 名次、名字、分數照排名檔顯示
        r.name = str(e, "rank") + "  " + str(e, "name");
        r.score = str(e, "score") + " 分";

        JSONObject pos = a == null ? null : a.optJSONObject("pos");
        if (noAddress) {
            // 排名檔這一項沒有地址，沒辦法讀
            r.pos = "讀不到";
        } else if (pos == null) {
            // 這個地址從來沒成功讀到過倉位
            if (a != null && a.optLong("posTry") > 0) r.pos = "讀不到";
        } else {
            int n = pos.optInt("n");
            if (n == 0) {
                r.pos = "空倉";
            } else {
                boolean isLong = "L".equals(pos.optString("side"));
                r.pos = (isLong ? "做多 " : "做空 ") + pos.optString("coin") + " " + money(pos.optDouble("value"))
                        + (n > 1 ? " +" + (n - 1) : "");
                r.posColor = isLong ? UP : DOWN;
            }
            if (pos.has("liq")) {
                double pct = pos.optDouble("liq");
                r.liq = "離強平 " + percent(pct);
                if (pct < 10) r.liqColor = DOWN;
            } else {
                r.liq = "離強平 無";
            }
            if (!a.optBoolean("posFresh")) {
                long at = a.optLong("posAt");
                r.stale = "舊 " + md(at, zone) + " " + hm(at, zone);
            }
        }
        JSONArray curve = a == null ? null : a.optJSONArray("curve");
        if (curve != null && curve.length() >= 2) {
            r.curve = curve;
            r.curveColor = !a.optBoolean("curveFresh") ? OLD : curve.optDouble(curve.length() - 1) >= 0 ? UP : DOWN;
        }
        return r;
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

    static String md(long ms, ZoneId zone) {
        ZonedDateTime t = local(ms, zone);
        return t.getMonthValue() + "/" + t.getDayOfMonth();
    }

    /** 今天只寫 HH:MM；不是今天就加日期。 */
    static String when(long ms, long now, ZoneId zone) {
        LocalDate day = local(ms, zone).toLocalDate();
        return day.equals(local(now, zone).toLocalDate()) ? hm(ms, zone) : md(ms, zone) + " " + hm(ms, zone);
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

    /** 中文單位，和網頁版 src/core.js 的 money() 一致。 */
    static String money(double v) {
        if (Double.isNaN(v)) return "";
        double a = Math.abs(v);
        // BigDecimal(double) 是浮點數真正的值，四捨五入的結果才會和 JS 的 toFixed(2) 一樣
        String s = a >= 1e8 ? new BigDecimal(a / 1e8).setScale(2, RoundingMode.HALF_UP).toPlainString() + "億"
                : a >= 1e4 ? Math.round(a / 1e4) + "萬"
                : String.valueOf(Math.round(a));
        return (v < 0 ? "-" : "") + "$" + s;
    }

    /** 無條件捨去，所以 9.96% 顯示 9.9%，不會寫成 10.0% 卻標紅。 */
    static String percent(double v) {
        return v >= 100
                ? String.format(Locale.US, "%.0f%%", Math.floor(v))
                : String.format(Locale.US, "%.1f%%", Math.floor(v * 10) / 10);
    }
}
