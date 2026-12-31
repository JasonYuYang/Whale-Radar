package tw.whaleradar.widget;

import java.io.IOException;
import java.time.Instant;
import java.time.ZoneId;
import java.util.HashMap;
import java.util.Map;

/** 測試用的假儲存、假時鐘、假網路。 */
final class Fakes {
    static final ZoneId TAIPEI = ZoneId.of("Asia/Taipei");
    static final long T0 = Instant.parse("2026-12-26T02:00:00Z").toEpochMilli(); // 台北 10:00
    static final String A = "0xaaaa", B = "0xbbbb";

    private Fakes() {}

    static final class MemKv implements Kv {
        private final Map<String, String> map = new HashMap<>();

        @Override
        public synchronized String get(String key) {
            return map.get(key);
        }

        @Override
        public synchronized void put(String key, String value) {
            if (value == null) map.remove(key);
            else map.put(key, value);
        }
    }

    static final class ManualClock implements Clock {
        private long now = T0, elapsed = 30_000, boot = 7;

        @Override
        public synchronized long now() {
            return now;
        }

        @Override
        public synchronized long elapsed() {
            return elapsed;
        }

        @Override
        public synchronized long boot() {
            return boot;
        }

        /** 重開機：開機後經過的時間歸零。 */
        synchronized void reboot() {
            boot++;
            elapsed = 0;
        }

        /** 只有牆上時鐘跳動（例如使用者改時間、網路對時），實際沒有經過那麼久。 */
        synchronized void jumpWallClock(long ms) {
            now += ms;
        }

        /** 時間過去了（休眠也算）。 */
        synchronized void advance(long ms) {
            now += ms;
            elapsed += ms;
        }
    }

    interface Hook {
        /** 回應送回之前呼叫；type 是 "ranking"、"clearinghouseState" 或 "portfolio"。 */
        void before(String type, String user) throws IOException;
    }

    static final class Net implements Api.Http {
        volatile boolean offline;
        volatile String ranking = ranking(A, B);
        /** 每小時的兩個檔；null 表示讀不到（404）。 */
        volatile String list, alerts, follow;
        final java.util.List<String> asked = java.util.Collections.synchronizedList(new java.util.ArrayList<>());
        volatile Hook hook = (type, user) -> {};
        final Map<String, String> positions = new HashMap<>();

        @Override
        public String send(String url, String body) throws IOException {
            String type = url.endsWith("list.json") ? "list" : url.endsWith("alerts.json") ? "alerts" : url.endsWith("follow.json") ? "follow" : "ranking", user = null;
            if (body != null) {
                type = field(body, "type");
                user = field(body, "user");
            }
            asked.add(type);
            hook.before(type, user);
            if (offline) throw new IOException("offline");
            if (type.equals("list") || type.equals("alerts") || type.equals("follow")) {
                String file = type.equals("list") ? list : type.equals("alerts") ? alerts : follow;
                if (file == null) throw new IOException("HTTP 404");
                return file;
            }
            if (type.equals("ranking")) return ranking;
            if (type.equals("portfolio")) return portfolio(-5, 3, 12);
            String p = positions.get(user);
            return p != null ? p : state(position("BTC", "2", "200000", "\"80000\""));
        }
    }

    private static String field(String json, String key) {
        String mark = "\"" + key + "\":\"";
        int from = json.indexOf(mark) + mark.length();
        return json.substring(from, json.indexOf('"', from));
    }

    /** 傳 null 的那一項沒有 address 欄位。 */
    static String ranking(String... addresses) {
        StringBuilder board = new StringBuilder();
        for (int i = 0; i < addresses.length; i++) {
            board.append(i == 0 ? "" : ",").append("{\"name\":\"name").append(i + 1).append("\",\"rank\":").append(i + 1)
                    .append(",\"score\":").append(90 - i);
            if (addresses[i] != null) board.append(",\"address\":\"").append(addresses[i]).append("\"");
            board.append("}");
        }
        return "{\"rankedAt\":\"" + Instant.ofEpochMilli(T0 - 3_600_000) + "\",\"listDate\":\"2026-12-26\","
                + "\"ranked\":27,\"total\":30,\"board\":[" + board + "]}";
    }

    /** liq 是原始 JSON 片段，例如 "\"80000\""、"null"、"{}"；傳 null 表示不放這個欄位。 */
    static String position(String coin, String szi, String value, String liq) {
        return "{\"position\":{\"coin\":\"" + coin + "\",\"szi\":\"" + szi + "\",\"positionValue\":\"" + value + "\""
                + (liq == null ? "" : ",\"liquidationPx\":" + liq) + "}}";
    }

    static String state(String... positions) {
        return "{\"assetPositions\":[" + String.join(",", positions) + "]}";
    }

    static String portfolio(double... pnl) {
        StringBuilder hist = new StringBuilder();
        for (int i = 0; i < pnl.length; i++) {
            hist.append(i == 0 ? "" : ",").append("[").append(T0 - 1000L * (pnl.length - i)).append(",\"").append(pnl[i]).append("\"]");
        }
        return "[[\"day\",{\"pnlHistory\":[]}],[\"week\",{\"pnlHistory\":[" + hist + "]}]]";
    }

    /** 42 個字元的地址：0x 後面全是同一個字。 */
    static String addr(char c) {
        return "0x" + String.valueOf(c).repeat(40);
    }

