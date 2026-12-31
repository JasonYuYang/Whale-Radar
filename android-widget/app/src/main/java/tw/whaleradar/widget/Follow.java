package tw.whaleradar.widget;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * 30 天個人追蹤（follow.json）：固定 10 人，30 天不換。不依賴 Android，也不自己算報酬。
 * 追滿 30 天以前，這裡不給任何賺賠的字：太早看，看到的多半是那幾天的漲跌。
 */
final class Follow {
    static final int DAYS = 30, PEOPLE = 10;
    /** 讀不到超過這麼多小時（一成）的人，不算結果：讀不到的小時在檔案裡當作沒有倉位，會顯得沒有虧錢。 */
    static final int MAX_UNREAD = DAYS * 24 / 10;
    /** 隨便挑 10 人，有幾人比中位數好：十次裡有九次在這個範圍。 */
    private static final int LUCK_LOW = 3, LUCK_HIGH = 7;
    private static final long HOUR = 3_600_000L, OLD_MS = 3 * HOUR;

    static final class Person {
        final String address, name;
        /** 開始那一刻的名次。 */
        final int place;
        final int unread;
        private final double ret, fall;

        private Person(JSONObject r) {
            address = r.optString("a");
            name = r.optString("name");
            place = r.optInt("place");
            unread = r.optInt("unread");
            ret = r.optDouble("ret");
            fall = r.optDouble("fall");
        }

        boolean counted() {
            return unread <= MAX_UNREAD;
        }
    }

    final long start, end, dataTime;
    private final int hours;
    private final double typical, btc;
    /** 照開始時的名次；還沒選就是空的。 */
    final List<Person> people = new ArrayList<>();

    private Follow(JSONObject x) {
        start = Screen.parseInstant(x.optString("start"));
        end = Screen.parseInstant(x.optString("end"));
        dataTime = Screen.parseInstant(x.optString("dataTime"));
        hours = x.optInt("hours");
        JSONObject others = x.optJSONObject("others");
        typical = others == null ? Double.NaN : others.optDouble("p50");
        btc = x.optDouble("btc");
        JSONArray rows = x.optJSONArray("rows");
        for (int i = 0; rows != null && i < rows.length(); i++) people.add(new Person(rows.optJSONObject(i)));
    }

    /** 格式不對就丟例外，當作讀不到（沿用已存的）。 */
    static JSONObject read(Api.Http http) throws IOException, JSONException {
        JSONObject x = new JSONObject(http.send(Live.BASE + "follow.json", null));
        if (parse(x) == null || x.toString() == null) throw new JSONException("follow.json is not what the app expects");
        return x;
    }

    /** 不是剛好 10 個不同的人、時間對不上、或少了數字，都回傳 null。 */
    static Follow parse(JSONObject x) {
        if (x == null || x.optInt("v") != 1 || x.optInt("days") != DAYS || !(x.opt("hours") instanceof Integer)) return null;
        Follow f = new Follow(x);
        if (f.start <= 0 || f.dataTime <= 0 || f.end - f.start != DAYS * 24 * HOUR || f.hours < 0 || f.hours > DAYS * 24) return null;
        if (x.has("rows") && x.isNull("rows")) return f.hours == 0 ? f : null;
        if (f.start + f.hours * HOUR > f.dataTime) return null;
        Set<String> seen = new HashSet<>();
        JSONArray rows = x.optJSONArray("rows");
        if (rows == null || rows.length() != PEOPLE || !finite(f.typical) || !finite(f.btc)) return null;
        for (int i = 0; i < PEOPLE; i++) {
            JSONObject r = rows.optJSONObject(i);
            if (r == null || !r.optString("a").matches("0x[0-9a-f]{40}") || !seen.add(r.optString("a")) || !(r.opt("name") instanceof String)) return null;
            if (!(r.opt("place") instanceof Integer) || r.optInt("place") < 1 || !(r.opt("unread") instanceof Integer)) return null;
            if (r.optInt("unread") < 0 || r.optInt("unread") > f.hours || !finite(r.optDouble("ret")) || !finite(r.optDouble("fall"))) return null;
        }
        return f;
    }

    private static boolean finite(double v) {
        return !Double.isNaN(v) && !Double.isInfinite(v);
    }

    boolean done() {
        return hours >= DAYS * 24;
    }

    /** 標題下面那一句：還沒開始、第幾天、或追完了。 */
    String status(long now, ZoneId zone, Words w) {
        boolean zh = w.zh();
        if (people.isEmpty()) {
            return now < start ? (zh ? at(start, zone, w) + " 選出 10 人，之後 30 天不換" : "Ten people are chosen at " + at(start, zone, w) + " and kept for 30 days")
                    : (zh ? "等 " + at(start, zone, w) + " 的資料，讀到就選出 10 人" : "Waiting for the " + at(start, zone, w) + " data to choose the ten people");
        }
        if (done()) return zh ? "30 天追完了" : "The 30 days are over";
        int day = hours / 24 + 1;
        return zh ? "第 " + day + " 天，共 30 天" : "Day " + day + " of 30";
    }

    /**
     * alerts.json 說這一小時的資料完不完整。檔案的 ok 容許兩成帳戶讀不到，而這 10 人的 unread 要晚一小時才算到最新那小時，
     * 所以一個都沒漏才算完整；有漏但檔案說 ok，就是不知道（null）。
     */
    static Boolean complete(JSONObject alerts) {
        if (!"ok".equals(alerts.optString("status"))) return false;
        JSONObject health = alerts.optJSONObject("health");
        return health != null && health.optInt("unread", -1) == 0 ? true : null;
    }

