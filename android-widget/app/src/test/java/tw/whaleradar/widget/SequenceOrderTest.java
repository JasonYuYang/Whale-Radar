package tw.whaleradar.widget;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** 第 4 點：序號在真正開始讀取時才領，不是按下 ↻ 時。 */
public class SequenceOrderTest {
    @Test
    public void aButtonUpdateThatReadsLaterBeatsAnUpdateThatStartedReadingEarlier() {
        Fakes.World w = new Fakes.World();
        long button = w.updater.announce(); // 按下 ↻，工作還沒開始

        // 另一次更新先開始讀，而且全部失敗
        w.net.offline = true;
        w.update();
        assertTrue(w.screen().failed);

        // 按鈕的工作這時才開始讀，全部成功
        w.net.offline = false;
        w.clock.advance(5_000);
        w.updater.run(button, new Store.Run());

        Screen s = w.screen();
        assertFalse("最後開始讀的那次全部成功，不該顯示更新失敗", s.failed);
        assertEquals("", s.rows.get(0).stale);
        assertEquals(Screen.Tone.UP, s.rows.get(0).curveTone);
        assertEquals("10:00 讀到", s.read);
    }

    @Test
    public void anUpdateThatStartedReadingEarlierCannotOverwriteALaterOne() throws Exception {
        Fakes.World w = new Fakes.World();
        w.net.ranking = Fakes.ranking(Fakes.A);
        // 先開始讀的那次，在讀倉位時被卡住；期間另一次更新開始並完成
        boolean[] nested = {false};
        w.net.hook = (type, user) -> {
            if (type.equals("clearinghouseState") && !nested[0]) {
                nested[0] = true;
                w.net.positions.put(Fakes.A, Fakes.state(Fakes.position("ETH", "-3", "90000", "null")));
                w.clock.advance(1_000);
                w.update(); // 較晚開始，讀到 ETH
                throw new java.io.IOException("the earlier one fails after the later one finished");
            }
        };
        w.net.positions.put(Fakes.A, Fakes.state(Fakes.position("BTC", "2", "200000", "\"80000\"")));
        w.update();

        Screen s = w.screen();
        assertEquals("$9萬", s.rows.get(0).value);
        assertEquals("做空 ETH", s.rows.get(0).pill);
        assertEquals("較晚開始的那次成功了，不該被較早的失敗蓋掉", "", s.rows.get(0).stale);
        assertFalse(s.failed);
    }
}
