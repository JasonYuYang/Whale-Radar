package tw.whaleradar.widget;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.json.JSONObject;
import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** 1.7：每小時的兩個檔（list.json、alerts.json）、最上面那一行風險、切換到測試中的名單。 */
public class LiveTest {
    private static final String NO = "資料不完整，無法判斷風險", QUIET = "今天沒有新的風險警示";
    private static final long HOUR = 3_600_000L;
    private static final String[] SIX = {Fakes.addr('1'), Fakes.addr('2'), Fakes.addr('3'), Fakes.addr('4'), Fakes.addr('5'), Fakes.addr('6')};
    private static final String[] EIGHT = {SIX[0], SIX[1], SIX[2], SIX[3], SIX[4], SIX[5], Fakes.addr('7'), Fakes.addr('8')};

    private static Fakes.World world(boolean ready) {
        Fakes.World w = new Fakes.World();
        w.net.list = Fakes.list(ready, Fakes.T0 - HOUR, 6, EIGHT);
        w.net.alerts = Fakes.alerts("ok", Fakes.T0 - HOUR);
        return w;
    }

    // ---- 那一行風險 ----

    @Test
    public void theLineComesFromTheFileAndIsNotShownBeforeTheFirstRead() {
        Fakes.World w = world(false);
        assertEquals("", w.screen().risk);
        w.update();
        assertEquals(QUIET, w.screen().risk);
        assertFalse(w.screen().riskWarn);
        w.net.alerts = Fakes.alerts("ok", Fakes.T0 - HOUR, "ETH", "SOL", "BTC");
        w.update();
        assertEquals("急跌：ETH、SOL 等 3 檔，預期波動變大，方向不明", w.screen().risk);
        assertTrue(w.screen().riskWarn);
    }

    /** 驗收 5：停掉更新、21% 讀不到、斷網，三種情況都只能寫資料不完整。 */
    @Test
    public void incompleteDataNeverReadsAsNothingNew() {
        // 每小時的工作自己說不完整（例如 21% 的帳戶讀不到）
        Fakes.World a = world(false);
        a.net.alerts = Fakes.alerts("incomplete", Fakes.T0 - HOUR);
        a.update();
        assertEquals(NO, a.screen().risk);
        assertTrue(a.screen().riskWarn);

        // 更新停了：檔案還讀得到，但已經過了它自己寫的有效時間
        Fakes.World b = world(false);
        b.net.alerts = Fakes.alerts("ok", Fakes.T0 - 5 * HOUR);
        b.update();
        assertEquals(NO, b.screen().risk);

        // 斷網，而且從來沒讀到過
        Fakes.World c = world(false);
        c.net.offline = true;
        c.update();
        assertEquals(NO, c.screen().risk);
        assertTrue(c.screen().risk.startsWith(NO));
        assertFalse(c.screen().risk.contains(QUIET));

        // 檔案格式不對（有回應但不能用）：不沿用成「沒有新的風險警示」以外的東西，也不讓更新失敗
        Fakes.World d = world(false);
        d.net.alerts = "{\"status\":\"ok\"}";
        d.update();
        assertTrue(d.screen().risk.startsWith(NO));
        assertFalse(d.screen().failed);
        assertEquals(2, d.screen().rows.size());
    }

    /** 驗收 4：斷網時保留舊的並標示時間；過了有效時間就變成資料不完整。 */
    @Test
    public void offlineKeepsTheOldLineWithItsTimeUntilItExpires() {
        Fakes.World w = world(false);
        w.net.alerts = Fakes.alerts("ok", Fakes.T0 - HOUR, "ETH");
        w.update();
        w.net.offline = true;
        w.clock.advance(30 * 60_000);
        w.update();
        // 資料時間是台北 09:00
        assertEquals("急跌：ETH，預期波動變大，方向不明 · 舊 09:00", w.screen().risk);
        w.clock.advance(2 * HOUR);
        assertEquals(NO + " · 舊 09:00", w.screen().risk);
        // 網路回來：新的檔案蓋過去，不再標舊
        w.net.offline = false;
        w.net.alerts = Fakes.alerts("ok", w.clock.now() - HOUR);
        w.update();
        assertEquals(QUIET, w.screen().risk);
    }

