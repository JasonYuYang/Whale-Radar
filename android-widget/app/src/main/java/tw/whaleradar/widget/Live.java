package tw.whaleradar.widget;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/**
 * 每小時的兩個檔：list.json（測試中的名單）和 alerts.json（那一行風險和完整推理）。不依賴 Android。
 * 這裡只檢查格式、決定「還能不能當成現在的」，並把檔案換成有型別的 Line 和 Card；不產生任何判斷，
 * 畫面上的句子都來自檔案（固定用語歸 Words 管）。
 * 和網頁的 src/live.js 是同一套規則。
 */
final class Live {
    static final String BASE = BuildConfig.LIVE_URL;
    /** 名單超過這麼久沒更新，標成舊的。 */
    static final long LIST_OLD_MS = 4 * 3600 * 1000L;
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
        if (x == null || x.optInt("v") != 2 || !(x.opt("ready") instanceof Boolean) || !hasAsof(x)) return false;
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

    /** asof 是檔案的整點序號，Store 用它判斷哪一份比較新：不是整數就不收。 */
    private static boolean hasAsof(JSONObject x) {
        Object v = x.opt("asof");
        return (v instanceof Integer || v instanceof Long) && x.optLong("asof") >= 0;
    }

    /** 兩份都檢查過格式的檔，a 是不是不比 b 舊。 */
    static boolean notOlder(JSONObject a, JSONObject b) {
        return b == null || a.optLong("asof") >= b.optLong("asof");
    }

    static boolean validAlerts(JSONObject x) {
        if (x == null || !hasAsof(x) || !(x.opt("status") instanceof String) || Screen.parseInstant(x.optString("goodUntil")) <= 0) return false;
        JSONObject line = x.optJSONObject("line");
        return line != null && line.opt("text") instanceof String && line.opt("code") instanceof String;
    }

    /** 最上面那一行是哪一種。 */
    enum Code {
        /** 檔案讀不到、檔案自己說不完整、或過了檔案寫的有效時間。 */
        INCOMPLETE,
        /** 沒有新的風險警示。 */
        NONE,
        /** 急跌。 */
        RISK,
        /** 這一版不認得的代碼：照檔案的字顯示。 */
        OTHER;

        static Code parse(String code) {
            switch (code) {
                case "incomplete": return INCOMPLETE;
                case "none": return NONE;
                case "risk": return RISK;
                default: return OTHER;
            }
        }
    }

    /** 最上面那一行。 */
    static final class Line {
        final Code code;
        /** 檔案裡的句子；資料不完整時沒有（那一句固定用語在 Words）。 */
        final String text;
        final List<String> coins = new ArrayList<>();
        /** 資料時間、檔案寫的有效時間；不知道就是 0。 */
        final long dataTime, goodUntil;
        /** 這次沒讀到新的，畫面上是上一次的。 */
        final boolean old;

        Line(Code code, String text, long dataTime, long goodUntil, boolean old) {
            this.code = code;
            this.text = text;
            this.dataTime = dataTime;
            this.goodUntil = goodUntil;
            this.old = old;
        }

        /** 要不要用警示的顏色：資料不完整、或有風險。 */
        boolean warn() {
            return code != Code.NONE;
        }

        /** 這一份警示還能不能當成現在的（沒過有效時間、檔案自己說完整）。 */
        boolean current() {
            return code != Code.INCOMPLETE;
        }
    }

    /**
     * 資料不完整排最前面：檔案讀不到、檔案自己說不完整、或過了檔案寫的有效時間，都不能顯示「沒有新的風險警示」。
     *
     * @param saved Store 存的 {v: 檔案, fresh: 最近一次有沒有讀到, tried: 有沒有試過}；從來沒試過回傳 null（不顯示）
     */
    static Line line(JSONObject saved, long now) {
        if (saved == null || !saved.optBoolean("tried")) return null;
        JSONObject a = saved.optJSONObject("v");
        long data = a == null ? 0 : Screen.parseInstant(a.optString("dataTime"));
        long goodUntil = a == null ? 0 : Screen.parseInstant(a.optString("goodUntil"));
        boolean old = !saved.optBoolean("fresh");
        if (a == null || !validAlerts(a) || !"ok".equals(a.optString("status")) || now > goodUntil) {
            return new Line(Code.INCOMPLETE, "", data, goodUntil, old);
        }
        JSONObject l = a.optJSONObject("line");
        Line out = new Line(Code.parse(l.optString("code")), l.optString("text"), data, goodUntil, old);
        JSONArray coins = l.optJSONArray("coins");
        for (int i = 0; coins != null && i < coins.length(); i++) out.coins.add(coins.optString(i));
        return out;
    }

