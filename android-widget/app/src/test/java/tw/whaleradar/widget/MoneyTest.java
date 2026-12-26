package tw.whaleradar.widget;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

/** 第 9 點：金額用中文單位，和網頁版 src/core.js 的 money() 一致。 */
public class MoneyTest {
    @Test
    public void matchesTheWebApp() {
        assertEquals("$1.23億", Screen.money(123_000_000));
        assertEquals("$1.00億", Screen.money(100_000_000));
        assertEquals("$169.15億", Screen.money(16_915_415_451.54));
        assertEquals("$156萬", Screen.money(1_560_000));
        assertEquals("$157萬", Screen.money(1_565_579.36));
        assertEquals("$1萬", Screen.money(10_000));
        assertEquals("$9999", Screen.money(9_999));
        assertEquals("$1000", Screen.money(999.6));
        assertEquals("$0", Screen.money(0));
        // 網頁版在 1 億前會顯示 $10000萬；兩邊要一樣
        assertEquals("$10000萬", Screen.money(99_995_000));
        assertEquals("-$2萬", Screen.money(-20_000));
    }

    /** JS 的 toFixed(2) 看的是浮點數真正的值：1.005 其實略小於 1.005，所以是 1.00。 */
    @Test
    public void roundsTiesLikeTheWebApp() {
        assertEquals("$1.00億", Screen.money(100_500_000));
        assertEquals("$1.01億", Screen.money(101_500_000));
        assertEquals("-$1.00億", Screen.money(-100_500_000));
        assertEquals("$1.13億", Screen.money(112_500_000));
    }

    @Test
    public void theRowUsesIt() {
        Fakes.World w = new Fakes.World();
        w.net.positions.put(Fakes.A, Fakes.state(
                Fakes.position("HYPE", "-10", "16915415.45", "null"), Fakes.position("BTC", "1", "90000", "null")));
        w.update();
        assertEquals("做空 HYPE $1692萬 +1", w.screen().rows.get(0).pos);
    }
}