    @Test
    public void anOlderFileDoesNotReplaceANewerOne() {
        Fakes.World w = world(false);
        w.net.alerts = Fakes.alerts("ok", Fakes.T0 - HOUR, "ETH");
        w.update();
        w.net.alerts = Fakes.alerts("ok", Fakes.T0 - 2 * HOUR);
        w.update();
        assertTrue(w.screen().risk.startsWith("急跌：ETH"));
    }

    @Test
    public void theLineReadsInEnglishByItsCode() {
        Fakes.World w = world(false);
        w.words = Words.EN;
        w.update();
        assertEquals("No new risk warning today", w.screen().risk);
        w.net.alerts = Fakes.alerts("ok", Fakes.T0 - HOUR, "ETH", "SOL", "BTC");
        w.update();
        assertEquals("Sharp fall: ETH, SOL and 1 more. Expect larger swings; direction unknown", w.screen().risk);
        w.net.alerts = Fakes.alerts("incomplete", Fakes.T0 - HOUR);
        w.update();
        assertEquals("Data incomplete, risk cannot be judged", w.screen().risk);
    }

    // ---- 名單 ----

    @Test
    public void beforeTheSwitchTheOldRankingStays() {
        Fakes.World w = world(false);
        w.update();
        Screen s = w.screen();
        assertEquals(2, s.rows.size());
        assertEquals("#1 · 90 分", s.rows.get(0).sub);
        assertEquals("12/26 排名", s.rankDate);
        assertTrue(w.net.asked.contains("ranking"));
    }

    /** 驗收 6：切換後列前 10 名，標成在名單上的就是 list.json 的名單內 6 人，順序相同。 */
    @Test
    public void afterTheSwitchTheSixAndTheirOrderAreTheFiles() throws Exception {
        Fakes.World w = world(true);
        w.update();
        Screen s = w.screen(Integer.MAX_VALUE);
        List<String> shown = new ArrayList<>(), listed = new ArrayList<>();
        for (Screen.Row r : s.rows) {
            shown.add(r.address);
            if (r.sub.contains("名單")) listed.add(r.address);
        }
        // 照名次：名單外的第 6 名排在名單內的第 7 名前面
        assertEquals(Arrays.asList(SIX[0], SIX[1], SIX[2], SIX[3], SIX[4], EIGHT[6], SIX[5], EIGHT[7]), shown);
        assertEquals(Arrays.asList(SIX), listed);
        // 名次照檔案（不一定連號），沒有分數
        assertEquals("#1 · 偏多 · 名單 2 天", s.rows.get(0).sub);
        assertEquals("#6 · 已對沖", s.rows.get(5).sub);
        assertEquals("#7 · 淨空 · 名單 7 天", s.rows.get(6).sub);
        for (Screen.Row r : s.rows) assertFalse(r.sub, r.sub.contains("分"));
        assertEquals("12/25 名單", s.rankDate);
        assertFalse(s.rankDateRed);
        assertEquals("59/288 可評分", s.rankRest);
        assertEquals("強平 2 次", s.rows.get(2).tag);
        // 不再讀排名檔；只讀畫面上這些人的倉位
        assertFalse(w.net.asked.contains("ranking"));
        JSONObject addr = w.store.load().getJSONObject("addr");
        assertEquals(8, addr.length());
        // 放不下所有人（Android 8–11）：只列名單內的人
        Screen small = w.screen(6);
        for (int i = 0; i < 6; i++) assertEquals(SIX[i], small.rows.get(i).address);
        assertEquals(6, small.rows.size());
        assertEquals(3, w.screen(3).rows.size());
        assertFalse(s.failed);
    }

