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

    // ---- 那一行風險：另外存，不等交易所 ----

    /**
     * 存一次讀 alerts.json 的結果。讀不到（file 是 null）就保留舊的，只記下「這次沒讀到」，畫面會標成舊的。
     * 比已存的還舊的檔案不蓋過去（兩次更新交錯時）。
     */
    void saveAlerts(Run run, JSONObject file) {
        synchronized (LOCK) {
            if (run.stopped) return;
            JSONObject saved = parse(kv.get("alerts"));
            if (file != null && Live.notOlder(file, saved.optJSONObject("v"))) put(put(saved, "v", file), "at", clock.now());
            put(put(saved, "fresh", file != null), "tried", true);
            String text = saved.toString();
            if (text != null) kv.put("alerts", text);
        }
    }

    /** {v: 檔案, fresh: 最近一次有沒有讀到, tried: 有沒有試過}；沒存過就是 null。 */
    JSONObject loadAlerts() {
        synchronized (LOCK) {
            String text = kv.get("alerts");
            return text == null ? null : parse(text);
        }
    }

    // ---- 30 天個人追蹤：打開那一頁時才讀，和小工具的資料分開 ----

    /** 比已存的還舊的檔案不蓋過去。file 要先通過 Follow.parse。 */
    void saveFollow(JSONObject file) {
        synchronized (LOCK) {
            Follow saved = Follow.parse(loadFollow());
            if (saved == null || Follow.parse(file).dataTime >= saved.dataTime) kv.put("follow", file.toString());
        }
    }

    /** 沒存過就是 null。 */
    JSONObject loadFollow() {
        synchronized (LOCK) {
            String text = kv.get("follow");
            return text == null ? null : parse(text);
        }
    }

    // ---- 畫面用的資料 ----

    /** 畫面要用的一份：名單（照哪一個檔已經決定好）、每個地址讀到的東西、那一行風險。Screen 只收這個型別。 */
    static final class View {
        private final JSONObject state;
        /** 要列的人；兩個檔都還沒讀到過就是 null。 */
        final Board board;
        /** loadAlerts() 的內容；沒存過就是 null。 */
        final JSONObject alerts;

        private View(JSONObject state, JSONObject alerts) {
            this.state = state;
            this.board = board(state);
            this.alerts = alerts;
        }

        boolean failed() {
            return state.optBoolean("failed");
        }

        /** 最後一次讀到倉位的時間；還沒讀到過是 0。 */
        long readAt() {
            return state.optLong("readAt");
        }

        /** 有沒有任何一次更新寫入過。 */
        boolean tried() {
            return state.optLong("trySeq") > 0;
        }

        /** 這個地址讀到的倉位和曲線；沒讀過就是 null。 */
        JSONObject account(String address) {
            JSONObject addrs = state.optJSONObject("addr");
            return addrs == null ? null : addrs.optJSONObject(address);
        }
    }

    View view() {
        synchronized (LOCK) {
            return new View(parse(kv.get("state")), loadAlerts());
        }
    }

    /** 已存的資料現在照哪一個檔列人。 */
    private static Board board(JSONObject state) {
        return Board.of(state.optJSONObject("list"), state.optBoolean("listFresh"), state.optJSONObject("rank"));
    }

    /** 這次讀到的名單檔能不能蓋過已存的：較晚開始讀的更新才能蓋，而且檔案本身不能比較舊。 */
    private static boolean takes(JSONObject state, long seq, JSONObject list) {
        return list != null && seq > state.optLong("listSeq") && Live.notOlder(list, state.optJSONObject("list"));
    }

    /**
     * 這次更新要讀誰的倉位：已存的資料，加上這次剛下載到的名單檔（讀不到傳 null，沿用已存的）。
     * 和 commit 用同一條規則，所以去讀的人就是寫入之後畫面上的人。
     */
    Board boardFor(long seq, JSONObject list) {
        synchronized (LOCK) {
            JSONObject s = parse(kv.get("state"));
            if (takes(s, seq, list)) put(s, "list", list);
            return board(s);
        }
    }

    // ---- 寫入 ----

    /**
     * 名單檔、排名檔和每個地址的結果一起寫入：畫面上的人和他們的數字同時換，不會先出現一排沒有數字的新名字。
     * 保留哪些地址、算不算失敗，兩種檔都是同一條規則（照寫入之後的 Board）。
     *
     * @param list    這次下載到的 list.json，讀不到就傳 null（沿用已存的，並標成舊的）
     * @param ranking 這次下載到的排名檔，讀不到、或名單切換後不必讀，就傳 null（沿用已存的）
     * @param readAt  這次最後一筆倉位讀到的時間
     * @return 有沒有寫入；被停止的更新、或存不回去的資料都不寫
     */
    boolean commit(Run run, long seq, JSONObject list, JSONObject ranking, List<Res> results, long readAt) {
        synchronized (LOCK) {
            if (run.stopped) return false;
            try {
                JSONObject s = parse(kv.get("state"));
                if (takes(s, seq, list)) s.put("list", list).put("listSeq", seq);
                if (seq > s.optLong("listTry")) s.put("listTry", seq).put("listFresh", list != null);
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
                // 只留寫入之後畫面上那些人的地址；一個地址都沒有（還沒有名單）就先不清
                Board now = board(s);
                Set<String> keep = new HashSet<>(now == null ? new ArrayList<>() : now.addresses());
                if (!keep.isEmpty()) {
                    for (String a : keys(addrs)) {
                        if (!keep.contains(a)) addrs.remove(a);
                    }
                }
                s.put("addr", addrs);
                if (any && seq > s.optLong("readSeq")) s.put("readAt", readAt).put("readSeq", seq);
                // 這次真的讀到檔案，而且裡面沒有人，才是「沒東西可讀」；沿用舊檔、或有項目但都缺 address，算失敗
                Board read = Board.of(list, true, ranking);
                boolean nothingToRead = read != null && read.empty();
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
