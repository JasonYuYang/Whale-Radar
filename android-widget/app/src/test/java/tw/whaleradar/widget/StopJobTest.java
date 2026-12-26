package tw.whaleradar.widget;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/** 第 2 點：被系統停掉的更新不再寫入；按鈕觸發的要重排；被停掉的不回報完成。 */
public class StopJobTest {
    private final Fakes.World w = new Fakes.World();
    private final CountDownLatch reading = new CountDownLatch(1), release = new CountDownLatch(1);
    private final AtomicInteger finished = new AtomicInteger();

    /** 開始一個工作，等它卡在第一個請求上，然後由系統停掉它，再放行讓執行緒跑完。 */
    private boolean startThenStop(boolean manual) throws Exception {
        w.net.hook = (type, user) -> {
            reading.countDown();
            try {
                release.await(10, TimeUnit.SECONDS);
            } catch (InterruptedException ignored) {
            }
        };
        JobRunner runner = new JobRunner(w.store, w.updater);
        Thread t = runner.start(7, manual, w.updater.announce(), finished::incrementAndGet);
        assertTrue(reading.await(10, TimeUnit.SECONDS));
        boolean reschedule = runner.stop(7);
        release.countDown();
        t.join(10_000);
        assertFalse(t.isAlive());
        return reschedule;
    }

    @Test
    public void aStoppedButtonUpdateIsRescheduledAndWritesNothing() throws Exception {
        assertTrue("按鈕觸發的要請系統重排", startThenStop(true));
        assertNull("被停掉的更新不可寫入", w.kv.get("state"));
        assertFalse("被停掉的不可回報完成", finished.get() > 0);
        assertTrue("等重排的期間仍是更新中", w.screen().busy);
    }

    @Test
    public void aStoppedPeriodicUpdateWaitsForTheNextOneAndWritesNothing() throws Exception {
        assertFalse("週期性的等下一次就好", startThenStop(false));
        assertNull("被停掉的更新不可寫入", w.kv.get("state"));
        assertFalse("被停掉的不可回報完成", finished.get() > 0);
        assertFalse("不會重排，所以不再顯示更新中", w.screen().busy);
    }

    @Test
    public void aJobThatIsNotStoppedReportsFinishedOnce() throws Exception {
        JobRunner runner = new JobRunner(w.store, w.updater);
        Thread t = runner.start(8, true, w.updater.announce(), finished::incrementAndGet);
        t.join(10_000);
        assertTrue(finished.get() == 1);
        assertFalse("已經跑完的工作沒有東西可停", runner.stop(8));
        assertFalse(w.screen().failed);
    }

    /** 系統在執行緒還沒真正開始前就喊停：之後不可領序號、不可重新登記「更新中」。 */
    @Test
    public void aPeriodicJobStoppedBeforeItsThreadGotGoingLeavesNothingBehind() throws Exception {
        JobRunner runner = new JobRunner(w.store, w.updater);
        for (int i = 0; i < 300; i++) {
            String before = String.valueOf(w.kv.get("state"));
            Thread t = runner.start(100 + i, false, w.updater.announce(), finished::incrementAndGet);
            boolean stoppedInTime = !runner.stop(100 + i) && finished.get() == 0;
            t.join(10_000);
            if (finished.get() > 0) { // 這一輪執行緒搶先跑完了，不算
                finished.set(0);
                continue;
            }
            assertTrue(stoppedInTime);
            assertEquals("被停掉的更新不可寫入", before, String.valueOf(w.kv.get("state")));
            assertFalse("被停掉的週期性更新不可留下更新中（第 " + i + " 輪）", w.store.busy());
        }
    }
}