    @Test
    public void aSideThatCountsOtherMarketsIsCalledNetBesideAPositionTheOtherWay() {
        Fakes.World w = world(true);
        // 第 2 列在檔案裡是偏空，但主市場讀到的最大倉是做多（預設的假資料）
        w.update();
        assertEquals("#2 · 淨空 · 名單 3 天", w.screen().rows.get(1).sub);
        assertTrue(w.screen().rows.get(1).pill.startsWith("做多"));
        // 主市場的倉位也是做空時，照檔案寫
        w.net.positions.put(SIX[1], Fakes.state(Fakes.position("ETH", "-10", "300000", "null")));
        w.update();
        assertEquals("#2 · 偏空 · 名單 3 天", w.screen().rows.get(1).sub);
        w.words = Words.EN;
        assertEquals("#2 · Short · listed 3d", w.screen().rows.get(1).sub);
        assertEquals("#3 · Hedged · listed 4d", w.screen().rows.get(2).sub);
        assertEquals("#4 · Side unknown · listed 5d", w.screen().rows.get(3).sub);
    }

    /** 讀不到名單檔：保留舊的名單並標成舊的，整次更新不失敗，倉位照讀。 */
    @Test
    public void aListThatCannotBeReadKeepsTheOldOneAndDoesNotFailTheUpdate() {
        Fakes.World w = world(true);
        w.update();
        w.net.list = null;
        w.clock.advance(15 * 60_000);
        w.update();
        Screen s = w.screen();
        assertEquals(6, s.rows.size());
        assertFalse(s.failed);
        assertEquals("12/25 名單 舊", s.rankDate);
        assertTrue(s.rankDateRed);
        assertEquals("", s.rows.get(0).stale);
        // 名單檔回來了但格式不對：一樣保留舊的
        w.net.list = "{\"v\":2,\"rows\":[{}]}";
        w.update();
        assertEquals(6, w.screen().rows.size());
        // 名單超過 4 小時沒更新，就算讀得到也標舊
        w.net.list = Fakes.list(true, Fakes.T0 - HOUR, 6, EIGHT);
        w.clock.advance(5 * HOUR);
        w.update();
        assertTrue(w.screen().rankDateRed);
    }

    /**
     * 切換的那一刻：名單檔變成 ready 之後的第一次更新，新的 6 人和他們的數字一起出現。
     * 讀倉位的途中畫面還是原本的排名；那一行風險不必等，先出現。
     */
    @Test
    public void atTheSwitchTheNewNamesArriveTogetherWithTheirNumbers() {
        Fakes.World w = world(false);
        w.update();
        assertEquals("#1 · 90 分", w.screen().rows.get(0).sub);
        w.net.list = Fakes.list(true, Fakes.T0 - HOUR, 6, EIGHT);
        w.net.alerts = Fakes.alerts("ok", Fakes.T0 - HOUR, "ETH");
        List<String> during = java.util.Collections.synchronizedList(new ArrayList<>());
        w.net.hook = (type, user) -> {
            if (!type.equals("clearinghouseState")) return;
            Screen s = w.screen();
            during.add(s.rows.size() + " " + s.rows.get(0).sub + " " + s.rows.get(0).value + " | " + s.risk);
        };
        w.update();
        w.net.hook = (type, user) -> {};
        assertEquals(8, during.size());
        for (String seen : during) assertEquals("2 #1 · 90 分 $20萬 | 急跌：ETH，預期波動變大，方向不明", seen);
        Screen s = w.screen();
        assertEquals(6, s.rows.size());
        for (Screen.Row r : s.rows) assertEquals("$20萬", r.value);
        assertEquals("#1 · 偏多 · 名單 2 天", s.rows.get(0).sub);
        assertFalse(s.failed);
    }

    /** 兩個每小時的檔同時讀：其中一個卡住，另一個照樣送得出去。 */
    @Test
    public void theTwoHourlyFilesAreReadAtTheSameTime() throws Exception {
        Fakes.World w = world(false);
        java.util.concurrent.CountDownLatch both = new java.util.concurrent.CountDownLatch(2);
        boolean[] together = {true};
        w.net.hook = (type, user) -> {
            if (!type.equals("list") && !type.equals("alerts")) return;
            both.countDown();
            try {
                // 依序讀的話，第一個檔會在這裡等不到第二個
                if (!both.await(5, java.util.concurrent.TimeUnit.SECONDS)) together[0] = false;
            } catch (InterruptedException e) {
                together[0] = false;
            }
        };
        w.update();
        assertTrue(together[0]);
        assertEquals(QUIET, w.screen().risk);
    }

