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
}
