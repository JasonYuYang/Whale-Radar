package tw.whaleradar.widget;

import static org.junit.Assert.assertEquals;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import java.util.Arrays;

/**
 * 整次更新也有上限：同一次更新裡，比最後一筆早超過 60 秒讀到的行（例如中途休眠），
 * 寫入時要標「舊」，曲線用灰色。
 */
public class SpreadTest {
    private static Store.Res read(Fakes.World w, String addr) throws Exception {
        Store.Res r = new Store.Res(addr);
        Api.Timed<JSONObject> p = Api.timed(w.clock, () -> Api.positions(w.net, addr));
        r.pos = p.value;
        r.posAt = p.at;
        r.posStarted = p.started;
        Api.Timed<JSONArray> c = Api.timed(w.clock, () -> Api.weekPnl(w.net, addr));
        r.curve = c.value;
        r.curveAt = c.at;
        r.curveStarted = c.started;
        return r;
    }

    private static Screen commit(Fakes.World w, Store.Res a, Store.Res b) {
        w.store.commit(new Store.Run(), w.store.nextSeq(), null, null, Arrays.asList(a, b), Math.max(a.posAt, b.posAt));
        return w.screen();
    }

    @Test
    public void aRowReadMoreThanSixtySecondsBeforeTheLastOneIsStale() throws Exception {
        Fakes.World w = new Fakes.World();
        w.update();
        Store.Res a = read(w, Fakes.A);
        w.clock.advance(61_000); // 中途休眠
        Store.Res b = read(w, Fakes.B);
        Screen s = commit(w, a, b);
        assertEquals("10:01 讀到", s.read);
        assertEquals("舊 12/26 10:00", s.rows.get(0).stale);
        assertEquals(Screen.Tone.OLD, s.rows.get(0).curveTone);
        assertEquals("$20萬", s.rows.get(0).value);
        assertEquals("", s.rows.get(1).stale);
        assertEquals(Screen.Tone.UP, s.rows.get(1).curveTone);
    }

    @Test
    public void rowsReadWithinSixtySecondsAreAllFresh() throws Exception {
        Fakes.World w = new Fakes.World();
        w.update();
        Store.Res a = read(w, Fakes.A);
        w.clock.advance(60_000);
        Store.Res b = read(w, Fakes.B);
        Screen s = commit(w, a, b);
        assertEquals("", s.rows.get(0).stale);
        assertEquals(Screen.Tone.UP, s.rows.get(0).curveTone);
        assertEquals("", s.rows.get(1).stale);
    }

    /** 量的是實際經過的時間；只有時鐘被改（例如對時）不算。 */
    @Test
    public void aClockChangeAloneDoesNotMakeARowStale() throws Exception {
        Fakes.World w = new Fakes.World();
        w.update();
        Store.Res a = read(w, Fakes.A);
        w.clock.jumpWallClock(3_600_000);
        Store.Res b = read(w, Fakes.B);
        Screen s = commit(w, a, b);
        assertEquals("", s.rows.get(0).stale);
        assertEquals("", s.rows.get(1).stale);
    }

    /** 只有曲線隔太久：倉位不標舊，曲線變灰。 */
    @Test
    public void curvesAreJudgedAgainstTheLastCurve() throws Exception {
        Fakes.World w = new Fakes.World();
        w.update();
        Store.Res a = read(w, Fakes.A), b = read(w, Fakes.B);
        b.curveStarted += 61_000;
        Screen s = commit(w, a, b);
        assertEquals("", s.rows.get(0).stale);
        assertEquals(Screen.Tone.OLD, s.rows.get(0).curveTone);
        assertEquals(Screen.Tone.UP, s.rows.get(1).curveTone);
    }
}
