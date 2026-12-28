package tw.whaleradar.widget;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Set;

/**
 * 存在手機上的資料，不依賴 Android，可以直接在 JVM 上測。
 *
 * 「state」是畫面要用的資料。每次更新在真正開始讀取時領一個遞增的序號（seq）；
 * 寫入時只有序號較大的才能蓋過較小的，所以較早開始讀的蓋不掉較晚開始讀的結果。
 *
 * 「meta」是記帳：序號、上次開始更新的時間、還在「更新中」的項目。
 * 「更新中」存在這裡而不是記憶體，行程被關掉也不會卡住；每一筆最多留 BUSY_MS。
 */
final class Store {
    /** 「更新中」最多顯示多久。 */
    static final long BUSY_MS = 60_000;
    /** 同一次更新裡，比最後一筆早超過這麼久讀到的，寫入時就算舊的。 */
    static final long SPREAD_MS = 60_000;

    /** 所有讀寫都鎖這一個，包含「停止」：停止之後保證不會再寫入。 */
    private static final Object LOCK = new Object();

    /** 一個地址在一次更新裡的結果；null 表示這次讀不到。 */
    static final class Res {
        final String addr;
        volatile JSONObject pos;
        long posAt, posStarted;
        volatile JSONArray curve;
        long curveAt, curveStarted;

        Res(String addr) {
            this.addr = addr;
        }
    }

    /** 一次更新的停止旗標。 */
    static final class Run {
        private boolean stopped;
    }

    private final Kv kv;
    /** 時鐘一律在鎖裡面讀：先拿到鎖的人看到的時間一定不比後拿到的晚。 */
    private final Clock clock;

    Store(Kv kv, Clock clock) {
        this.kv = kv;
        this.clock = clock;
    }

    void stop(Run run) {
        synchronized (LOCK) {
            run.stopped = true;
        }
    }

    boolean stopped(Run run) {
        synchronized (LOCK) {
            return run.stopped;
        }
    }

    JSONObject load() {
        synchronized (LOCK) {
            return parse(kv.get("state"));
        }
    }

    private static JSONObject parse(String text) {
        try {
            return text == null ? new JSONObject() : new JSONObject(text);
        } catch (JSONException e) {
            return new JSONObject();
        }
    }

    /** 存不回去（toString() 是 null，例如含 NaN）就不寫，保留舊資料。 */
    private boolean save(JSONObject state) {
        String text = state.toString();
        if (text == null) return false;
        kv.put("state", text);
        return true;
    }

    private JSONObject meta() {
        String text = kv.get("meta");
        if (text != null) return parse(text);
        // 從 1.0 升級：序號接著已存資料裡最大的那個往下編
        JSONObject s = parse(kv.get("state"));
        long seq = Math.max(s.optLong("trySeq"), Math.max(s.optLong("rankSeq"), s.optLong("readSeq")));
        return put(new JSONObject(), "seq", seq);
    }

    private static JSONObject put(JSONObject o, String key, Object value) {
        try {
            o.put(key, value);
        } catch (JSONException ignored) {
        }
        return o;
    }

    /** 真正開始讀取時才領。 */
    long nextSeq() {
        synchronized (LOCK) {
            JSONObject m = meta();
            long seq = m.optLong("seq") + 1;
            kv.put("meta", put(m, "seq", seq).toString());
            return seq;
        }
    }

    long lastBegin() {
        synchronized (LOCK) {
            return meta().optLong("lastBegin");
        }
    }

    // ---- 更新中 ----

    /** 登記一筆「更新中」（按下 ↻、或背景工作開始）。回傳它的代號。 */
    long announce() {
        return announce(BUSY_MS);
    }

    /** @param busyMs 這一筆「更新中」最多留多久 */
    long announce(long busyMs) {
        synchronized (LOCK) {
            JSONObject m = meta();
            long id = m.optLong("busyNext") + 1;
            put(m, "busyNext", id);
            put(m, "lastBegin", clock.now());
            addBusy(m, id, busyMs);
            kv.put("meta", m.toString());
            return id;
        }
    }

    /**
     * 真正開始讀取：領序號；那一筆「更新中」若已逾時被拿掉，重新登記。
     * 已經被停止的更新什麼都不做，回傳 -1。
     */
    long begin(Run run, long busyId) {
        synchronized (LOCK) {
            if (run.stopped) return -1;
            JSONObject m = meta();
            JSONObject busy = m.optJSONObject("busy");
            if (busy == null || !busy.has(String.valueOf(busyId))) addBusy(m, busyId, BUSY_MS);
            long seq = m.optLong("seq") + 1;
            kv.put("meta", put(m, "seq", seq).toString());
            return seq;
        }
    }

    private void addBusy(JSONObject m, long id, long busyMs) {
        JSONObject busy = m.optJSONObject("busy");
        if (busy == null) busy = new JSONObject();
        // 記下當時最新的嘗試序號：逾時的時候，如果已經有別的更新寫入過，就不算失敗
        JSONObject entry = put(put(put(new JSONObject(), "until", clock.elapsed() + busyMs), "boot", clock.boot()),
                "try", parse(kv.get("state")).optLong("trySeq"));
        put(m, "busy", put(busy, String.valueOf(id), entry));
    }

