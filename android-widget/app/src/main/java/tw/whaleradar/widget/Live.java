package tw.whaleradar.widget;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/**
 * 每小時的兩個檔：list.json（測試中的名單）和 alerts.json（那一行風險和完整推理）。不依賴 Android。
 * 這裡只檢查格式、決定「還能不能當成現在的」，不產生任何判斷：畫面上的字都來自檔案。
 * 和網頁的 src/live.js 是同一套規則。
 */
final class Live {
    static final String BASE = BuildConfig.LIVE_URL;
    /** 名單超過這麼久沒更新，標成舊的。 */
    static final long LIST_OLD_MS = 4 * 3600 * 1000L;
    /** 一張卡要有這些才顯示；缺一項就不顯示。 */
    static final String[] FULL = {"act", "why", "facts", "steps", "against", "drop", "until"};

    private Live() {
    }

    /** 格式不對就丟例外，當作讀不到（沿用已存的）。 */
    static JSONObject list(Api.Http http) throws IOException, JSONException {
        JSONObject x = new JSONObject(http.send(BASE + "list.json", null));
        if (!validList(x) || x.toString() == null) throw new JSONException("list.json is not what the widget expects");
        return x;
    }

    static JSONObject alerts(Api.Http http) throws IOException, JSONException {
        JSONObject x = new JSONObject(http.send(BASE + "alerts.json", null));
        if (!validAlerts(x) || x.toString() == null) throw new JSONException("alerts.json is not what the widget expects");
        return x;
    }

    static boolean validList(JSONObject x) {
        if (x == null || x.optInt("v") != 2 || !(x.opt("ready") instanceof Boolean)) return false;
        if (Screen.parseInstant(x.optString("at")) <= 0 || Screen.parseInstant(x.optString("dataTime")) <= 0) return false;
        if (!(x.opt("pool") instanceof Number) || !(x.opt("total") instanceof Number)) return false;
        JSONArray rows = x.optJSONArray("rows");
        if (rows == null) return false;
        int held = 0;
        for (int i = 0; i < rows.length(); i++) {
            JSONObject r = rows.optJSONObject(i);
            if (r == null || !r.optString("a").matches("0x[0-9a-f]{40}") || !(r.opt("name") instanceof String)) return false;
            if (!(r.opt("place") instanceof Integer) || r.optInt("place") < 1 || !(r.opt("held") instanceof Boolean)) return false;
            JSONObject side = r.optJSONObject("side");
            if (side == null || !(side.opt("dir") instanceof String) || !(side.opt("label") instanceof String)) return false;
            if (!numberOrNull(r, "lev") || !numberOrNull(r, "turn")) return false;
            if (!r.isNull("infoAt") && Screen.parseInstant(r.optString("infoAt")) <= 0) return false;
            if (!r.isNull("info") && r.optJSONObject("info") == null) return false;
            if (r.optBoolean("held")) held++;
        }
        return held <= 6;
    }

    private static boolean numberOrNull(JSONObject r, String key) {
        if (r.isNull(key)) return true;
        return r.opt(key) instanceof Number && r.optDouble(key) >= 0;
    }

    static boolean validAlerts(JSONObject x) {
        if (x == null || !(x.opt("status") instanceof String) || Screen.parseInstant(x.optString("goodUntil")) <= 0) return false;
        JSONObject line = x.optJSONObject("line");
        return line != null && line.opt("text") instanceof String && line.opt("code") instanceof String;
    }

    /** 最上面那一行。 */
    static final class Line {
        /** incomplete、risk、none，或檔案給的其他代碼。 */
        final String code;
        /** 檔案裡的中文字；資料不完整時是固定的那一句。 */
        final String text;
        final List<String> coins = new ArrayList<>();
        /** 資料時間；不知道就是 0。 */
        final long dataTime;
        /** 這次沒讀到新的，畫面上是上一次的。 */
        final boolean old;

        Line(String code, String text, long dataTime, boolean old) {
            this.code = code;
            this.text = text;
            this.dataTime = dataTime;
            this.old = old;
        }
    }

    static final String INCOMPLETE = "資料不完整，無法判斷風險";

