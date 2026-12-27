package tw.whaleradar.widget;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

/** 只負責下載與計算，不碰 Android 畫面。 */
final class Api {
    static final String RANKING_URL = BuildConfig.RANKING_URL;
    static final String INFO_URL = "https://api.hyperliquid.xyz/info";
    static final int MAX_POINTS = 60;

    private Api() {}

    /** 送出一個請求並讀完回應。 */
    interface Http {
        String send(String url, String jsonBody) throws IOException;
    }

    interface Call<T> {
        T run() throws Exception;
    }

    /** 一次讀取的結果，和「送出請求之前」的時間。 */
    static final class Timed<T> {
        final T value;
        final long at;
        /** 送出時的 elapsed：同一次更新裡各筆相隔多久用這個算，不受改時間影響。 */
        final long started;

        Timed(T value, long at, long started) {
            this.value = value;
            this.at = at;
            this.started = started;
        }
    }

    /** 單次請求從送出到讀完的上限；超過就不可信（例如途中手機休眠）。 */
    static final long REQUEST_MAX_MS = 60_000;

    /**
     * 資料的時間用送出請求之前的時間：回應裡的內容不可能比這更舊。
     * 從送出到讀完超過 REQUEST_MAX_MS 就丟掉，當作讀不到。
     */
    static <T> Timed<T> timed(Clock clock, Call<T> call) throws Exception {
        long at = clock.now(), start = clock.elapsed();
        T value = call.run();
        if (clock.elapsed() - start > REQUEST_MAX_MS) throw new IOException("request took too long");
        return new Timed<>(value, at, start);
    }

    static final Http NET = Api::http;

