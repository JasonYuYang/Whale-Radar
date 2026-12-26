package tw.whaleradar.widget;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import org.json.JSONException;
import org.json.JSONObject;
import org.junit.Test;

/** 第 5 點：格式異常要顯示成讀不到。 */
public class MalformedDataTest {
    private static JSONObject summarize(String liq) throws JSONException {
        return Api.summarize(new JSONObject(Fakes.state(Fakes.position("BTC", "2", "200000", liq))));
    }

    private static void assertUnreadable(String what, String liq) {
        try {
            summarize(liq);
            fail("liquidationPx " + what + " 應該讓整個帳戶讀不到");
        } catch (JSONException expected) {
        }
    }

    @Test
    public void onlyAnExplicitJsonNullMeansNoLiquidationPrice() throws Exception {
        JSONObject none = summarize("null");
        assertEquals(1, none.getInt("n"));
        assertFalse("明確的 null 才是「無」", none.has("liq"));
        assertEquals(20.0, summarize("\"80000\"").getDouble("liq"), 1e-9);
    }

    @Test
    public void aMissingOrMalformedLiquidationPriceMakesTheAccountUnreadable() {
        assertUnreadable("缺欄位", null);
        assertUnreadable("空字串", "\"\"");
        assertUnreadable("abc", "\"abc\"");
        assertUnreadable("NaN", "\"NaN\"");
        assertUnreadable("物件", "{}");
    }

    @Test
    public void aMalformedLiquidationPriceShowsTheRowAsUnreadable() {
        Fakes.World w = new Fakes.World();
        w.net.positions.put(Fakes.A, Fakes.state(Fakes.position("BTC", "2", "200000", "\"abc\"")));
        w.update();
        Screen s = w.screen();
        assertEquals("讀不到", s.rows.get(0).value);
        assertEquals("", s.rows.get(0).liq);
        assertEquals("$20萬", s.rows.get(1).value);
        assertEquals("做多 BTC", s.rows.get(1).pill);
    }

    @Test
    public void aBoardEntryWithoutAnAddressShowsUnreadable() {
        Fakes.World w = new Fakes.World();
        w.net.ranking = Fakes.ranking(null, Fakes.B);
        w.update();
        Screen s = w.screen();
        assertEquals(2, s.rows.size());
        assertEquals("name1", s.rows.get(0).name);
        assertEquals("#1 · 90 分", s.rows.get(0).sub);
        assertEquals("讀不到", s.rows.get(0).value);
        assertEquals("$20萬", s.rows.get(1).value);
        assertEquals("做多 BTC", s.rows.get(1).pill);
        assertFalse("還有一個地址讀到了", s.failed);
    }

    @Test
    public void whenEveryBoardEntryLacksAnAddressTheUpdateFailed() {
        Fakes.World w = new Fakes.World();
        w.net.ranking = Fakes.ranking(null, null);
        w.update();
        Screen s = w.screen();
        assertTrue("全部都缺 address，頂部要顯示更新失敗", s.failed);
        assertEquals("讀不到", s.rows.get(0).value);
        assertEquals("讀不到", s.rows.get(1).value);
    }
}