    /** 網路剛恢復：最先送出的那一行落空了，後面的倉位讀到了，就再讀一次，不讓它舊到下一次更新。 */
    @Test
    public void aLineMissedWhileTheNetworkWasComingBackIsReadAgainInTheSameUpdate() {
        Fakes.World w = world(false);
        w.net.alerts = Fakes.alerts("ok", Fakes.T0 - HOUR, "ETH");
        w.update();
        w.net.asked.clear();
        boolean[] first = {true};
        w.net.hook = (type, user) -> {
            if (type.equals("alerts") && first[0]) {
                first[0] = false;
                throw new java.io.IOException("network not back yet");
            }
        };
        w.update();
        assertEquals(2, java.util.Collections.frequency(w.net.asked, "alerts"));
        assertEquals("急跌：ETH，預期波動變大，方向不明", w.screen().risk);
        // 整個斷網時沒有倉位讀得到，就不多試：只問一次，照樣標成舊的
        w.net.hook = (type, user) -> {};
        w.net.offline = true;
        w.net.asked.clear();
        w.update();
        assertEquals(1, java.util.Collections.frequency(w.net.asked, "alerts"));
        assertTrue(w.screen().risk.endsWith("舊 09:00"));
    }

    /** 保留哪些地址、算不算失敗，名單和排名檔是同一條規則。 */
    @Test
    public void anEmptyListCountsAsNothingToReadOnlyWhenItWasActuallyRead() throws Exception {
        Fakes.World w = world(true);
        JSONObject nobody = new JSONObject(w.net.list);
        nobody.put("rows", new org.json.JSONArray());
        w.net.list = nobody.toString();
        w.update();
        assertEquals(0, w.screen().rows.size());
        assertFalse("讀到了、裡面真的沒有人：不是失敗", w.screen().failed);
        w.net.list = null;
        w.update();
        assertTrue("這次沒讀到名單，也沒讀到任何倉位：是失敗", w.screen().failed);
    }

    @Test
    public void aSideIsParsedOnceFromTheFilesDirection() throws Exception {
        assertEquals(Side.LONG, Side.parse(new JSONObject("{\"dir\":\"long\",\"label\":\"偏多\"}")));
        assertEquals(Side.NET_SHORT, Side.parse(new JSONObject("{\"dir\":\"short\",\"label\":\"淨空\"}")));
        assertEquals(Side.HEDGED, Side.parse(new JSONObject("{\"dir\":\"flat\",\"label\":\"已對沖\"}")));
        assertEquals(Side.FLAT, Side.parse(new JSONObject("{\"dir\":\"flat\",\"label\":\"空倉\"}")));
        // 方向以 dir 為準：label 換了寫法也不會認錯邊；不認得的 dir 一律是方向不明
        assertEquals(Side.SHORT, Side.parse(new JSONObject("{\"dir\":\"short\",\"label\":\"something new\"}")));
        assertEquals(Side.UNKNOWN, Side.parse(new JSONObject("{\"dir\":\"sideways\",\"label\":\"偏多\"}")));
        assertEquals(Side.UNKNOWN, Side.parse(null));
        // 旁邊的最大倉方向相反才改寫成淨多／淨空；對沖、空倉、方向不明不受影響
        assertEquals(Side.NET_LONG, Side.LONG.beside(false));
        assertEquals(Side.LONG, Side.LONG.beside(true));
        assertEquals(Side.SHORT, Side.SHORT.beside(null));
        assertEquals(Side.HEDGED, Side.HEDGED.beside(true));
        assertEquals(Side.UNKNOWN, Side.UNKNOWN.beside(false));
        for (Side side : Side.values()) {
            assertFalse(Words.ZH.sideLabel(side).isEmpty());
            assertFalse(Words.EN.sideLabel(side).isEmpty());
        }
    }

