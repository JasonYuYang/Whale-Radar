package tw.whaleradar.widget;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;

import org.json.JSONObject;
import org.junit.Test;

import java.util.ArrayList;

/** 第 6 點：toString() 回傳 null（Android 上含 NaN 時會這樣）就不寫入，保留舊資料。 */
public class UnstorableStateTest {
    @Test
    public void anUnserializableRankingDoesNotWipeWhatIsStored() throws Exception {
        Fakes.World w = new Fakes.World();
        w.update();
        String before = w.kv.get("state");
        assertNotNull(before);

        // 在 JVM 的 org.json 上，寫不出來的值同樣讓 toString() 回傳 null
        JSONObject poisoned = new JSONObject(Fakes.ranking(Fakes.A));
        poisoned.put("ranked", new Object() {
            @Override
            public String toString() {
                throw new IllegalStateException("cannot be written");
            }
        });
        assertNull("前提：這份排名的 toString() 是 null", poisoned.toString());

        boolean written = w.store.commit(new Store.Run(), w.store.nextSeq(), null, poisoned, new ArrayList<>(), 0);
        assertFalse(written);
        assertEquals("已存的資料要原封不動", before, w.kv.get("state"));
        assertEquals("10:00 讀到", w.screen().read);
    }
}
