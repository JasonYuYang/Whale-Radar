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
}