    /** 那一行只算一次：小工具、說明頁、推理頁拿到的是同一份。 */
    @Test
    public void theRiskLineIsWorkedOutInOnePlace() {
        Fakes.World w = world(false);
        w.net.alerts = Fakes.alerts("ok", Fakes.T0 - HOUR, "ETH");
        w.update();
        w.net.offline = true;
        w.clock.advance(30 * 60_000);
        w.update();
        Screen s = w.screen();
        Screen.RiskLine line = Screen.riskLine(w.store.loadAlerts(), w.clock.now(), Fakes.TAIPEI, Words.ZH);
        assertEquals(s.risk, line.shown);
        assertEquals(s.riskWarn, line.warn);
        assertEquals("急跌：ETH，預期波動變大，方向不明", s.riskLine.text);
        assertTrue(s.riskLine.line.old);
        assertTrue(s.riskLine.line.current());
        // 資料不完整那一句是固定用語，兩種語言都歸 Words 管
        w.clock.advance(3 * HOUR);
        assertEquals(Words.ZH.incomplete(), w.screen().riskLine.text);
        assertEquals(NO, Words.ZH.incomplete());
        assertEquals(Live.Code.INCOMPLETE, w.screen().riskLine.line.code);
        w.words = Words.EN;
        assertEquals(Words.EN.incomplete(), w.screen().riskLine.text);
    }

    @Test
    public void filesWithoutAUsableHourNumberAreRefused() throws Exception {
        JSONObject list = new JSONObject(Fakes.list(true, Fakes.T0, 6, EIGHT)), alerts = new JSONObject(Fakes.alerts("ok", Fakes.T0));
        assertTrue(Live.validAlerts(alerts));
        for (Object bad : new Object[] {"499566", 1.5, -1, JSONObject.NULL}) {
            assertFalse(String.valueOf(bad), Live.validList(new JSONObject(list.toString()).put("asof", bad)));
            assertFalse(String.valueOf(bad), Live.validAlerts(new JSONObject(alerts.toString()).put("asof", bad)));
        }
        JSONObject none = new JSONObject(alerts.toString());
        none.remove("asof");
        assertFalse(Live.validAlerts(none));
        // 這樣的檔案當成讀不到：沿用舊的那一行並標成舊的，不會把新舊比錯
        Fakes.World w = world(false);
        w.net.alerts = Fakes.alerts("ok", Fakes.T0 - HOUR, "ETH");
        w.update();
        w.net.alerts = new JSONObject(Fakes.alerts("ok", Fakes.T0 - HOUR)).put("asof", "later").toString();
        w.update();
        assertTrue(w.screen().risk, w.screen().risk.startsWith("急跌：ETH"));
        assertTrue(w.screen().riskLine.line.old);
    }

    @Test
    public void aCardWhosePartsAreNotWhatTheyShouldBeIsNotShown() throws Exception {
        JSONObject alerts = new JSONObject(Fakes.alerts("ok", Fakes.T0 - HOUR, "ETH"));
        JSONObject good = alerts.getJSONArray("cards").getJSONObject(0);
        assertEquals("ETH", Live.Card.parse(good).coin);
        assertNull(Live.Card.parse(null));
        assertNull(Live.Card.parse(new JSONObject(good.toString()).put("facts", new org.json.JSONArray("[1,2]"))));
        assertNull(Live.Card.parse(new JSONObject(good.toString()).put("steps", new org.json.JSONArray("[\"x\"]"))));
        assertNull(Live.Card.parse(new JSONObject(good.toString()).put("act", 5)));
        assertNull(Live.Card.parse(new JSONObject(good.toString()).put("dataTime", "soon")));
        assertNull(Live.Card.parse(new JSONObject(good.toString()).put("coin", "")));
    }

