package tw.whaleradar.widget;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.json.JSONObject;
import org.junit.Test;

import java.util.List;

/** 排名檔的 info 變成畫面上的警示和事實：門檻、順序、沒有資料時不亂寫。 */
public class NotesTest {
    private static JSONObject info(String body) throws Exception {
        return new JSONObject("{" + body + "}");
    }

    @Test
    public void nothingWithoutInfo() {
        assertEquals("", Notes.tag(null, Words.ZH));
        assertTrue(Notes.facts(null, Fakes.TAIPEI, Words.ZH).isEmpty());
        assertEquals("", Notes.consensus(null, Words.ZH));
    }

    @Test
    public void quietAccountHasNoWarning() throws Exception {
        // 門檻的另一邊：對沖 49%、浮虧 9.9%、加倉 9 次全是攤平、加倉很多但只有 59% 攤平、歷史總損益是 0
        assertEquals("", Notes.tag(info("\"top\":{\"coin\":\"BTC\",\"long\":true,\"hedgedPct\":49},\"upnlPct\":-9.9,"
                + "\"adds\":9,\"addsLosing\":9,\"liquidations\":0,\"allTimePnl\":0,\"sameAs\":null"), Words.ZH));
        assertEquals("", Notes.tag(info("\"adds\":100,\"addsLosing\":59,\"upnlPct\":null,\"allTimePnl\":null"), Words.ZH));
    }

    @Test
    public void everyWarningInOrderAndTheRowShowsTwo() throws Exception {
        JSONObject i = info("\"sameAs\":1,\"top\":{\"coin\":\"HYPE\",\"long\":false,\"hedgedPct\":95},\"upnlPct\":-13.8,"
                + "\"liquidations\":2,\"adds\":10,\"addsLosing\":6,\"allTimePnl\":-2400000");
        List<Notes.Note> n = Notes.warnings(i, Fakes.TAIPEI, Words.ZH);
        String[] want = {"同 #1", "對沖 95%", "浮虧 14%", "強平 2 次", "逆勢加倉", "歷史總虧"};
        assertEquals(want.length, n.size());
        for (int k = 0; k < want.length; k++) assertEquals(want[k], n.get(k).tag);
        assertTrue(n.get(1).line.contains("做空 HYPE"));
        assertTrue(n.get(5).line.contains("-$240萬"));
        assertEquals("同 #1 · 對沖 95%", Notes.tag(i, Words.ZH));
        assertEquals("Same as #1 · 95% hedged", Notes.tag(i, Words.EN));
    }

    @Test
    public void factsSayWhatIsMissingInsteadOfGuessing() throws Exception {
        List<String> f = Notes.facts(info("\"equity\":2723044,\"allTimePnl\":2002258,\"gross\":2217857,\"net\":-1908156,\"otherNotional\":593158,"
                + "\"trips\":8,\"holdHours\":0.6,\"winRate\":null,\"profitFactor\":null,\"worstPct\":-1.3,\"stops\":0,"
                + "\"coins\":[\"BTC\",\"ETH\"],\"longShare\":20,\"ranks\":[4,6,10],\"fillsFrom\":1798000000000,\"fillsCapped\":false"),
                Fakes.TAIPEI, Words.ZH);
        String all = String.join("\n", f);
        assertTrue(all, all.contains("帳戶總淨值 $272萬（含現貨） · 開戶以來 +$200萬"));
        assertTrue(all, all.contains("淨做空 $191萬"));
        assertTrue(all, all.contains("其中 $59萬 在主市場以外"));
        assertTrue(all, all.contains("持倉時間中位數 36 分鐘（8 筆完整交易）"));
        assertTrue(all, all.contains("不到 20 筆不算勝率"));
        // 只有 4 筆完整交易就不寫持倉時間
        assertTrue(!String.join("", Notes.facts(info("\"trips\":4,\"holdHours\":0.4"), Fakes.TAIPEI, Words.ZH)).contains("持倉時間"));
        assertTrue(all, all.contains("最大單筆虧損：淨值的 1.3%"));
        assertTrue(all, all.contains("沒有掛停損單"));
        assertTrue(all, all.contains("最近 3 天的名次：4 → 6 → 10"));
        assertTrue(all, !all.contains("勝率 "));
        // 只有一天的名次不寫趨勢；成交被截斷要說
        List<String> g = Notes.facts(info("\"ranks\":[4],\"fillsFrom\":1798000000000,\"fillsCapped\":true,\"winRate\":94,\"profitFactor\":120.21,\"trips\":36"),
                Fakes.TAIPEI, Words.ZH);
        String s = String.join("\n", g);
        assertTrue(s, !s.contains("名次"));
        assertTrue(s, s.contains("不滿 30 天"));
        assertTrue(s, s.contains("完整交易勝率 94% · 賺的總額是賠的 120 倍"));
    }