    /** list.json：前 held 個在名單內，名次照順序（最後一個名單內的人是第 held+1 名，和真實情況一樣可以不連號）。 */
    static String list(boolean ready, long dataTime, int held, String... addresses) {
        StringBuilder rows = new StringBuilder();
        String[] labels = {"偏多", "偏空", "已對沖", "方向不明"}, dirs = {"long", "short", "flat", "unknown"};
        for (int i = 0; i < addresses.length; i++) {
            int place = i == held - 1 ? held + 1 : i >= held ? (i == held ? held : i + 1) : i + 1;
            rows.append(i == 0 ? "" : ",").append("{\"a\":\"").append(addresses[i]).append("\",\"name\":\"L").append(i + 1)
                    .append("\",\"place\":").append(place).append(",\"held\":").append(i < held).append(i < held ? ",\"days\":" + (i + 2) : "")
                    .append(",\"lev\":").append(i == 1 ? "3" : "1.2").append(",\"turn\":").append(i == 0 ? "0.4" : "null")
                    .append(",\"turnDays\":").append(i == 0 ? "14" : "null")
                    .append(",\"side\":{\"dir\":\"").append(dirs[i % 4]).append("\",\"label\":\"").append(labels[i % 4]).append("\"}")
                    .append(",\"info\":").append(i == 3 ? "null" : "{\"net\":1000000,\"gross\":4000000,\"liquidations\":" + (i == 2 ? 2 : 0)
                            + ",\"holdHours\":5,\"trips\":30,\"top\":{\"coin\":\"BTC\",\"long\":true,\"value\":3000000,\"hedgedPct\":0},\"unread\":[]}")
                    .append(",\"infoAt\":").append(i == 3 ? "null" : "\"" + Instant.ofEpochMilli(dataTime + 600_000) + "\"").append("}");
        }
        return "{\"v\":2,\"rule\":\"rule-1\",\"asof\":" + dataTime / 3_600_000 + ",\"at\":\"" + Instant.ofEpochMilli(dataTime - 12 * 3_600_000L)
                + "\",\"dataTime\":\"" + Instant.ofEpochMilli(dataTime) + "\",\"pool\":59,\"total\":288,\"status\":\"ok\",\"ready\":" + ready
                + ",\"rows\":[" + rows + "]}";
    }

    /** alerts.json：有效時間是資料時間加 3 小時。coins 有東西就是急跌那一行。 */
    static String alerts(String status, long dataTime, String... coins) {
        String line = !status.equals("ok") ? "{\"code\":\"incomplete\",\"text\":\"資料不完整，無法判斷風險\"}"
                : coins.length == 0 ? "{\"code\":\"none\",\"text\":\"今天沒有新的風險警示\"}"
                : "{\"code\":\"risk\",\"coins\":[\"" + String.join("\",\"", coins) + "\"],\"text\":\"急跌：" + String.join("、", java.util.Arrays.copyOf(coins, Math.min(2, coins.length)))
                + (coins.length > 2 ? " 等 " + coins.length + " 檔" : "") + "，預期波動變大，方向不明\"}";
        String when = Instant.ofEpochMilli(dataTime).toString();
        String card = "{\"coin\":\"ETH\",\"level\":\"risk\",\"code\":\"risk\",\"act\":\"預期波動變大，方向不明；檢查保證金\",\"why\":\"ETH 已從高點跌 9%\","
                + "\"facts\":[{\"t\":\"12/26 01:00\",\"text\":\"急跌條件成立\"}],\"steps\":[{\"q\":\"這代表什麼？\",\"a\":\"這是已經發生的變化，不是預測。\"}],"
                + "\"against\":[\"急跌後也常反彈\"],\"drop\":\"價格回到 24 小時前的水準\",\"until\":\"12/27 02:00\",\"dataTime\":\"" + when + "\"}";
        // 少了反對證據的卡不能顯示
        String broken = "{\"coin\":\"SOL\",\"level\":\"watch\",\"code\":\"research\",\"act\":\"列入研究清單\",\"why\":\"x\",\"facts\":[{\"t\":\"t\",\"text\":\"x\"}],"
                + "\"steps\":[{\"q\":\"q\",\"a\":\"a\"}],\"against\":[],\"drop\":\"d\",\"until\":\"u\",\"dataTime\":\"" + when + "\"}";
        return "{\"v\":1,\"asof\":" + dataTime / 3_600_000 + ",\"dataTime\":\"" + when + "\",\"goodUntil\":\"" + Instant.ofEpochMilli(dataTime + 3 * 3_600_000L)
                + "\",\"status\":\"" + status + "\",\"line\":" + line + ",\"cards\":" + (status.equals("ok") ? "[" + card + "," + broken + "]" : "[]") + "}";
    }

    /** 一組接好的假環境。 */
    static final class World {
        final MemKv kv = new MemKv();
        final ManualClock clock = new ManualClock();
        final Net net = new Net();
        Words words = Words.ZH;
        Store store = new Store(kv, clock);
        Updater updater = new Updater(store, net, clock, () -> {});

        /** 行程被關掉再起來：記憶體裡的東西都沒了，只剩存起來的。 */
        void restartProcess() {
            store = new Store(kv, clock);
            updater = new Updater(store, net, clock, () -> {});
        }

        /** 完整跑一次更新。 */
        void update() {
            updater.run(updater.announce(), new Store.Run());
        }

        /** 現在固定 6 行的畫面（Android 8–11 的大尺寸）上會是什麼。 */
        Screen screen() {
            return screen(6);
        }

        /** 可以捲動的清單（Android 12 以上）用 Integer.MAX_VALUE。 */
        Screen screen(int rows) {
            store.expire();
            return Screen.of(store.view(), clock.now(), rows, store.busy(), TAIPEI, words);
        }
    }
}