    /**
     * 資料到什麼時候、完不完整。
     *
     * @param reached  這次有沒有讀到新的檔
     * @param complete {@link #complete}；這 10 人更早的小時有沒有缺另外看
     */
    String data(long now, boolean reached, Boolean complete, ZoneId zone, Words w) {
        boolean zh = w.zh();
        String t = at(dataTime, zone, w);
        if (done()) return zh ? at(start, zone, w) + " 到 " + at(end, zone, w) : at(start, zone, w) + " to " + at(end, zone, w);
        if (!reached) return zh ? "這次沒讀到最新的檔案，下面是 " + t + " 的資料" : "The newest file could not be read. What follows is from " + t;
        if (now - dataTime > OLD_MS) return zh ? "資料停在 " + t + "，之後沒有更新" : "The data stops at " + t + "; nothing newer has arrived";
        if (Boolean.FALSE.equals(complete)) return zh ? "資料到 " + t + "，但目前不完整" : "Data up to " + t + ", but it is incomplete right now";
        String upTo = zh ? "資料到 " + t : "Data up to " + t;
        int gaps = 0;
        for (Person p : people) if (p.unread > 0) gaps++;
        if (gaps > 0) return upTo + (zh ? "，" + gaps + " 人有讀不到的時間" : "; " + gaps + " of the ten have unread hours");
        return upTo + (complete == null ? "" : zh ? "，完整" : ", complete");
    }

    /**
     * 每個人名字下面的說明：不含任何賺賠。
     *
     * @param row 他在 list.json 裡的那一列，倉位是裡面寫的時間讀的；不在名單檔裡就是 null
     */
    List<String> about(Person p, JSONObject row, ZoneId zone, Words w) {
        boolean zh = w.zh();
        List<String> out = new ArrayList<>();
        out.add(zh ? "開始時第 " + p.place + " 名" : "Place " + p.place + " at the start");
        if (p.unread > 0) out.add(zh ? "有 " + p.unread + " 小時讀不到" : p.unread + " hours could not be read");
        JSONObject info = row == null ? null : row.optJSONObject("info");
        long read = row == null ? 0 : Screen.parseInstant(row.optString("infoAt"));
        if (info == null || read <= 0) return out;
        double gross = info.optDouble("gross", 0), outside = info.optDouble("otherNotional");
        if (!finite(outside)) {
            out.add(zh ? at(read, zone, w) + " 沒讀到他在其他市場的倉位" : "Positions in other markets could not be read at " + at(read, zone, w));
        } else if (gross > 0 && outside / gross >= 0.5) {
            long pct = Math.round(Math.min(1, outside / gross) * 100);
            out.add(zh ? at(read, zone, w) + " 讀到 " + pct + "% 的倉位在其他市場，不在追蹤範圍"
                    : pct + "% of the positions read at " + at(read, zone, w) + " were in other markets, which are not followed");
        }
        return out;
    }

    /** 這個人的結果；還沒追滿 30 天是 null。 */
    String result(Person p, Words w) {
        if (!done()) return null;
        boolean zh = w.zh();
        if (!p.counted()) return zh ? "讀不到的時間太多，不算結果" : "Too many unread hours to give a result";
        return pct(p.ret) + (p.ret > typical ? (zh ? "，比一般好" : ", better than typical") : zh ? "，沒有比一般好" : ", not better than typical")
                + (zh ? " · 途中最多跌 " : " · fell at most ") + pct(p.fall);
    }

    /** 全部 10 人的結論，第一句是幾人比一般好，後面是怎麼看；還沒追滿 30 天是空的。 */
    List<String> summary(Words w) {
        List<String> out = new ArrayList<>();
        if (!done()) return out;
        boolean zh = w.zh();
        int n = 0, better = 0;
        for (Person p : people) {
            if (!p.counted()) continue;
            n++;
            if (p.ret > typical) better++;
        }
        out.add(zh ? n + " 人裡有 " + better + " 人比一般好" : better + " of " + n + " did better than typical");
        if (n < PEOPLE) {
            out.add(zh ? "另外 " + (PEOPLE - n) + " 人讀不到的時間太多，不算。人數不足 10 人，不判斷是不是運氣。"
                    : "The other " + (PEOPLE - n) + " had too many unread hours. With fewer than ten people, nothing is said about luck.");
        } else {
            String luck = zh ? "隨便挑 10 人，通常也有 " + LUCK_LOW + " 到 " + LUCK_HIGH + " 人。" : "Ten people picked at random usually give " + LUCK_LOW + " to " + LUCK_HIGH + ". ";
            out.add(luck + (better >= LUCK_LOW && better <= LUCK_HIGH ? (zh ? "這次看不出和運氣的差別。" : "This result cannot be told apart from luck.")
                    : zh ? "這次在範圍外，但這些人常同時押同一邊，也可能只是一次方向。" : "This result is outside that range, but these people often take the same side, so it may be one market move."));
        }
        out.add(zh ? "一般（開始時可評分的人，中位數）" + pct(typical) + " · 買 BTC 放著 " + pct(btc) : "Typical (median of everyone scorable at the start) " + pct(typical) + " · holding BTC " + pct(btc));
        return out;
    }

    private static String at(long ms, ZoneId zone, Words w) {
        return w.md(ms, zone) + " " + Screen.hm(ms, zone);
    }

    private static String pct(double v) {
        String s = String.format(Locale.US, "%.1f", v * 100);
        if (s.equals("-0.0")) s = "0.0";
        return (v > 0 && !s.equals("0.0") ? "+" : "") + s + "%";
    }
}
