package tw.whaleradar.widget;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import java.time.Instant;

/** 30 天個人追蹤。 */
public class FollowTest {
    private static final long HOUR = 3_600_000L, START = Instant.parse("2027-01-01T14:00:00Z").toEpochMilli();
    private static final int FULL = 720;

    /** hours 小時之後的檔案；rets 是每個人的報酬，一般是 1%。 */
    private static JSONObject file(int hours, double... rets) throws Exception {
        JSONArray rows = new JSONArray();
        for (int i = 0; i < 10; i++) {
            rows.put(new JSONObject().put("a", "0x" + String.valueOf(i).repeat(40)).put("name", "P" + i).put("place", i + 1)
                    .put("ret", i < rets.length ? rets[i] : -0.05).put("fall", -0.08).put("unread", 0).put("rank", 3).put("curve", new JSONArray()));
        }
        return new JSONObject().put("v", 1).put("days", 30).put("hours", hours).put("start", Instant.ofEpochMilli(START).toString())
                .put("end", Instant.ofEpochMilli(START + FULL * HOUR).toString()).put("dataTime", Instant.ofEpochMilli(START + (hours + 1) * HOUR).toString())
                .put("others", new JSONObject().put("p25", -0.03).put("p50", 0.01).put("p75", 0.05)).put("btc", 0.02).put("pool", 65).put("above", 5).put("rows", rows);
    }

    private static JSONObject waiting() throws Exception {
        return file(0).put("dataTime", Instant.ofEpochMilli(START - 5 * HOUR).toString()).put("rows", JSONObject.NULL);
    }

    /** 線上真的檔案（2026-12-31 21:00 UTC），時間沒有秒數。 */
    @Test
    public void theRealFileBeforeTheStartIsRead() throws Exception {
        Follow f = Follow.parse(new JSONObject("{\"v\":1,\"rule\":\"rule-1\",\"start\":\"2027-01-01T14:00Z\",\"end\":\"2027-01-31T14:00Z\",\"days\":30,"
                + "\"dataTime\":\"2026-12-31T21:00Z\",\"simulated\":\"模擬績效，不是實際交易\",\"hours\":0,\"rows\":null}"));
        assertEquals("1/1 22:00 選出 10 人，之後 30 天不換", f.status(f.dataTime, Fakes.TAIPEI, Words.ZH));
    }

    private static String all(Follow f, long now, Words w) {
        StringBuilder b = new StringBuilder(f.status(now, Fakes.TAIPEI, w)).append(f.data(now, true, true, Fakes.TAIPEI, w)).append(f.summary(w));
        for (Follow.Person p : f.people) b.append(f.about(p, null, Fakes.TAIPEI, w)).append(f.result(p, w));
        return b.toString();
    }

    @Test
    public void untilThe30DaysAreOverNoGainOrLossIsShown() throws Exception {
        for (int hours : new int[]{0, 1, 24, 400, FULL - 1}) {
            Follow f = Follow.parse(file(hours, 0.5, 0.4, 0.3));
            for (Words w : new Words[]{Words.ZH, Words.EN}) {
                assertTrue(f.summary(w).isEmpty());
                for (Follow.Person p : f.people) assertNull(f.result(p, w));
                assertFalse(all(f, START, w), all(f, START, w).contains("%"));
            }
        }
        assertEquals("第 1 天，共 30 天", Follow.parse(file(23)).status(START, Fakes.TAIPEI, Words.ZH));
        assertEquals("第 2 天，共 30 天", Follow.parse(file(24)).status(START, Fakes.TAIPEI, Words.ZH));
        assertEquals("第 30 天，共 30 天", Follow.parse(file(FULL - 1)).status(START, Fakes.TAIPEI, Words.ZH));
    }

    @Test
    public void beforeTheStartItSaysWhenAndShowsNobody() throws Exception {
        Follow f = Follow.parse(waiting());
        assertTrue(f.people.isEmpty());
        assertEquals("1/1 22:00 選出 10 人，之後 30 天不換", f.status(START - HOUR, Fakes.TAIPEI, Words.ZH));
        assertEquals("等 1/1 22:00 的資料，讀到就選出 10 人", f.status(START + HOUR / 2, Fakes.TAIPEI, Words.ZH));
        assertTrue(f.summary(Words.ZH).isEmpty());
    }

