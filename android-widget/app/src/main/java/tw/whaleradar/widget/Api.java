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
    static final String RANKING_URL =
            "https://raw.githubusercontent.com/JasonYuYang/Whale-Radar/main/ranking.json";
    static final String INFO_URL = "https://api.hyperliquid.xyz/info";
    static final int MAX_POINTS = 60;

    private Api() {}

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
    static JSONObject ranking() throws IOException, JSONException {
        JSONObject r = new JSONObject(http(RANKING_URL, null));
        r.getJSONArray("board");
        return r;
    }

    private static String info(String type, String user) throws IOException, JSONException {
        return http(INFO_URL, new JSONObject().put("type", type).put("user", user).toString());
    }

    /** 倉位摘要：{n, side:"L"|"S", coin, value, liq?}；n=0 表示空倉，沒有 liq 表示「無」。 */
    static JSONObject positions(String user) throws IOException, JSONException {
        return summarize(new JSONObject(info("clearinghouseState", user)));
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
            if (szi == 0) continue;
            rows[n++] = new double[] {szi, value, num(p, "liquidationPx")};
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
    static JSONArray weekPnl(String user) throws IOException, JSONException {
        return weekCurve(new JSONArray(info("portfolio", user)));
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

    private static double num(JSONObject o, String key) {
        if (o.isNull(key)) return Double.NaN;
        try {
            return Double.parseDouble(o.getString(key));
        } catch (Exception e) {
            return Double.NaN;
        }
    }
}
