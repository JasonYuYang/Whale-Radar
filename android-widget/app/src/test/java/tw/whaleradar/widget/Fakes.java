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
        volatile Hook hook = (type, user) -> {};
        final Map<String, String> positions = new HashMap<>();

        @Override
        public String send(String url, String body) throws IOException {
            String type = "ranking", user = null;
            if (body != null) {
                type = field(body, "type");
                user = field(body, "user");
            }
            hook.before(type, user);
            if (offline) throw new IOException("offline");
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

        /** 現在畫面上會是什麼。 */
        Screen screen() {
            store.expire();
            return Screen.of(store.load(), clock.now(), 6, store.busy(), TAIPEI, words);
        }
    }
}