    @Test
    public void theResultComesWithWhatLuckAloneGives() throws Exception {
        Follow f = Follow.parse(file(FULL, 0.12, 0.03, 0.02, 0.02, 0.02, 0.01));
        assertEquals("30 天追完了", f.status(START, Fakes.TAIPEI, Words.ZH));
        assertEquals("1/1 22:00 到 1/31 22:00", f.data(START + 9000 * HOUR, false, null, Fakes.TAIPEI, Words.ZH));
        // 和中位數一樣不算比較好
        assertEquals("10 人裡有 5 人比一般好", f.summary(Words.ZH).get(0));
        assertEquals("隨便挑 10 人，通常也有 3 到 7 人。這次看不出和運氣的差別。", f.summary(Words.ZH).get(1));
        assertEquals("+12.0%，比一般好 · 途中最多跌 -8.0%", f.result(f.people.get(0), Words.ZH));
        assertEquals("+1.0%，沒有比一般好 · 途中最多跌 -8.0%", f.result(f.people.get(5), Words.ZH));
        assertTrue(f.summary(Words.ZH).get(2).contains("+1.0%"));
        for (int n : new int[]{2, 3, 7, 8}) {
            double[] r = new double[n];
            java.util.Arrays.fill(r, 0.2);
            assertEquals(n >= 3 && n <= 7, Follow.parse(file(FULL, r)).summary(Words.ZH).get(1).contains("看不出"));
        }
        assertEquals("5 of 10 did better than typical", f.summary(Words.EN).get(0));
    }

    /** 讀不到的小時在檔案裡當作沒有倉位，會顯得沒有虧錢：太多就不給結果，也不算進人數。 */
    @Test
    public void someoneMostlyUnreadGetsNoResult() throws Exception {
        JSONObject x = file(FULL, 0.2, 0.2, 0.2);
        x.getJSONArray("rows").getJSONObject(0).put("unread", Follow.MAX_UNREAD + 1);
        x.getJSONArray("rows").getJSONObject(1).put("unread", Follow.MAX_UNREAD);
        Follow f = Follow.parse(x);
        assertEquals("讀不到的時間太多，不算結果", f.result(f.people.get(0), Words.ZH));
        assertTrue(f.result(f.people.get(1), Words.ZH).startsWith("+20.0%"));
        assertEquals("9 人裡有 2 人比一般好", f.summary(Words.ZH).get(0));
        assertTrue(f.summary(Words.ZH).get(1).contains("不判斷是不是運氣"));
        assertEquals("有 73 小時讀不到", f.about(f.people.get(0), null, Fakes.TAIPEI, Words.ZH).get(1));
    }

    @Test
    public void incompleteOldOrUnreadDataSaysSo() throws Exception {
        Follow f = Follow.parse(file(99));
        long t = f.dataTime;
        assertEquals("資料到 1/6 02:00，完整", f.data(t + HOUR, true, true, Fakes.TAIPEI, Words.ZH));
        assertEquals("資料到 1/6 02:00，但目前不完整", f.data(t + HOUR, true, false, Fakes.TAIPEI, Words.ZH));
        assertEquals("不知道就不說完整", "資料到 1/6 02:00", f.data(t + HOUR, true, null, Fakes.TAIPEI, Words.ZH));
        assertEquals("資料停在 1/6 02:00，之後沒有更新", f.data(t + 4 * HOUR, true, true, Fakes.TAIPEI, Words.ZH));
        assertEquals("這次沒讀到最新的檔案，下面是 1/6 02:00 的資料", f.data(t + HOUR, false, null, Fakes.TAIPEI, Words.ZH));
    }

    /** 「完整」看的是全部帳戶的這一小時；這 10 人自己有缺，就不能寫完整。 */
    @Test
    public void unreadHoursOfTheTenAreNeverCalledComplete() throws Exception {
        JSONObject x = file(99);
        x.getJSONArray("rows").getJSONObject(4).put("unread", 1);
        Follow f = Follow.parse(x);
        assertEquals("資料到 1/6 02:00，1 人有讀不到的時間", f.data(f.dataTime, true, true, Fakes.TAIPEI, Words.ZH));
        assertFalse(f.data(f.dataTime, true, true, Fakes.TAIPEI, Words.EN).contains("complete"));
    }