    void done(long id) {
        synchronized (LOCK) {
            JSONObject m = meta();
            JSONObject busy = m.optJSONObject("busy");
            if (busy == null || busy.remove(String.valueOf(id)) == null) return;
            kv.put("meta", m.toString());
        }
    }

    /**
     * 放棄這一筆（等不到結果）：拿掉「更新中」；這段期間沒有任何更新寫入，就標成「更新失敗」。
     * 已存的資料和讀取時間都不動。
     */
    void abandon(long id) {
        synchronized (LOCK) {
            JSONObject m = meta();
            JSONObject busy = m.optJSONObject("busy");
            JSONObject e = busy == null ? null : busy.optJSONObject(String.valueOf(id));
            if (e == null) return;
            busy.remove(String.valueOf(id));
            kv.put("meta", m.toString());
            JSONObject state = parse(kv.get("state"));
            if (state.optLong("trySeq") == e.optLong("try")) save(put(state, "failed", true));
        }
    }

    /**
     * 拿掉逾時的「更新中」。逾時而且這段期間沒有任何更新寫入，就標成「更新失敗」，
     * 已存的資料和讀取時間都不動。
     *
     * @return 有沒有拿掉東西（要不要重畫）
     */
    boolean expire() {
        synchronized (LOCK) {
            JSONObject m = meta();
            JSONObject busy = m.optJSONObject("busy");
            if (busy == null) return false;
            boolean removed = false, failed = false;
            JSONObject state = parse(kv.get("state"));
            for (String id : keys(busy)) {
                JSONObject e = busy.optJSONObject(id);
                if (active(e)) continue;
                busy.remove(id);
                removed = true;
                if (e != null && state.optLong("trySeq") == e.optLong("try")) failed = true;
            }
            if (!removed) return false;
            kv.put("meta", m.toString());
            if (failed) save(put(state, "failed", true));
            return true;
        }
    }

    /** 還沒到期，而且是這次開機登記的（重開機後 elapsed 歸零，舊的一律算過期）。 */
    private boolean active(JSONObject e) {
        return e != null && e.optLong("boot") == clock.boot() && clock.elapsed() < e.optLong("until");
    }

    boolean busy() {
        return nextDeadline() > 0;
    }

    /** 最早一筆「更新中」到期的時間（elapsed）；沒有就是 0。 */
    long nextDeadline() {
        synchronized (LOCK) {
            JSONObject busy = meta().optJSONObject("busy");
            long next = 0;
            if (busy == null) return 0;
            for (String id : keys(busy)) {
                JSONObject e = busy.optJSONObject(id);
                if (active(e) && (next == 0 || e.optLong("until") < next)) next = e.optLong("until");
            }
            return next;
        }
    }

    private static List<String> keys(JSONObject o) {
        List<String> out = new ArrayList<>();
        for (Iterator<String> it = o.keys(); it.hasNext(); ) out.add(it.next());
        return out;
    }

    // ---- 每小時的兩個檔：另外存，不放進 state ----

    /**
     * 存一次讀取的結果。讀不到（file 是 null）就保留舊的，只記下「這次沒讀到」，畫面會標成舊的。
     * 比已存的還舊的檔案不蓋過去（兩次更新交錯時）。
     *
     * @param key "list" 或 "alerts"
     */
    void saveLive(Run run, String key, JSONObject file) {
        synchronized (LOCK) {
            if (run != null && run.stopped) return;
            JSONObject saved = parse(kv.get(key));
            JSONObject old = saved.optJSONObject("v");
            boolean newer = file != null && (old == null || file.optLong("asof") >= old.optLong("asof"));
            if (newer) put(put(saved, "v", file), "at", clock.now());
            put(put(saved, "fresh", file != null), "tried", true);
            String text = saved.toString();
            if (text != null) kv.put(key, text);
        }
    }

    /** 沒存過就是 null。 */
    JSONObject loadLive(String key) {
        synchronized (LOCK) {
            String text = kv.get(key);
            return text == null ? null : parse(text);
        }
    }

    /** 畫面用的資料：state 加上兩個每小時的檔（見 Live.view）。 */
    JSONObject view() {
        synchronized (LOCK) {
            return Live.view(parse(kv.get("state")), loadLive("list"), loadLive("alerts"));
        }
    }

    // ---- 資料 ----

    static JSONArray board(JSONObject state) {
        return rows(state.optJSONObject("rank"));
    }

