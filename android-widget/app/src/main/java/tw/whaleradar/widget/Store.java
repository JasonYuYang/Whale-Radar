package tw.whaleradar.widget;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Set;

/**
 * 存在手機上的資料。每次更新開始時領一個遞增的序號（seq）；
 * 寫入時只有序號較大的才能蓋過較小的，所以較早開始的更新蓋不掉較晚開始的結果。
 */
final class Store {
    /** 一個地址在一次更新裡的結果；null 表示這次讀不到。 */
    static final class Res {
        final String addr;
        volatile JSONObject pos;
        long posAt;
        volatile JSONArray curve;
        long curveAt;

        Res(String addr) {
            this.addr = addr;
        }
    }

    private Store() {}

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("radar", Context.MODE_PRIVATE);
    }

    static synchronized long nextSeq(Context c) {
        long seq = prefs(c).getLong("seq", 0) + 1;
        prefs(c).edit().putLong("seq", seq).putLong("lastBegin", System.currentTimeMillis()).apply();
        return seq;
    }

    static long lastBegin(Context c) {
        return prefs(c).getLong("lastBegin", 0);
    }

    static synchronized JSONObject load(Context c) {
        try {
            return new JSONObject(prefs(c).getString("state", "{}"));
        } catch (JSONException e) {
            return new JSONObject();
        }
    }

    static JSONArray board(JSONObject state) {
        JSONObject rank = state.optJSONObject("rank");
        return rank == null ? null : rank.optJSONArray("board");
    }

    static List<String> addresses(JSONArray board) {
        List<String> out = new ArrayList<>();
        if (board == null) return out;
        for (int i = 0; i < board.length(); i++) {
            JSONObject e = board.optJSONObject(i);
            String a = e == null ? "" : e.optString("address", "");
            if (!a.isEmpty() && !out.contains(a)) out.add(a);
        }
        return out;
    }

    /**
     * @param ranking 這次下載到的排名檔，讀不到就傳 null（沿用已存的）
     * @param readAt  這次最後一筆倉位讀到的時間
     */
    static synchronized void commit(Context c, long seq, JSONObject ranking, List<Res> results, long readAt) {
        try {
            JSONObject s = load(c);
            if (ranking != null && seq > s.optLong("rankSeq")) {
                s.put("rank", ranking).put("rankSeq", seq);
            }
            JSONObject addrs = s.optJSONObject("addr");
            if (addrs == null) addrs = new JSONObject();
            boolean any = false;
            for (Res r : results) {
                JSONObject a = addrs.optJSONObject(r.addr);
                if (a == null) a = new JSONObject();
                apply(a, "pos", seq, r.pos, r.posAt);
                apply(a, "curve", seq, r.curve, r.curveAt);
                addrs.put(r.addr, a);
                any |= r.pos != null; // 「讀到」以倉位為準；只有曲線成功不算
            }
            // 只留目前排名裡的地址
            Set<String> keep = new HashSet<>(addresses(board(s)));
            if (!keep.isEmpty()) {
                for (Iterator<String> it = addrs.keys(); it.hasNext(); ) {
                    if (!keep.contains(it.next())) it.remove();
                }
            }
            s.put("addr", addrs);
            if (any && seq > s.optLong("readSeq")) s.put("readAt", readAt).put("readSeq", seq);
            // 排名讀到但名單是空的，沒有地址可讀，不算失敗
            boolean nothingToRead = ranking != null && results.isEmpty();
            if (seq > s.optLong("trySeq")) s.put("trySeq", seq).put("failed", !any && !nothingToRead);
            prefs(c).edit().putString("state", s.toString()).apply();
        } catch (JSONException ignored) {
        }
    }

    /** val 非 null 才更新資料；「這一項是不是最新」由最晚開始的那次更新決定。 */
    private static void apply(JSONObject a, String k, long seq, Object val, long at) throws JSONException {
        if (val != null && seq > a.optLong(k + "Seq")) {
            a.put(k, val).put(k + "At", at).put(k + "Seq", seq);
        }
        if (seq > a.optLong(k + "Try")) {
            a.put(k + "Try", seq).put(k + "Fresh", val != null);
        }
    }
}