    @Test
    public void theNewestHourIsCompleteOnlyWhenNobodyWasUnread() throws Exception {
        assertEquals(true, Follow.complete(new JSONObject("{\"status\":\"ok\",\"health\":{\"unread\":0}}")));
        assertNull(Follow.complete(new JSONObject("{\"status\":\"ok\",\"health\":{\"unread\":10}}")));
        assertNull(Follow.complete(new JSONObject("{\"status\":\"ok\"}")));
        assertEquals(false, Follow.complete(new JSONObject("{\"status\":\"incomplete\",\"health\":{\"unread\":0}}")));
    }

    @Test
    public void positionsInOtherMarketsAreSaidWithTheTimeTheyWereRead() throws Exception {
        Follow f = Follow.parse(file(5));
        Follow.Person p = f.people.get(0);
        JSONObject info = new JSONObject().put("gross", 100).put("otherNotional", 82), row = new JSONObject().put("info", info).put("infoAt", "2026-12-30T15:14:20Z");
        assertEquals("12/30 23:14 讀到 82% 的倉位在其他市場，不在追蹤範圍", f.about(p, row, Fakes.TAIPEI, Words.ZH).get(1));
        info.put("otherNotional", JSONObject.NULL);
        assertEquals("12/30 23:14 沒讀到他在其他市場的倉位", f.about(p, row, Fakes.TAIPEI, Words.ZH).get(1));
        info.put("otherNotional", 49);
        assertEquals(1, f.about(p, row, Fakes.TAIPEI, Words.ZH).size());
        info.put("otherNotional", 82);
        assertEquals("不知道什麼時候讀的就不寫", 1, f.about(p, row.put("infoAt", JSONObject.NULL), Fakes.TAIPEI, Words.ZH).size());
        assertEquals("開始時第 1 名", f.about(p, null, Fakes.TAIPEI, Words.ZH).get(0));
    }

    @Test
    public void aFileThatDoesNotAddUpIsNotShown() throws Exception {
        assertNotNull(Follow.parse(file(5)));
        assertNull(Follow.parse(null));
        assertNull(Follow.parse(file(-5)));
        assertNull(Follow.parse(file(FULL + 1)));
        assertNull(Follow.parse(file(5).put("v", 2)));
        assertNull(Follow.parse(file(5).put("end", "2027-01-20T14:00Z")));
        assertNull("還沒到的時間", Follow.parse(file(5).put("dataTime", Instant.ofEpochMilli(START).toString())));
        assertNull("沒有選人卻有時數", Follow.parse(file(5).put("rows", JSONObject.NULL)));
        JSONObject nine = file(5);
        nine.getJSONArray("rows").remove(9);
        assertNull(Follow.parse(nine));
        JSONObject eleven = file(5);
        eleven.getJSONArray("rows").put(new JSONObject(eleven.getJSONArray("rows").getJSONObject(0).toString()).put("a", "0x" + "a".repeat(40)));
        assertNull(Follow.parse(eleven));
        JSONObject twice = file(5);
        twice.getJSONArray("rows").getJSONObject(9).put("a", "0x" + "0".repeat(40));
        assertNull(Follow.parse(twice));
        JSONObject noNumber = file(5);
        noNumber.getJSONArray("rows").getJSONObject(3).remove("ret");
        assertNull(Follow.parse(noNumber));
        JSONObject noTypical = file(5);
        noTypical.remove("others");
        assertNull(Follow.parse(noTypical));
    }

    @Test
    public void theLastGoodFileIsKeptAndAnOlderOneDoesNotReplaceIt() throws Exception {
        Fakes.World w = new Fakes.World();
        assertNull(w.store.loadFollow());
        w.net.follow = file(30).toString();
        w.store.saveFollow(Follow.read(w.net));
        w.store.saveFollow(file(20));
        w.restartProcess();
        assertEquals(30, w.store.loadFollow().getInt("hours"));
        w.net.follow = "{\"v\":1}";
        try {
            Follow.read(w.net);
            org.junit.Assert.fail("格式不對要當作讀不到");
        } catch (org.json.JSONException expected) {
            assertEquals(30, w.store.loadFollow().getInt("hours"));
        }
        // 小工具的背景更新不讀這個檔
        w.net.asked.clear();
        w.update();
        assertFalse(w.net.asked.contains("follow"));
    }
}
