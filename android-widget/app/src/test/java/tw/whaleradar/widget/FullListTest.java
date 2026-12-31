package tw.whaleradar.widget;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import org.json.JSONObject;
import org.junit.Test;

import java.util.Arrays;

/** 排名檔有 all 時，小工具列出榜上所有人：先是 board 的 6 人（順序不變），再接其餘的人照名次。 */
public class FullListTest {
    private static String withAll(String board, String all) {
        return Fakes.ranking(Fakes.A, Fakes.B).replace("\"board\":[", "\"all\":[" + all + "],\"board\":[")
                .replaceAll("\"board\":\\[.*\\]\\}$", "\"board\":[" + board + "]}");
    }

    private static String e(String name, int rank, String addr) {
        return "{\"name\":\"" + name + "\",\"rank\":" + rank + ",\"score\":" + (90 - rank) + ",\"address\":\"" + addr + "\","
                + "\"parts\":{\"sharpe\":81,\"drawdown\":96,\"risk\":88,\"consistency\":88},\"days\":30,\"sharpe\":3.45}";
    }

    @Test
    public void boardFirstThenTheRestByRank() throws Exception {
        Fakes.World w = new Fakes.World();
        // board 因為「跌出前 10 才換」可能不是照名次：b 第 3 名還留在第二格
        w.net.ranking = withAll(e("a", 1, Fakes.A) + "," + e("b", 3, Fakes.B),
                e("a", 1, Fakes.A) + "," + e("c", 2, "0xcccc") + "," + e("b", 3, Fakes.B) + "," + e("d", 4, "0xdddd"));
        w.update();
        Screen s = Screen.of(w.store.view(), w.clock.now(), 99, false, Fakes.TAIPEI, Words.ZH);
        assertEquals(4, s.rows.size());
        assertEquals("a", s.rows.get(0).name);
        assertEquals("b", s.rows.get(1).name);
        assertEquals("c", s.rows.get(2).name);
        assertEquals("d", s.rows.get(3).name);
        assertEquals("#4 · 86 分", s.rows.get(3).sub);
        // 後面的人也真的去讀了倉位
        assertEquals("$20萬", s.rows.get(3).value);
        assertEquals("0xdddd", s.rows.get(3).address);
        // 放不下的版本只取前面幾行
        assertEquals(2, Screen.of(w.store.view(), w.clock.now(), 2, false, Fakes.TAIPEI, Words.ZH).rows.size());
        // 評分明細
        JSONObject d = w.store.view().board.detail("0xcccc").file;
        assertEquals(96, d.getJSONObject("parts").getInt("drawdown"));
        assertNull(w.store.view().board.detail("0xnope"));
    }

    @Test
    public void anOldRankingFileWithoutAllStillShowsTheBoard() {
        Fakes.World w = new Fakes.World();
        w.update();
        Screen s = w.screen();
        assertEquals(Arrays.asList("name1", "name2"), Arrays.asList(s.rows.get(0).name, s.rows.get(1).name));
        assertEquals(2, s.rows.size());
        assertNull(w.store.view().board.detail(Fakes.A));
    }
}
