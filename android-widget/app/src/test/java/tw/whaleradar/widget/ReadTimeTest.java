package tw.whaleradar.widget;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** 第 1 點：資料的時間是送出請求之前的時間；單次請求超過 60 秒就當作讀不到。 */
public class ReadTimeTest {
    @Test
    public void dataIsStampedWithTheTimeBeforeTheRequest() throws Exception {
        Fakes.World w = new Fakes.World();
        w.net.ranking = Fakes.ranking(Fakes.A);
        // 倉位的請求送出後、回應讀完前過了 30 秒（例如手機短暫休眠）
        w.net.hook = (type, user) -> {
            if (type.equals("clearinghouseState")) w.clock.advance(30_000);
        };
        w.update();

        Screen s = w.screen();
        assertFalse(s.failed);
        long posAt = w.store.load().getJSONObject("addr").getJSONObject(Fakes.A).getLong("posAt");
        assertEquals("posAt 應該是送出請求之前的時間，不是讀完的時間", Fakes.T0, posAt);
        assertEquals(Fakes.T0, w.store.load().getLong("readAt"));
        assertEquals("10:00 讀到", s.read);
    }

    @Test
    public void aRequestThatTookOverSixtySecondsIsUnreadable() {
        Fakes.World w = new Fakes.World();
        w.net.ranking = Fakes.ranking(Fakes.A);
        w.net.hook = (type, user) -> {
            if (!type.equals("ranking")) w.clock.advance(61_000);
        };
        w.update();

        Screen s = w.screen();
        assertTrue("全部讀取都超過 60 秒，應該是更新失敗", s.failed);
        assertEquals("讀不到", s.rows.get(0).pos);
        assertNull(s.rows.get(0).curve);
        assertEquals("尚未讀到", s.read);
    }

    @Test
    public void aRequestThatTookExactlySixtySecondsIsKept() {
        Fakes.World w = new Fakes.World();
        w.net.ranking = Fakes.ranking(Fakes.A);
        w.net.hook = (type, user) -> {
            if (type.equals("clearinghouseState")) w.clock.advance(60_000);
        };
        w.update();
        assertFalse(w.screen().failed);
    }

    @Test
    public void theLimitIsMeasuredInElapsedTimeNotWallClock() {
        Fakes.World w = new Fakes.World();
        w.net.ranking = Fakes.ranking(Fakes.A);
        // 讀取途中牆上時鐘被往前調 2 小時，但實際只過了一瞬間：資料仍然可用
        w.net.hook = (type, user) -> {
            if (type.equals("clearinghouseState")) w.clock.jumpWallClock(2 * 3_600_000L);
        };
        w.update();
        assertFalse(w.screen().failed);
        assertEquals("做多 BTC $20萬", w.screen().rows.get(0).pos);
    }

    @Test
    public void aRankingRequestThatTookOverSixtySecondsIsDiscarded() {
        Fakes.World w = new Fakes.World();
        w.update(); // 先存一份排名（name1、name2）
        w.net.ranking = Fakes.ranking(Fakes.B);
        w.net.hook = (type, user) -> {
            if (type.equals("ranking")) w.clock.advance(61_000);
        };
        w.update();
        Screen s = w.screen();
        assertEquals("排名檔讀太久要丟掉，沿用已存的名單", 2, s.rows.size());
        assertFalse("倉位照樣讀到，不算失敗", s.failed);
    }
}