    /** 一張卡裡的一件事實。 */
    static final class Fact {
        /** 時間（檔案寫好的字）、帳戶地址（沒有就是空字串）、內容。 */
        final String t, who, text;

        Fact(JSONObject f) {
            t = f.optString("t");
            who = f.optString("who");
            text = f.optString("text");
        }
    }

    /** 推理步驟裡，一種同類訊號過去的紀錄，和它有沒有通過歷史門檻。 */
    static final class Check {
        final String kind, text, why;
        final boolean pass;

        Check(JSONObject x) {
            kind = x.optString("kind");
            text = x.optString("text");
            why = x.optString("why");
            pass = x.optBoolean("pass");
        }
    }

    /** 一個推理步驟：問題、回答（可能沒有）、逐項的紀錄（可能沒有）。 */
    static final class Step {
        final String q, a;
        final List<Check> list = new ArrayList<>();

        Step(JSONObject s) {
            q = s.optString("q");
            a = s.optString("a");
            JSONArray checks = s.optJSONArray("list");
            for (int i = 0; checks != null && i < checks.length(); i++) {
                if (checks.optJSONObject(i) != null) list.add(new Check(checks.optJSONObject(i)));
            }
        }
    }

    /** 一張建議卡，欄位都檢查過；畫面只讀這個，不再回頭讀檔案。 */
    static final class Card {
        final String coin;
        /** 種類的代碼（給 Words.cardKind）；還沒有代碼的舊檔，急跌的卡看得出來，其餘是空字串。 */
        final String code;
        /** 是不是風險等級的卡（標題用警示的顏色）。 */
        final boolean risk;
        final String act, why, drop, until;
        final List<Fact> facts = new ArrayList<>();
        /** 沒列出來的事實還有幾件。 */
        final int more;
        final List<Step> steps = new ArrayList<>();
        final List<String> against = new ArrayList<>();
        final long dataTime;

        private Card(JSONObject c) {
            coin = c.optString("coin");
            risk = "risk".equals(c.optString("level"));
            code = c.optString("code", risk ? "risk" : "");
            act = text(c, "act");
            why = text(c, "why");
            drop = text(c, "drop");
            until = text(c, "until");
            more = c.optInt("more");
            dataTime = Screen.parseInstant(c.optString("dataTime"));
            JSONArray f = c.optJSONArray("facts"), s = c.optJSONArray("steps"), a = c.optJSONArray("against");
            for (int i = 0; f != null && i < f.length(); i++) {
                if (f.optJSONObject(i) != null) facts.add(new Fact(f.optJSONObject(i)));
            }
            for (int i = 0; s != null && i < s.length(); i++) {
                if (s.optJSONObject(i) != null) steps.add(new Step(s.optJSONObject(i)));
            }
            for (int i = 0; a != null && i < a.length(); i++) {
                if (a.opt(i) instanceof String) against.add(a.optString(i));
            }
        }

        private static String text(JSONObject c, String key) {
            return c.opt(key) instanceof String ? c.optString(key) : "";
        }

        /** 動作、理由、事實、推理步驟、反對證據、作廢條件、資料時間都有才算一張卡；缺一項回傳 null（不顯示）。 */
        static Card parse(JSONObject c) {
            if (c == null) return null;
            Card k = new Card(c);
            boolean full = !k.coin.isEmpty() && !k.act.isEmpty() && !k.why.isEmpty() && !k.facts.isEmpty() && !k.steps.isEmpty()
                    && !k.against.isEmpty() && !k.drop.isEmpty() && !k.until.isEmpty() && k.dataTime > 0;
            return full ? k : null;
        }
    }

    /** 要顯示的卡。 */
    static List<Card> cards(JSONObject alerts) {
        List<Card> out = new ArrayList<>();
        JSONArray cards = alerts == null ? null : alerts.optJSONArray("cards");
        for (int i = 0; cards != null && i < cards.length(); i++) {
            Card c = Card.parse(cards.optJSONObject(i));
            if (c != null) out.add(c);
        }
        return out;
    }
}
