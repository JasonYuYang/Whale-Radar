package tw.whaleradar.widget;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

/** 第 9 點：金額用中文單位，和網頁版 src/core.js 的 money() 一致。 */
public class MoneyTest {
    @Test
    public void matchesTheWebApp() {
        assertEquals("$1.23億", Words.ZH.money(123_000_000));
        assertEquals("$1.00億", Words.ZH.money(100_000_000));
        assertEquals("$169.15億", Words.ZH.money(16_915_415_451.54));
        assertEquals("$156萬", Words.ZH.money(1_560_000));
        assertEquals("$157萬", Words.ZH.money(1_565_579.36));
        assertEquals("$1萬", Words.ZH.money(10_000));
        assertEquals("$9999", Words.ZH.money(9_999));
        assertEquals("$1000", Words.ZH.money(999.6));
        assertEquals("$0", Words.ZH.money(0));
        // 網頁版在 1 億前會顯示 $10000萬；兩邊要一樣
        assertEquals("$10000萬", Words.ZH.money(99_995_000));
        assertEquals("-$2萬", Words.ZH.money(-20_000));
    }

    /** JS 的 toFixed(2) 看的是浮點數真正的值：1.005 其實略小於 1.005，所以是 1.00。 */
    @Test
    public void roundsTiesLikeTheWebApp() {
        assertEquals("$1.00億", Words.ZH.money(100_500_000));
        assertEquals("$1.01億", Words.ZH.money(101_500_000));
        assertEquals("-$1.00億", Words.ZH.money(-100_500_000));
        assertEquals("$1.13億", Words.ZH.money(112_500_000));
    }

    @Test
    public void theRowUsesIt() {
        Fakes.World w = new Fakes.World();
        w.net.positions.put(Fakes.A, Fakes.state(
                Fakes.position("HYPE", "-10", "16915415.45", "null"), Fakes.position("BTC", "1", "90000", "null")));
        w.update();
        assertEquals("$1692萬", w.screen().rows.get(0).value);
        assertEquals("做空 HYPE 另 1 個", w.screen().rows.get(0).pill);
    }
}
