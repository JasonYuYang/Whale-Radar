package tw.whaleradar.widget;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;

import org.json.JSONObject;
import org.junit.Test;

/** 已驗證過、這次不該動到的規則：排名順序、離強平算法、5% 小倉位、紅綠灰。 */
public class VerifiedRulesTest {
    @Test
    public void liquidationDistanceIsTheMinimumAmongPositionsOfAtLeastFivePercent() throws Exception {
        JSONObject s = Api.summarize(new JSONObject(Fakes.state(
                Fakes.position("BTC", "2", "200000", "\"80000\""), // 現價 100000，離 20%
                Fakes.position("ETH", "-10", "10000", "\"1300\""), // 剛好 5%，現價 1000，離 30%
                Fakes.position("SOL", "1", "9999", "\"9998\"")))); // 不到 5%，不算
        assertEquals(3, s.getInt("n"));
        assertEquals("BTC", s.getString("coin"));
        assertEquals("L", s.getString("side"));
        assertEquals(20.0, s.getDouble("liq"), 1e-9);
    }

    @Test
    public void exactlyTenPercentIsNotRed() {
        Fakes.World w = new Fakes.World();
        w.net.positions.put(Fakes.A, Fakes.state(Fakes.position("BTC", "-0.7", "168", "\"264\"")));
        w.net.positions.put(Fakes.B, Fakes.state(Fakes.position("BTC", "1", "100", "\"90.04\"")));
        w.update();
        Screen s = w.screen();
        assertEquals("10.0%", s.rows.get(0).liq);
        assertEquals(Screen.Tone.SUB, s.rows.get(0).liqTone);
        assertEquals("9.9%", s.rows.get(1).liq);
        assertEquals(Screen.Tone.DOWN, s.rows.get(1).liqTone);
        assertEquals(Screen.Tone.DOWN, s.rows.get(0).pillTone);
        assertEquals(Screen.Tone.UP, s.rows.get(1).pillTone);
    }

    @Test
    public void rowsFollowTheFileOrderAndStaleDataIsMarked() {
        Fakes.World w = new Fakes.World();
        w.net.ranking = Fakes.ranking(Fakes.B, Fakes.A);
        w.update();
        w.clock.advance(24 * 3_600_000L);
        w.net.offline = true;
        w.update();
        Screen s = w.screen();
        assertEquals("name1", s.rows.get(0).name);
        assertEquals("#1 · 90 分", s.rows.get(0).sub);
        assertEquals("舊 12/26 10:00", s.rows.get(0).stale);
        assertEquals(Screen.Tone.OLD, s.rows.get(0).curveTone);
        assertEquals("12/26 10:00 讀到", s.read);
        assertFalse(s.busy);
    }
}
