package tw.whaleradar.widget;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

/** 明細頁用的資料：每一筆持倉、近期成交的合併、分頁。 */
public class TraderTest {
    private static String pos(String coin, String szi, String entry, String value, String upnl, String liq, String funding) {
        return "{\"position\":{\"coin\":\"" + coin + "\",\"szi\":\"" + szi + "\",\"leverage\":{\"type\":\"cross\",\"value\":40},"
                + "\"entryPx\":\"" + entry + "\",\"positionValue\":\"" + value + "\",\"unrealizedPnl\":\"" + upnl + "\","
                + "\"liquidationPx\":" + liq + ",\"cumFunding\":{\"sinceOpen\":\"" + funding + "\"}}}";
    }

    private static JSONObject state(String... positions) throws Exception {
        return new JSONObject("{\"marginSummary\":{\"accountValue\":\"228742.2\",\"totalNtlPos\":\"700000\"},"
                + "\"assetPositions\":[" + String.join(",", positions) + "]}");
    }

    @Test
    public void everyPositionIsListedLargestFirstWithEntryAndProfit() throws Exception {
        Trader.Account a = Trader.account(state(
                pos("ETH", "100", "1900", "200000", "10000", "null", "12.5"),
                pos("BTC", "-10", "48000", "500000", "-20000", "\"150000\"", "-326.8"),
                pos("SOL", "0", "1", "0", "0", "null", "0")));
        assertEquals(228742.2, a.equity, 1e-9);
        assertEquals(700000, a.notional, 1e-9);
        assertEquals(2, a.positions.size());
        Trader.Pos btc = a.positions.get(0);
        assertEquals("BTC", btc.coin);
        assertTrue(!btc.isLong);
        assertEquals(48000, btc.entry, 1e-9);
        assertEquals(50000, btc.mark, 1e-9);
        assertEquals(-20000, btc.upnl, 1e-9);
        assertEquals(40, btc.leverage);
        assertEquals(200.0, btc.liqPct, 1e-9);
        assertEquals(-326.8, btc.funding, 1e-9);
        Trader.Pos eth = a.positions.get(1);
        assertTrue(eth.isLong);
        assertNull(eth.liqPct);
    }

    @Test
    public void aBrokenAccountIsUnavailableNotZero() throws Exception {
        try {
            Trader.account(new JSONObject("{\"assetPositions\":[]}"));
            fail();
        } catch (org.json.JSONException expected) {
        }
        try {
            Trader.account(state("{\"position\":{\"coin\":\"BTC\",\"szi\":\"1\"}}"));
            fail();
        } catch (org.json.JSONException expected) {
        }
    }

    private static String fill(long tid, long time, String coin, String dir, String px, String sz, String pnl, String fee) {
        return "{\"tid\":" + tid + ",\"time\":" + time + ",\"coin\":\"" + coin + "\",\"dir\":\"" + dir + "\",\"px\":\"" + px
                + "\",\"sz\":\"" + sz + "\",\"closedPnl\":\"" + pnl + "\",\"fee\":\"" + fee + "\"}";
    }

    @Test
    public void fillsOnTheSameDayCoinAndDirectionBecomeOneLine() throws Exception {
        long t = Fakes.T0; // 台北 12/26 10:00
        JSONArray fills = new JSONArray("[" + String.join(",",
                fill(1, t, "BTC", "Open Short", "50000", "1", "0", "5"),
                fill(2, t + 60_000, "BTC", "Open Short", "51000", "3", "0", "15"),
                fill(3, t + 120_000, "ETH", "Close Long", "2000", "10", "1500", "2"),
                fill(4, t + 86_400_000L, "BTC", "Close Short", "49000", "4", "-800", "20")) + "]");
        List<Trader.Trade> list = Trader.trades(fills, Fakes.TAIPEI);
        assertEquals(3, list.size());
        // 新的在前
        assertEquals("Close Short", list.get(0).dir);
        assertEquals("ETH", list.get(1).coin);
        Trader.Trade open = list.get(2);
        assertEquals(2, open.fills);
        assertEquals(203000, open.notional, 1e-6);
        assertEquals(50750, open.avgPx(), 1e-6);
        assertEquals(20, open.fee, 1e-9);
        // 已實現盈虧要扣手續費：1500 - 800 - (5 + 15 + 2 + 20)
        assertEquals(658, Trader.realized(list), 1e-9);
        assertEquals("開空", Words.ZH.dir(open.dir));
        assertEquals("平多", Words.ZH.dir("Close Long"));
        assertEquals("多翻空", Words.ZH.dir("Long > Short"));
        assertEquals("Liquidated Cross Long", Words.ZH.dir("Liquidated Cross Long"));
        assertEquals("Open Short", Words.EN.dir(open.dir));
        assertEquals("+$658", Words.ZH.signed(658));
        assertEquals("-$4436", Words.ZH.signed(-4436));
    }

    @Test
    public void aFullPageIsFollowedByTheNextAndRepeatsAreDropped() throws Exception {
        List<String> asked = new ArrayList<>();
        Api.Http http = (url, body) -> {
            JSONObject b;
            try {
                b = new JSONObject(body);
                assertEquals("userFillsByTime", b.getString("type"));
                assertTrue(b.getBoolean("aggregateByTime"));
                long start = b.getLong("startTime");
                asked.add(String.valueOf(start));
                StringBuilder out = new StringBuilder("[");
                // 第一頁滿 2000 筆（時間 1000..2999），第二頁從 2999 開始、只有 3 筆，其中一筆是重複的
                int n = start == 500 ? Api.FILL_PAGE : 3;
                long from = start == 500 ? 1000 : start;
                for (int i = 0; i < n; i++) {
                    out.append(i == 0 ? "" : ",").append(fill(from + i, from + i, "BTC", "Open Long", "1", "1", "0", "0"));
                }
                return out.append("]").toString();
            } catch (org.json.JSONException e) {
                throw new java.io.IOException(e);
            }
        };
        JSONArray all = Api.fills(http, "0xaaaa", 500, 5);
        assertEquals(java.util.Arrays.asList("500", "2999"), asked);
        assertEquals(Api.FILL_PAGE + 2, all.length());
        // 頁數上限
        asked.clear();
        Api.fills((url, body) -> {
            asked.add("x");
            StringBuilder out = new StringBuilder("[");
            long base = asked.size() * 10_000L;
            for (int i = 0; i < Api.FILL_PAGE; i++) out.append(i == 0 ? "" : ",").append(fill(base + i, base + i, "BTC", "Open Long", "1", "1", "0", "0"));
            return out.append("]").toString();
        }, "0xaaaa", 0, 3);
        assertEquals(3, asked.size());
    }
}