    /**
     * 資料不完整排最前面：檔案讀不到、檔案自己說不完整、或過了檔案寫的有效時間，都不能顯示「沒有新的風險警示」。
     *
     * @param saved Store 存的 {v: 檔案, fresh: 最近一次有沒有讀到, tried: 有沒有試過}；從來沒試過回傳 null（不顯示）
     */
    static Line line(JSONObject saved, long now) {
        if (saved == null || !saved.optBoolean("tried")) return null;
        JSONObject a = saved.optJSONObject("v");
        long data = a == null ? 0 : Screen.parseInstant(a.optString("dataTime"));
        boolean old = !saved.optBoolean("fresh");
        if (a == null || !validAlerts(a) || !"ok".equals(a.optString("status")) || now > Screen.parseInstant(a.optString("goodUntil"))) {
            return new Line("incomplete", INCOMPLETE, data, old);
        }
        JSONObject l = a.optJSONObject("line");
        Line out = new Line(l.optString("code"), l.optString("text"), data, old);
        JSONArray coins = l.optJSONArray("coins");
        for (int i = 0; coins != null && i < coins.length(); i++) out.coins.add(coins.optString(i));
        return out;
    }

    /** 這一份警示還能不能當成現在的（沒過有效時間、檔案自己說完整）。 */
    static boolean current(JSONObject saved, long now) {
        Line l = line(saved, now);
        return l != null && !"incomplete".equals(l.code);
    }

    /** 要顯示的卡：必要的欄位都有才算。 */
    static List<JSONObject> cards(JSONObject alerts) {
        List<JSONObject> out = new ArrayList<>();
        JSONArray cards = alerts == null ? null : alerts.optJSONArray("cards");
        for (int i = 0; cards != null && i < cards.length(); i++) {
            JSONObject c = cards.optJSONObject(i);
            if (c != null && complete(c)) out.add(c);
        }
        return out;
    }

    static boolean complete(JSONObject c) {
        for (String k : FULL) {
            Object v = c.opt(k);
            if (v == null || v == JSONObject.NULL) return false;
            if (v instanceof JSONArray && ((JSONArray) v).length() == 0) return false;
            if (v instanceof String && ((String) v).isEmpty()) return false;
        }
        return Screen.parseInstant(c.optString("dataTime")) > 0 && !c.optString("coin").isEmpty();
    }

    /** 名單是不是已經切換（資料連續完整 48 小時之後，由每小時的工作決定，只切一次）。 */
    static boolean ready(JSONObject savedList) {
        JSONObject l = savedList == null ? null : savedList.optJSONObject("v");
        return l != null && validList(l) && l.optBoolean("ready");
    }

    /**
     * 畫面用的資料：已存的 state，加上兩個每小時的檔。名單切換之後，「排名」換成 list.json 的內容，
     * 形狀和排名檔一樣（board 是名單內的人，all 是到第 30 名的所有人），其餘的程式不必分兩套。
     * 回傳的是另一份，不會改到傳進來的。
     */
    static JSONObject view(JSONObject state, JSONObject savedList, JSONObject savedAlerts) {
        try {
            JSONObject s = new JSONObject(state.toString());
            if (savedAlerts != null) s.put("alerts", savedAlerts);
            if (!ready(savedList)) return s;
            JSONObject l = savedList.getJSONObject("v"), rank = new JSONObject();
            JSONArray board = new JSONArray(), all = new JSONArray(), rows = l.getJSONArray("rows");
            for (int i = 0; i < rows.length(); i++) {
                JSONObject r = rows.getJSONObject(i), e = new JSONObject(r.toString());
                e.put("address", r.getString("a")).put("rank", r.getInt("place"));
                all.put(e);
                if (r.getBoolean("held")) board.put(e);
            }
            rank.put("mode", "list").put("board", board).put("all", all).put("rankedAt", l.getString("at"))
                    .put("dataTime", l.getString("dataTime")).put("ranked", l.get("pool")).put("total", l.get("total"))
                    .put("fresh", savedList.optBoolean("fresh"));
            return s.put("rank", rank);
        } catch (JSONException e) {
            return state;
        }
    }

    static boolean listMode(JSONObject view) {
        JSONObject rank = view.optJSONObject("rank");
        return rank != null && "list".equals(rank.optString("mode"));
    }

    /** 名單內的人各在哪一邊：{偏多, 偏空, 已對沖或空倉, 方向不明}，照 list.json 寫的方向數，不自己算。 */
    static int[] sides(JSONObject view) {
        int[] n = new int[4];
        JSONObject rank = view.optJSONObject("rank");
        JSONArray board = rank == null ? null : rank.optJSONArray("board");
        for (int i = 0; board != null && i < board.length(); i++) {
            JSONObject side = board.optJSONObject(i) == null ? null : board.optJSONObject(i).optJSONObject("side");
            String d = side == null ? "" : side.optString("dir");
            n["long".equals(d) ? 0 : "short".equals(d) ? 1 : "flat".equals(d) ? 2 : 3]++;
        }
        return n;
    }
}
