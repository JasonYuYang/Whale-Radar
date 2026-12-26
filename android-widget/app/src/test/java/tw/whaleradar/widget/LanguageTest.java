package tw.whaleradar.widget;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.Locale;

/** 兩個語系：手機是中文用中文，其他用英文；數字和規則兩邊相同，只有用語和單位不同。 */
public class LanguageTest {
    @Test
    public void chinesePhonesGetChineseEverythingElseGetsEnglish() {
        assertSame(Words.ZH, Words.of(Locale.TRADITIONAL_CHINESE));
        assertSame(Words.ZH, Words.of(Locale.SIMPLIFIED_CHINESE));
        assertSame(Words.EN, Words.of(Locale.US));
        assertSame(Words.EN, Words.of(Locale.JAPAN));
        assertSame(Words.EN, Words.of(null));
    }

    @Test
    public void englishAmountsUseThreeSignificantDigits() {
        assertEquals("$1.57M", Words.EN.money(1_565_579.36));
        assertEquals("$16.9M", Words.EN.money(16_915_415.45));
        assertEquals("$169M", Words.EN.money(169_154_154));
        assertEquals("$1.69B", Words.EN.money(1_691_541_545));
        assertEquals("$960K", Words.EN.money(960_000));
        assertEquals("$12.3K", Words.EN.money(12_345));
        assertEquals("$1.00K", Words.EN.money(1_000));
        assertEquals("$999", Words.EN.money(999.4));
        assertEquals("$0", Words.EN.money(0));
        assertEquals("-$2.00M", Words.EN.money(-2_000_000));
        // 進位後要換單位，不可以出現 $1000K
        assertEquals("$1.00M", Words.EN.money(999_600));
        assertEquals("$999K", Words.EN.money(999_400));
        assertEquals("$1.00B", Words.EN.money(999_600_000));
        assertEquals("$10.0M", Words.EN.money(9_996_000));
    }

    @Test
    public void theSameDataReadsInEnglish() {
        Fakes.World w = new Fakes.World();
        w.words = Words.EN;
        w.net.positions.put(Fakes.A, Fakes.state(
                Fakes.position("HYPE", "-10", "16915415.45", "null"), Fakes.position("BTC", "1", "900000", "null")));
        w.net.positions.put(Fakes.B, Fakes.state());
        w.update();
        Screen s = w.screen();
        assertEquals("10:00", s.read);
        assertEquals("Dec 26 ranking", s.rankDate);
        assertEquals("27/30", s.rankRest);
        assertEquals("name1", s.rows.get(0).name);
        assertEquals("#1 · Score 90", s.rows.get(0).sub);
        assertEquals("$16.9M", s.rows.get(0).value);
        assertEquals("Short HYPE +1", s.rows.get(0).pill);
        assertEquals("None", s.rows.get(0).liq);
        assertEquals("No position", s.rows.get(1).value);
        assertEquals("", s.rows.get(1).pill);
        assertEquals("—", s.rows.get(1).liq);
    }

    @Test
    public void staleExpiredAndFailedReadInEnglish() {
        Fakes.World w = new Fakes.World();
        w.words = Words.EN;
        w.update();
        w.clock.advance(48 * 3_600_000L);
        w.net.offline = true;
        w.update();
        Screen s = w.screen();
        assertTrue(s.failed);
        assertEquals("Dec 26 10:00", s.read);
        assertEquals("Dec 26 ranking · expired", s.rankDate);
        assertTrue(s.rankDateRed);
        assertEquals("Stale Dec 26 10:00", s.rows.get(0).stale);
        assertEquals(Screen.Tone.OLD, s.rows.get(0).curveTone);
        assertEquals("Update failed", Words.EN.failed());
    }

    @Test
    public void anAccountThatWasNeverReadIsUnavailable() {
        Fakes.World w = new Fakes.World();
        w.words = Words.EN;
        w.net.positions.put(Fakes.A, "not json");
        w.update();
        assertEquals("Unavailable", w.screen().rows.get(0).value);
        assertEquals("", w.screen().rows.get(0).liq);
    }
}
