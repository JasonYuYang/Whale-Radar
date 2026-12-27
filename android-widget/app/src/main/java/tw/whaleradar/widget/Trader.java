package tw.whaleradar.widget;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 一個帳戶的明細：目前每一筆持倉、近期成交。只做解析和加總，不依賴 Android。 */
final class Trader {
    private Trader() {}

    static final class Pos {
        String coin;
        boolean isLong;
        /** 倉位金額、進場均價、現價（金額 ÷ 數量）、浮動盈虧、開倉以來付出的資金費（負的是收到）。 */
        double value, entry, mark, upnl, funding;
        int leverage;
        /** 現價到強平價的距離（%）；沒有強平價就是 null。 */
        Double liqPct;
    }

    static final class Account {
        /** 合約帳戶淨值、所有倉位金額合計。 */
        double equity, notional;
        final List<Pos> positions = new ArrayList<>();
    }

    /** 缺了必要欄位就丟例外（當作讀不到），不拿 0 去補。 */
    static Account account(JSONObject state) throws JSONException {
        Account a = new Account();
        JSONObject m = state.getJSONObject("marginSummary");
        a.equity = Double.parseDouble(m.getString("accountValue"));
        a.notional = Double.parseDouble(m.getString("totalNtlPos"));
        JSONArray aps = state.getJSONArray("assetPositions");
        for (int i = 0; i < aps.length(); i++) {
            JSONObject p = aps.getJSONObject(i).getJSONObject("position");
            double szi = Double.parseDouble(p.getString("szi"));
            if (szi == 0) continue;
            Pos x = new Pos();
            x.coin = p.getString("coin");
            x.isLong = szi > 0;
            x.value = Double.parseDouble(p.getString("positionValue"));
            x.entry = Double.parseDouble(p.getString("entryPx"));
            x.mark = x.value / Math.abs(szi);
            x.upnl = Double.parseDouble(p.getString("unrealizedPnl"));
            x.leverage = p.getJSONObject("leverage").getInt("value");
            JSONObject f = p.optJSONObject("cumFunding");
            x.funding = f == null ? 0 : f.optDouble("sinceOpen", 0);
            if (!p.isNull("liquidationPx") && x.mark > 0) {
                x.liqPct = Math.abs(x.mark - Double.parseDouble(p.getString("liquidationPx"))) / x.mark * 100;
            }
            a.positions.add(x);
        }
        a.positions.sort((l, r) -> Double.compare(r.value, l.value));
        return a;
    }

    /** 同一天、同一個幣、同一個方向的成交合成一筆。 */
    static final class Trade {
        long day;
        String coin, dir;
        /** 成交金額合計、數量合計、已實現盈虧合計（未扣手續費）、手續費合計。 */
        double notional, size, pnl, fee;
        int fills;
        long last;

        double avgPx() {
            return size == 0 ? 0 : notional / size;
        }
    }

    /** @return 新的在前；同一天內照最後成交時間 */
    static List<Trade> trades(JSONArray fills, ZoneId zone) throws JSONException {
        Map<String, Trade> map = new LinkedHashMap<>();
        for (int i = 0; i < fills.length(); i++) {
            JSONObject f = fills.getJSONObject(i);
            long time = f.getLong("time");
            long day = Instant.ofEpochMilli(time).atZone(zone).toLocalDate().toEpochDay();
            String coin = f.getString("coin"), dir = f.optString("dir", "");
            String key = day + "|" + coin + "|" + dir;
            Trade t = map.get(key);
            if (t == null) {
                t = new Trade();
                t.day = day;
                t.coin = coin;
                t.dir = dir;
                map.put(key, t);
            }
            double px = Double.parseDouble(f.getString("px")), sz = Double.parseDouble(f.getString("sz"));
            t.notional += px * sz;
            t.size += sz;
            t.pnl += f.optDouble("closedPnl", 0);
            t.fee += f.optDouble("fee", 0);
            t.fills++;
            t.last = Math.max(t.last, time);
        }
        List<Trade> out = new ArrayList<>(map.values());
        out.sort((l, r) -> Long.compare(r.last, l.last));
        return out;
    }

    /** 已實現盈虧合計，已扣手續費。 */
    static double realized(List<Trade> trades) {
        double sum = 0;
        for (Trade t : trades) sum += t.pnl - t.fee;
        return sum;
    }
}
