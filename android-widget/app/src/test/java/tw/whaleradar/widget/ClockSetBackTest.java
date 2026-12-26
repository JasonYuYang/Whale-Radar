package tw.whaleradar.widget;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** 第 7 點：「5 分鐘內不重複更新」在時鐘往回調時不可變成不更新。 */
public class ClockSetBackTest {
    private static final long MIN = 60_000;

    @Test
    public void aRecentUpdateIsNotRepeated() {
        assertFalse(Updater.due(Fakes.T0 + 4 * MIN, Fakes.T0));
    }

    @Test
    public void anOldUpdateIsRepeated() {
        assertTrue(Updater.due(Fakes.T0 + 6 * MIN, Fakes.T0));
    }

    @Test
    public void aClockSetBackUpdatesImmediately() {
        assertTrue("上次開始的時間在未來（時鐘被往回調），要立刻更新", Updater.due(Fakes.T0 - 60 * MIN, Fakes.T0));
    }

    /** 時鐘被改時要重新讀一次，不是只重畫：往回調之後原本的排程不會跑。 */
    @Test
    public void aClockChangeStartsAnUpdate() {
        assertTrue(Updater.startsUpdate("android.intent.action.TIME_SET"));
        assertTrue(Updater.startsUpdate("tw.whaleradar.widget.REFRESH"));
        assertFalse(Updater.startsUpdate("android.intent.action.TIMEZONE_CHANGED"));
        assertFalse(Updater.startsUpdate("android.intent.action.DATE_CHANGED"));
        assertFalse(Updater.startsUpdate("tw.whaleradar.widget.BUSY_TIMEOUT"));
        assertFalse(Updater.startsUpdate(null));
    }
}
