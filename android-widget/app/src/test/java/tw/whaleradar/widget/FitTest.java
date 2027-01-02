package tw.whaleradar.widget;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** 7 天曲線要優先留著：字變長時先縮字、再改成「+N」，不能整排拿掉。 */
public class FitTest {
    /** 18 是不會跟著字縮的留白。 */
    private static Fit.Width text(float words, float brief) { return (k, b) -> 18 + k * (b ? brief : words); }

    @Test
    public void keepsTheCurveWhenTheWordsAreOnlyALittleTooWide() {
        // 360dp 的手機：room 320，字要縮到 0.93；以前在這裡整排曲線不見
        Fit f = Fit.of(1, 0.7f, 320, text(275, 255));
        assertTrue(f.chart >= Fit.CHART_MIN);
        assertFalse(f.brief);
        assertTrue(f.scale >= 0.9f && f.scale < 1);
    }

    @Test
    public void shortensTheWordsBeforeGivingUpTheCurve() {
        Fit f = Fit.of(1, 0.7f, 300, text(275, 245));
        assertTrue(f.brief);
        assertTrue(f.chart >= Fit.CHART_MIN);
    }

    @Test
    public void aCurveIsNeverLostWhereTheShortWordsFit() {
        for (float room = 200; room <= 420; room++) {
            Fit f = Fit.of(1, 0.7f, room, text(275, 250));
            boolean possible = 18 + 0.7f * 250 <= room - Fit.CHART_MARGIN - Fit.CHART_MIN;
            assertEquals("room " + room, possible, f.chart >= Fit.CHART_MIN);
            float used = 18 + f.scale * (f.brief ? 250 : 275) + (f.chart > 0 ? f.chart + Fit.CHART_MARGIN : 0);
            assertTrue("room " + room, used <= room + 0.01f);
        }
    }

    @Test
    public void fullSizeWhenThereIsRoom() {
        Fit f = Fit.of(1, 0.7f, 420, text(275, 250));
        assertEquals(1, f.scale, 0);
        assertEquals(Fit.CHART_W, f.chart, 0);
        assertFalse(f.brief);
    }

    @Test
    public void theShortFormIsPlusN() {
        Fakes.World w = new Fakes.World();
        w.net.positions.put(Fakes.A, Fakes.state(
                Fakes.position("HYPE", "-10", "16915415.45", "null"), Fakes.position("BTC", "1", "90000", "null")));
        w.update();
        assertEquals("做空 HYPE 另 1 個", w.screen().rows.get(0).pill);
        assertEquals("做空 HYPE +1", w.screen().rows.get(0).briefPill);
    }
}
