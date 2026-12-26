package tw.whaleradar.widget;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * 背景受限制時按 ↻：不排工作，直接讀，有時間上限。
 * 回來的時候畫面上不可以還留著「更新中」。
 */
public class RestrictedTest {
    @Test
    public void readsDirectlyAndShowsTheNewData() {
        Fakes.World w = new Fakes.World();
        w.update();
        w.clock.advance(120_000);
        assertTrue(w.updater.runWithin(5_000));
        Screen s = w.screen();
        assertFalse(s.busy);
        assertFalse(s.failed);
        assertEquals("10:02 讀到", s.read);
        assertEquals("", s.rows.get(0).stale);
    }

    @Test
    public void givesUpAtTheLimitAndShowsFailedWithTheOldData() throws Exception {
        Fakes.World w = new Fakes.World();
        w.update();
        w.clock.advance(120_000);
        CountDownLatch release = new CountDownLatch(1), left = new CountDownLatch(1);
        w.net.hook = (type, user) -> {
            try {
                release.await(10, TimeUnit.SECONDS);
            } catch (InterruptedException ignored) {
            }
            if (type.equals("ranking")) left.countDown();
        };
        assertFalse(w.updater.runWithin(150));
        // 一回來就要成立，不靠之後的逾時
        assertFalse(w.store.busy());
        Screen s = w.screen();
        assertFalse(s.busy);
        assertTrue(s.failed);
        assertEquals("10:00 讀到", s.read);
        assertEquals("$20萬", s.rows.get(0).value);

        // 之後才回來的結果不可以寫入，也不可以把「更新中」放回去
        String before = w.kv.get("state");
        release.countDown();
        assertTrue(left.await(5, TimeUnit.SECONDS));
        Thread.sleep(400);
        assertEquals(before, w.kv.get("state"));
        assertFalse(w.store.busy());
        assertEquals("10:00 讀到", w.screen().read);
    }

    @Test
    public void givingUpDoesNotCallItFailedWhenAnotherUpdateGotThrough() throws Exception {
        Fakes.World w = new Fakes.World();
        w.update();
        w.clock.advance(120_000);
        long busyId = w.store.announce(2_000);
        // 另一次更新在這期間成功寫入
        w.update();
        w.store.abandon(busyId);
        Screen s = w.screen();
        assertFalse(s.busy);
        assertFalse(s.failed);
        assertEquals("10:02 讀到", s.read);
    }
}