    @Test
    public void unreadIsNamedAndNeverReadsAsClean() throws Exception {
        // 成交和現貨沒讀到：欄位是 null，不能出現「強平 0 次」之類的字，也不能標對沖
        JSONObject i = info("\"unread\":[\"fills\",\"spot\"],\"liquidations\":null,\"adds\":null,\"addsLosing\":null,\"upnlPct\":null,"
                + "\"top\":{\"coin\":\"BTC\",\"long\":false,\"hedgedPct\":null},\"trips\":null,\"gross\":100,\"net\":0,\"otherNotional\":null");
        assertEquals("", Notes.tag(i, Words.ZH));
        String u = Notes.unread(i, Words.ZH);
        assertTrue(u, u.startsWith("這次沒讀到：成交") && u.contains("現貨"));
        assertEquals("", Notes.unread(info("\"unread\":[]"), Words.ZH));
        assertEquals("", Notes.unread(info("\"gross\":1"), Words.ZH));
        String f = String.join("\n", Notes.facts(i, Fakes.TAIPEI, Words.ZH));
        assertTrue(f, f.contains("沒有淨方向") && !f.contains("做多 $0") && !f.contains("完整交易"));
    }

    @Test
    public void aShortHistoryIsNotCalledThirtyDays() throws Exception {
        // 2026-12-26 02:50 UTC 起，成交被截斷
        JSONObject i = info("\"fillsCapped\":true,\"fillsFrom\":1798253400000,\"liquidations\":1,\"adds\":20,\"addsLosing\":20,\"gaps\":3");
        List<Notes.Note> n = Notes.warnings(i, Fakes.TAIPEI, Words.ZH);
        assertTrue(n.get(0).line, n.get(0).line.startsWith("12/26 起被強制平倉 1 次"));
        assertTrue(n.get(1).line, n.get(1).line.startsWith("12/26 起有 20 張加倉的單"));
        assertTrue(Notes.warnings(info("\"liquidations\":1"), Fakes.TAIPEI, Words.ZH).get(0).line.startsWith("近 30 天被強制平倉"));
        String f = String.join("\n", Notes.facts(i, Fakes.TAIPEI, Words.ZH));
        assertTrue(f, f.contains("成交紀錄有 3 處接不上"));
    }