    @Test
    public void listsThatAreNotWhatTheWidgetExpectsAreRefused() throws Exception {
        JSONObject good = new JSONObject(Fakes.list(true, Fakes.T0, 6, EIGHT));
        assertTrue(Live.validList(good));
        assertFalse(Live.validList(new JSONObject(good.toString()).put("ready", "true")));
        assertFalse(Live.validList(new JSONObject(good.toString()).put("v", 1)));
        assertFalse(Live.validList(new JSONObject(good.toString()).put("dataTime", "yesterday")));
        JSONObject bad = new JSONObject(good.toString());
        bad.getJSONArray("rows").getJSONObject(0).put("place", 0);
        assertFalse(Live.validList(bad));
        bad = new JSONObject(good.toString());
        bad.getJSONArray("rows").getJSONObject(6).put("held", true);
        assertFalse(Live.validList(bad));
        bad = new JSONObject(good.toString());
        bad.getJSONArray("rows").getJSONObject(0).put("lev", -1);
        assertFalse(Live.validList(bad));
    }

    // ---- 明細 ----

    @Test
    public void onlyCardsWithEveryRequiredPartAreShown() throws Exception {
        Fakes.World w = world(false);
        w.net.alerts = Fakes.alerts("ok", Fakes.T0 - HOUR, "ETH");
        w.update();
        JSONObject saved = w.store.loadAlerts();
        List<Live.Card> cards = Live.cards(saved.getJSONObject("v"));
        assertEquals(1, cards.size());
        Live.Card c = cards.get(0);
        assertEquals("ETH", c.coin);
        assertTrue(c.risk);
        assertEquals("急跌", Words.ZH.cardKind(c.code));
        assertEquals("Sharp fall", Words.EN.cardKind("risk"));
        // 卡上每一部分都讀成有型別的欄位，畫面不再回頭讀檔案
        assertEquals("預期波動變大，方向不明；檢查保證金", c.act);
        assertEquals("急跌條件成立", c.facts.get(0).text);
        assertEquals("這代表什麼？", c.steps.get(0).q);
        assertEquals(Arrays.asList("急跌後也常反彈"), c.against);
        assertEquals("價格回到 24 小時前的水準", c.drop);
        assertEquals(Fakes.T0 - HOUR, c.dataTime);
        assertTrue(Live.line(saved, w.clock.now()).current());
        w.clock.advance(4 * HOUR);
        assertFalse(Live.line(saved, w.clock.now()).current());
        assertNull(Live.line(null, 0));
    }

    @Test
    public void whoIsOnWhichSideIsCountedFromTheFile() {
        Fakes.World w = world(true);
        w.update();
        assertEquals("測試中的名單 6 人：偏多 2・偏空 2・已對沖或空倉 1・方向不明 1", w.screen().consensus);
        w.words = Words.EN;
        assertEquals("List under test, 6 accounts: 2 long, 2 short, 1 hedged or flat, 1 unknown", w.screen().consensus);
    }

    @Test
    public void howHeTradesSaysHabitsAndNeverAScore() throws Exception {
        Fakes.World w = world(true);
        w.update();
        Board view = w.store.view().board;
        List<String> a = Notes.habits(view.detail(SIX[0]), "偏多", Fakes.TAIPEI, Words.ZH);
        assertEquals("槓桿：1.2 倍（只算 12 檔追蹤的幣）", a.get(0));
        assertEquals("方向：偏多（所有市場的多空和現貨相抵之後，12/26 09:10 讀）", a.get(1));
        assertEquals("換手：最近 14 天平均每天約淨值的 0.4 倍", a.get(2));
        assertEquals("持倉時間：中位數 5.0 小時（30 筆完整交易）", a.get(3));
        assertEquals("集中度：最大一筆（做多 BTC）佔所有倉位的 75%", a.get(4));
        List<String> b = Notes.habits(view.detail(SIX[1]), "淨空", Fakes.TAIPEI, Words.ZH);
        assertEquals("槓桿：3 倍以上（只算 12 檔追蹤的幣）", b.get(0));
        assertEquals("換手：還沒有足夠的紀錄", b.get(2));
        // 細節還沒讀到的人：不猜
        List<String> c = Notes.habits(view.detail(SIX[3]), "方向不明", Fakes.TAIPEI, Words.ZH);
        assertEquals("持倉時間：完整交易太少，不寫", c.get(3));
        assertEquals("集中度：沒有倉位，或還沒讀到", c.get(4));
        for (String line : a) assertFalse(line, line.contains("分") && !line.contains("分鐘"));
        assertEquals("Leverage: 1.2× (the 12 tracked coins only)", Notes.habits(view.detail(SIX[0]), "Long", Fakes.TAIPEI, Words.EN).get(0));
    }