    /**
     * 排名檔裡要顯示的人：先是 board（今天的 6 人，順序照檔案），
     * 後面接 all 裡其餘上榜的人（照名次）。舊的排名檔沒有 all，就只有 board。
     */
    static JSONArray rows(JSONObject ranking) {
        if (ranking == null) return null;
        JSONArray board = ranking.optJSONArray("board"), all = ranking.optJSONArray("all");
        // 名單切換之後只顯示名單內的人（和首頁、回測同樣的 6 人）；其餘的人只在明細裡查得到
        if (board == null || all == null || "list".equals(ranking.optString("mode"))) return board;
        JSONArray out = new JSONArray();
        Set<String> seen = new HashSet<>();
        for (int i = 0; i < board.length(); i++) {
            out.put(board.opt(i));
            seen.add(address(board.optJSONObject(i)));
        }
        for (int i = 0; i < all.length(); i++) {
            JSONObject e = all.optJSONObject(i);
            String a = address(e);
            if (e != null && !a.isEmpty() && seen.add(a)) out.put(e);
        }
        return out;
    }

    /** 排名檔 all 裡這個地址的那一筆（評分明細）；沒有就是 null。 */
    static JSONObject detail(JSONObject state, String address) {
        JSONObject rank = state.optJSONObject("rank");
        JSONArray all = rank == null ? null : rank.optJSONArray("all");
        for (int i = 0; all != null && i < all.length(); i++) {
            JSONObject e = all.optJSONObject(i);
            if (e != null && address.equals(address(e))) return e;
        }
        return null;
    }

    /** board 裡有寫 address 的地址，照檔案順序、不重複。 */
    static List<String> addresses(JSONArray board) {
        List<String> out = new ArrayList<>();
        if (board == null) return out;
        for (int i = 0; i < board.length(); i++) {
            String a = address(board.optJSONObject(i));
            if (!a.isEmpty() && !out.contains(a)) out.add(a);
        }
        return out;
    }

    /** 沒有 address（缺欄位、null、空字串）回傳空字串。 */
    static String address(JSONObject entry) {
        return entry == null || entry.isNull("address") ? "" : entry.optString("address", "");
    }

    /**
     * @param ranking 這次下載到的排名檔，讀不到就傳 null（沿用已存的）
     * @param readAt  這次最後一筆倉位讀到的時間
     * @return 有沒有寫入；被停止的更新、或存不回去的資料都不寫
     */
    boolean commit(Run run, long seq, JSONObject ranking, List<Res> results, long readAt) {
        return commit(run, seq, ranking, results, readAt, null);
    }

    /** @param listed 名單切換之後這次要留的地址（list.json 的人）；null 表示照排名檔 */
    boolean commit(Run run, long seq, JSONObject ranking, List<Res> results, long readAt, List<String> listed) {
        synchronized (LOCK) {
            if (run.stopped) return false;
            try {
                JSONObject s = parse(kv.get("state"));
                if (ranking != null && seq > s.optLong("rankSeq")) {
                    s.put("rank", ranking).put("rankSeq", seq);
                }
                JSONObject addrs = s.optJSONObject("addr");
                if (addrs == null) addrs = new JSONObject();
                boolean any = false;
                // 整次更新也有上限：比這次最後一筆早超過 SPREAD_MS 讀到的（例如中途休眠），照樣存，但標成舊的
                long lastPos = Long.MIN_VALUE, lastCurve = Long.MIN_VALUE;
                for (Res r : results) {
                    if (r.pos != null) lastPos = Math.max(lastPos, r.posStarted);
                    if (r.curve != null) lastCurve = Math.max(lastCurve, r.curveStarted);
                }
                for (Res r : results) {
                    JSONObject a = addrs.optJSONObject(r.addr);
                    if (a == null) a = new JSONObject();
                    apply(a, "pos", seq, r.pos, r.posAt, lastPos - r.posStarted <= SPREAD_MS);
                    apply(a, "curve", seq, r.curve, r.curveAt, lastCurve - r.curveStarted <= SPREAD_MS);
                    addrs.put(r.addr, a);
                    any |= r.pos != null; // 「讀到」以倉位為準；只有曲線成功不算
                }
                // 只留目前排名裡的地址
                Set<String> keep = new HashSet<>(listed != null ? listed : addresses(board(s)));
                if (!keep.isEmpty()) {
                    for (String a : keys(addrs)) {
                        if (!keep.contains(a)) addrs.remove(a);
                    }
                }
                s.put("addr", addrs);
                if (any && seq > s.optLong("readSeq")) s.put("readAt", readAt).put("readSeq", seq);
                // 排名讀到而且名單真的是空的，才是「沒東西可讀」；有項目但都缺 address 算失敗
                boolean nothingToRead = listed != null ? listed.isEmpty() : ranking != null && rows(ranking) != null && rows(ranking).length() == 0;
                if (seq > s.optLong("trySeq")) s.put("trySeq", seq).put("failed", !any && !nothingToRead);
                return save(s);
            } catch (JSONException e) {
                return false;
            }
        }
    }

    /** val 非 null 才更新資料；「這一項是不是最新」由最晚開始讀的那次更新決定。 */
    private static void apply(JSONObject a, String k, long seq, Object val, long at, boolean recent) throws JSONException {
        if (val != null && seq > a.optLong(k + "Seq")) {
            a.put(k, val).put(k + "At", at).put(k + "Seq", seq);
        }
        if (seq > a.optLong(k + "Try")) {
            a.put(k + "Try", seq).put(k + "Fresh", val != null && recent);
        }
    }
}