    static String http(String url, String jsonBody) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        try {
            c.setConnectTimeout(8_000);
            c.setReadTimeout(12_000);
            c.setUseCaches(false);
            if (jsonBody != null) {
                c.setRequestMethod("POST");
                c.setDoOutput(true);
                c.setRequestProperty("Content-Type", "application/json");
                try (OutputStream o = c.getOutputStream()) {
                    o.write(jsonBody.getBytes(StandardCharsets.UTF_8));
                }
            }
            int code = c.getResponseCode();
            if (code != 200) throw new IOException("HTTP " + code);
            try (InputStream in = c.getInputStream()) {
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                return out.toString("UTF-8");
            }
        } finally {
            c.disconnect();
        }
    }

    /** 排名檔原樣回傳；只確認有 board 陣列。 */
    static JSONObject ranking(Http http) throws IOException, JSONException {
        JSONObject r = new JSONObject(http.send(RANKING_URL, null));
        r.getJSONArray("board");
        // 含 NaN 之類存不回去的值，就當作排名檔讀不到（沿用已存的）
        if (r.toString() == null) throw new JSONException("ranking cannot be stored");
        return r;
    }

    private static String info(Http http, String type, String user) throws IOException, JSONException {
        return http.send(INFO_URL, new JSONObject().put("type", type).put("user", user).toString());
    }

    /** 一頁成交最多幾筆（API 的上限）。 */
    static final int FILL_PAGE = 2000;

    /** 完整的帳戶狀態。dex 是 null 表示主要市場；HIP-3 的市場（例如 "xyz"）要另外查。 */
    static JSONObject accountState(Http http, String user, String dex) throws IOException, JSONException {
        JSONObject body = new JSONObject().put("type", "clearinghouseState").put("user", user);
        if (dex != null) body.put("dex", dex);
        return new JSONObject(http.send(INFO_URL, body.toString()));
    }

    /**
     * start 之後的成交，舊的在前；同一張單同一時間的成交由 API 先合併。一頁滿了就接著讀下一頁，最多 maxPages 頁。
     * 不含 TWAP 的成交（API 另外放）。
     */
    static JSONArray fills(Http http, String user, long start, int maxPages) throws IOException, JSONException {
        JSONArray out = new JSONArray();
        java.util.Set<Long> seen = new java.util.HashSet<>();
        long from = start;
        for (int page = 0; page < maxPages; page++) {
            JSONArray got = new JSONArray(http.send(INFO_URL, new JSONObject().put("type", "userFillsByTime")
                    .put("user", user).put("startTime", from).put("aggregateByTime", true).toString()));
            long last = from;
            for (int i = 0; i < got.length(); i++) {
                JSONObject f = got.getJSONObject(i);
                last = Math.max(last, f.getLong("time"));
                // 下一頁從上一頁最後一筆的時間開始，會重複幾筆，用成交代號去掉
                if (seen.add(f.getLong("tid"))) out.put(f);
            }
            if (got.length() < FILL_PAGE || last == from) break;
            from = last;
        }
        return out;
    }

    /** 倉位摘要：{n, side:"L"|"S", coin, value, liq?}；n=0 表示空倉，沒有 liq 表示「無」。 */
    static JSONObject positions(Http http, String user) throws IOException, JSONException {
        return summarize(new JSONObject(info(http, "clearinghouseState", user)));
    }

    static JSONObject summarize(JSONObject state) throws JSONException {
        JSONArray aps = state.getJSONArray("assetPositions");
        int n = 0;
        double maxValue = 0, topSzi = 0;
        String coin = null;
        double[][] rows = new double[aps.length()][];
        for (int i = 0; i < aps.length(); i++) {
            JSONObject p = aps.getJSONObject(i).getJSONObject("position");
            double szi = num(p, "szi");
            double value = num(p, "positionValue");
            // 缺了方向、金額或幣種就當作讀不到，不拿 0 或空白去補
            if (Double.isNaN(szi) || Double.isNaN(value) || p.isNull("coin")) {
                throw new JSONException("incomplete position");
            }
            double liq = liquidationPx(p);
            if (szi == 0) continue;
            rows[n++] = new double[] {szi, value, liq};
            if (coin == null || value > maxValue) {
                maxValue = value;
                topSzi = szi;
                coin = p.getString("coin");
            }
        }
        JSONObject out = new JSONObject().put("n", n);
        if (n == 0) return out;
        out.put("side", topSzi > 0 ? "L" : "S").put("coin", coin).put("value", maxValue);
        double best = Double.NaN;
        for (int i = 0; i < n; i++) {
            double szi = Math.abs(rows[i][0]), value = rows[i][1], liq = rows[i][2];
            // 容許浮點誤差：剛好 5% 的倉位要算進來
            if (value <= 0 || value < maxValue * 0.05 * (1 - 1e-9) || Double.isNaN(liq)) continue;
            double price = value / szi;
            double pct = Math.abs(price - liq) / price * 100;
            pct = Math.round(pct * 1e9) / 1e9; // 剛好 10% 不能因浮點誤差變成 9.99…
            if (Double.isNaN(best) || pct < best) best = pct;
        }
        if (!Double.isNaN(best) && !Double.isInfinite(best)) out.put("liq", best);
        return out;
    }

    /** 近 7 天累計盈虧，最多 MAX_POINTS 點（保留最後一點）。 */
    static JSONArray weekPnl(Http http, String user) throws IOException, JSONException {
        return weekCurve(new JSONArray(info(http, "portfolio", user)));
    }

    static JSONArray weekCurve(JSONArray periods) throws JSONException {
        for (int i = 0; i < periods.length(); i++) {
            JSONArray pair = periods.getJSONArray(i);
            if (!"week".equals(pair.optString(0))) continue;
            JSONArray hist = pair.getJSONObject(1).getJSONArray("pnlHistory");
            int len = hist.length();
            JSONArray out = new JSONArray();
            int count = Math.min(len, MAX_POINTS);
            for (int k = 0; k < count; k++) {
                int idx = count == 1 ? len - 1 : (int) Math.round((double) k * (len - 1) / (count - 1));
                out.put(Double.parseDouble(hist.getJSONArray(idx).getString(1)));
            }
            return out;
        }
        throw new JSONException("no week");
    }

    /**
     * 只有明確的 JSON null 才是「沒有強平價」（回傳 NaN）。
     * 缺欄位、或不是有限的數字，表示格式變了：整個帳戶當作讀不到。
     */
    private static double liquidationPx(JSONObject p) throws JSONException {
        if (!p.has("liquidationPx")) throw new JSONException("liquidationPx missing");
        if (p.isNull("liquidationPx")) return Double.NaN;
        Object raw = p.get("liquidationPx");
        if (!(raw instanceof String) && !(raw instanceof Number)) throw new JSONException("liquidationPx not a number");
        double v;
        try {
            v = Double.parseDouble(raw.toString());
        } catch (NumberFormatException e) {
            throw new JSONException("liquidationPx not a number");
        }
        if (Double.isNaN(v) || Double.isInfinite(v)) throw new JSONException("liquidationPx not a number");
        return v;
    }

    private static double num(JSONObject o, String key) {
        if (o.isNull(key)) return Double.NaN;
        try {
            return Double.parseDouble(o.getString(key));
        } catch (Exception e) {
            return Double.NaN;
        }
    }
}