    @Test
    public void consensusLine() throws Exception {
        JSONObject rank = info("\"consensus\":{\"size\":6,\"long\":1,\"short\":5,\"coin\":\"BTC\",\"coinLong\":false,\"coinCount\":3}");
        assertEquals("榜上 6 人：5 人淨做空、1 人淨做多 · 3 人最大倉是做空 BTC", Notes.consensus(rank.getJSONObject("consensus"), Words.ZH));
        assertEquals("Board of 6: 5 net short, 1 net long · 3 have Short BTC on top", Notes.consensus(rank.getJSONObject("consensus"), Words.EN));
        assertEquals("榜上 6 人：5 人淨做空、0 人淨做多、1 人沒有淨方向 · 3 人最大倉是做空 BTC",
                Notes.consensus(info("\"consensus\":{\"size\":6,\"long\":0,\"short\":5,\"coin\":\"BTC\",\"coinLong\":false,\"coinCount\":3}").getJSONObject("consensus"), Words.ZH));
        assertEquals("榜上 6 人：3 人淨做空、0 人淨做多、1 人沒有淨方向、1 人和別人重複不計、1 人讀不到 · 2 人最大倉是做空 BTC",
                Notes.consensus(info("\"consensus\":{\"size\":6,\"long\":0,\"short\":3,\"copies\":1,\"unread\":1,\"coin\":\"BTC\",\"coinLong\":false,\"coinCount\":2}").getJSONObject("consensus"), Words.ZH));
        // 只有一個人做的幣不算共識
        assertEquals("榜上 6 人：3 人淨做空、3 人淨做多",
                Notes.consensus(info("\"consensus\":{\"size\":6,\"long\":3,\"short\":3,\"coin\":\"BTC\",\"coinLong\":true,\"coinCount\":1}").getJSONObject("consensus"), Words.ZH));
    }

    @Test
    public void theWidgetRowCarriesTheTagFromTheRankingFile() throws Exception {
        Fakes.World w = new Fakes.World();
        String e = "{\"name\":\"a\",\"rank\":1,\"score\":90,\"address\":\"" + Fakes.A + "\",\"info\":{\"sameAs\":3,\"allTimePnl\":-1}}";
        w.net.ranking = Fakes.ranking(Fakes.A, Fakes.B).replace("\"board\":[",
                "\"consensus\":{\"size\":2,\"long\":0,\"short\":2,\"coin\":\"BTC\",\"coinLong\":false,\"coinCount\":2},\"all\":[" + e + "],\"board\":[");
        w.update();
        Screen s = Screen.of(w.store.view(), w.clock.now(), 99, false, Fakes.TAIPEI, Words.ZH);
        assertEquals("同 #3 · 歷史總虧", s.rows.get(0).tag);
        assertEquals("", s.rows.get(1).tag);
        assertEquals("榜上 2 人：2 人淨做空、0 人淨做多 · 2 人最大倉是做空 BTC", s.consensus);
    }

    /** 24 小時內做了什麼：和網頁同樣的字；讀不到不能寫成沒有變動。 */
    @Test
    public void whatHappenedInTheLastDay() throws Exception {
        JSONObject row = new JSONObject("{\"changes\":[{\"coin\":\"ETH\",\"was\":3727250,\"now\":0},{\"coin\":\"BTC\",\"was\":-595171,\"now\":476382},"
                + "{\"coin\":\"SOL\",\"was\":1380000,\"now\":8270000},{\"coin\":\"HYPE\",\"was\":0,\"now\":-500000},{\"coin\":\"ZEC\",\"was\":-8000000,\"now\":-2000000}]}");
        assertEquals(java.util.Arrays.asList("平掉 ETH 多單 $373萬", "BTC 由空單 $60萬 反手成多單 $48萬", "SOL 多單由 $138萬 加到 $827萬", "新開 HYPE 空單 $50萬", "ZEC 空單由 $800萬 減到 $200萬"),
                Notes.day(row, 250000, Words.ZH));
        assertEquals("BTC 多單 $1.00億，加了 $30萬", Words.ZH.change("BTC", 100.1e6, 100.4e6));
        assertEquals("Closed ETH long, $3.73M", Notes.day(row, 250000, Words.EN).get(0));
        assertEquals(java.util.Collections.singletonList("12 檔幣沒有超過 $25萬 的變動"), Notes.day(new JSONObject("{\"changes\":[]}"), 250000, Words.ZH));
        for (JSONObject bad : new JSONObject[] {null, new JSONObject(), new JSONObject("{\"changes\":null}"), new JSONObject("{\"changes\":[{\"coin\":\"ETH\",\"was\":1}]}")})
            assertEquals(java.util.Collections.singletonList("24 小時內的變動讀不到"), Notes.day(bad, 250000, Words.ZH));
    }
}
