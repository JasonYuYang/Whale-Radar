package tw.whaleradar.widget;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** 第 3 點：「更新中」最多 60 秒，逾時改成「更新失敗」，舊資料和讀取時間不動；行程被關掉也一樣。 */
public class BusyTimeoutTest {
    private final Fakes.World w = new Fakes.World();

    private void goodUpdateThenPressRefreshWithoutTheJobEverRunning() {
        w.update(); // 10:00 讀到
        w.clock.advance(10 * 60_000);
        w.updater.announce(); // 10:10 按下 ↻，但工作一直沒被系統執行
    }

    @Test
    public void busyShowsWhileWaitingThenTurnsIntoFailureAfterSixtySeconds() {
        goodUpdateThenPressRefreshWithoutTheJobEverRunning();
        w.clock.advance(59_000);
        Screen waiting = w.screen();
        assertTrue(waiting.busy);
        assertFalse(waiting.failed);

        w.clock.advance(2_000);
        assertTrue("逾時要回報需要重畫", w.store.expire());
        Screen after = w.screen();
        assertFalse("超過 60 秒不可再顯示更新中", after.busy);
        assertTrue("逾時要顯示更新失敗", after.failed);
        assertEquals("原本的讀取時間要保留", "10:00 讀到", after.read);
        assertEquals("舊資料要保留", "做多 BTC $20萬", after.rows.get(0).pos);
    }

    @Test
    public void stillHoldsAfterTheProcessIsKilled() {
        goodUpdateThenPressRefreshWithoutTheJobEverRunning();
        w.clock.advance(5_000);
        w.restartProcess();
        assertTrue("行程重啟後，60 秒內仍是更新中", w.screen().busy);

        w.clock.advance(56_000);
        w.restartProcess();
        Screen after = w.screen();
        assertFalse(after.busy);
        assertTrue(after.failed);
        assertEquals("10:00 讀到", after.read);
    }

    @Test
    public void aLaterSuccessfulUpdateIsNotMarkedFailedByAnOlderTimeout() {
        goodUpdateThenPressRefreshWithoutTheJobEverRunning();
        w.clock.advance(20_000);
        w.update(); // 另一次更新成功了
        w.clock.advance(45_000); // 先前那次按鈕逾時
        Screen after = w.screen();
        assertFalse(after.busy);
        assertFalse("期間已有更新成功，不算失敗", after.failed);
    }

    @Test
    public void aRebootEndsBusyEvenWhenTheNewUptimeLooksLikeTheOldOne() {
        w.update();
        w.updater.announce(); // 開機後 30 秒按下，到期時間是開機後 90 秒
        w.clock.advance(20_000);
        assertTrue(w.screen().busy);
        w.clock.reboot();
        w.restartProcess();
        w.clock.advance(40_000); // 新的一次開機後 40 秒：比舊的到期時間早，但那是上一次開機的事
        Screen after = w.screen();
        assertFalse("重開機後不可再顯示上一次開機的更新中", after.busy);
        assertTrue(after.failed);
        assertEquals("10:00 讀到", after.read);
    }
}