    /** 2026-12-28 06:00 UTC 從 live-data 下載的真實檔案：小工具要讀得進去，每張卡都完整。 */
    @Test
    public void theRealHourlyFilesAreAccepted() throws Exception {
        JSONObject list = new JSONObject(resource("list.json")), alerts = new JSONObject(resource("alerts.json"));
        assertTrue(Live.validList(list));
        assertTrue(Live.validAlerts(alerts));
        assertEquals(alerts.getJSONArray("cards").length(), Live.cards(alerts).size());
        Fakes.World w = new Fakes.World();
        w.clock.advance(Screen.parseInstant("2026-12-28T06:30:00Z") - w.clock.now());
        w.net.list = list.toString();
        w.net.alerts = alerts.toString();
        w.update();
        assertEquals("急跌：STRK，預期波動變大，方向不明", w.screen().risk);
        // 還沒切換：照原本的排名
        assertEquals(2, w.screen().rows.size());
        // 同一份名單切換之後：6 人就是檔案裡名單內的 6 人，順序相同
        w.net.list = list.put("ready", true).toString();
        w.update();
        List<String> want = new ArrayList<>(), shown = new ArrayList<>();
        for (int i = 0; i < list.getJSONArray("rows").length(); i++) {
            JSONObject r = list.getJSONArray("rows").getJSONObject(i);
            if (r.getBoolean("held")) want.add(r.getString("a"));
        }
        Screen all = w.screen(Integer.MAX_VALUE);
        for (Screen.Row r : all.rows) if (r.sub.contains("名單內")) shown.add(r.address);
        assertEquals(10, all.rows.size());
        for (int i = 0; i < 10; i++) assertTrue(all.rows.get(i).sub.startsWith("#" + (i + 1) + " · "));
        assertEquals(6, want.size());
        // 每小時的工作填上每天的名次之後，明細頁會寫出來
        JSONObject info = list.getJSONArray("rows").getJSONObject(0).getJSONObject("info").put("ranks", new org.json.JSONArray("[4,2,1]"));
        assertTrue(Notes.record(info, Fakes.TAIPEI, Words.ZH).contains("最近 3 天的名次：4 → 2 → 1"));
        assertEquals(want, shown);
        for (String a : want) assertEquals(5, Notes.habits(w.store.view().board.detail(a), "x", Fakes.TAIPEI, Words.ZH).size());
    }

    private static String resource(String name) throws Exception {
        try (java.io.InputStream in = LiveTest.class.getResourceAsStream("/" + name)) {
            return new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
        }
    }

    /** 規格不准出現的字，兩種語言的用語都查。 */
    @Test
    public void noScreenWordCallsAnyoneTheBestOrTellsAnyoneToCopy() {
        Fakes.World w = world(true);
        w.update();
        StringBuilder all = new StringBuilder();
        Screen s = w.screen();
        all.append(s.risk).append(s.consensus).append(s.rankDate).append(s.rankRest);
        for (Screen.Row r : s.rows) all.append(r.sub).append(r.tag);
        for (String c : new String[] {"risk", "recovered", "trade-long", "conflict", "cut", "crowd-long", "crowd-shift", "research", "unchanged"}) {
            all.append(Words.ZH.cardKind(c)).append(Words.EN.cardKind(c));
        }
        for (String banned : new String[] {"最強", "高手", "建議跟單", "暫停加碼", "18.3"}) assertFalse(banned, all.toString().contains(banned));
    }
}
