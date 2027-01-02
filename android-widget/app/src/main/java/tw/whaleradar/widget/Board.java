package tw.whaleradar.widget;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * 畫面上要列的人，和他們是從哪一個檔來的。不依賴 Android。
 * 「名單切換了沒」只在 {@link #of} 決定一次；排名檔和名單各自產生自己的 Board，
 * 其他程式只看這個型別，不再自己去認檔案的形狀。
 */
final class Board {
    /** 排名檔（ranking.json，切換前），或測試中的名單（list.json，切換後）。 */
    enum Source { RANKING, LIST }

    /** 一個人。 */
    static final class Entry {
        /** 沒有地址（排名檔缺欄位）就是空字串：照樣列出來，但讀不到。 */
        final String address;
        final String name, rank;
        /** 排名檔的總分；名單沒有分數，是空字串。 */
        final String score;
        /** 名單寫的方向；排名檔沒有這一項，是 null。 */
        final Side side;
        /** 在不在名單內（名單外的人只是名次靠前）；排名檔列出來的人都算在內。 */
        final boolean listed;
        /** 已經連續在名單上幾天；檔案沒寫就是 0。 */
        final int days;
        /** 檔案裡這一筆的其餘欄位（info、評分明細、槓桿、換手…），給明細頁用。 */
        final JSONObject file;

        private Entry(String address, String name, String rank, String score, Side side, boolean listed, int days, JSONObject file) {
            this.address = address;
            this.name = name;
            this.rank = rank;
            this.score = score;
            this.side = side;
            this.listed = listed;
            this.days = days;
            this.file = file;
        }

        JSONObject info() {
            return file.optJSONObject("info");
        }
    }

    /** 名單內的人各在哪一邊，照檔案寫的方向數，不自己算。 */
    static final class Tally {
        int longs, shorts, flat, unknown;

        int total() {
            return longs + shorts + flat + unknown;
        }
    }

    final Source source;
    /** 要列出來的人，照顯示的順序。 */
    final List<Entry> shown = new ArrayList<>();
    /** 有明細可查的人（排名檔的 all、名單到第 30 名的所有人）。 */
    private final List<Entry> known = new ArrayList<>();
    /** 選人的時間（排名日、名單選出的時間）；看不懂就是 0。 */
    final long at;
    /** 名單的資料時間；排名檔沒有，是 0。 */
    final long dataTime;
    /** 淨變動多大才列出來（美元），名單檔寫的；排名檔沒有，是 0。 */
    double changeUsd;
    /** 可評分的人數／全部人數，照檔案的寫法。 */
    final String pool, total;
    /** 最近一次有沒有讀到這個檔（只有名單記這件事；排名檔看日期）。 */
    final boolean fresh;
    /** 排名檔的 consensus；名單沒有，是 null。 */
    final JSONObject consensus;
    /** 檔案真的說沒有人可列（有項目但看不懂、或缺 address，不算）。 */
    private boolean empty;

    private Board(Source source, long at, long dataTime, String pool, String total, boolean fresh, JSONObject consensus) {
        this.source = source;
        this.at = at;
        this.dataTime = dataTime;
        this.pool = pool;
        this.total = total;
        this.fresh = fresh;
        this.consensus = consensus;
    }

    /** 名單是不是已經切換（資料連續完整 48 小時之後，由每小時的工作決定，只切一次）。 */
    static boolean switched(JSONObject list) {
        return list != null && list.optBoolean("ready");
    }

    /**
     * 唯一決定「畫面照哪一個檔」的地方：名單已經切換就照名單，否則照排名檔；兩個都沒有回傳 null。
     *
     * @param list      已經檢查過格式的 list.json，沒有就是 null
     * @param listFresh 最近一次有沒有讀到 list.json
     * @param ranking   ranking.json，沒有就是 null
     */
    static Board of(JSONObject list, boolean listFresh, JSONObject ranking) {
        if (switched(list)) return ofList(list, listFresh);
        return ranking == null ? null : ofRanking(ranking);
    }

    /** 先是 board（今天的 6 人，順序照檔案），後面接 all 裡其餘上榜的人（照名次）。舊的排名檔沒有 all，就只有 board。 */
    static Board ofRanking(JSONObject ranking) {
        Board b = new Board(Source.RANKING, Screen.parseInstant(ranking.optString("rankedAt")), 0,
                str(ranking, "ranked"), str(ranking, "total"), true, ranking.optJSONObject("consensus"));
        JSONArray board = ranking.optJSONArray("board"), all = ranking.optJSONArray("all");
        Set<String> seen = new HashSet<>();
        for (int i = 0; board != null && i < board.length(); i++) {
            Entry e = ranked(board.optJSONObject(i));
            if (e == null) continue;
            b.shown.add(e);
            seen.add(e.address);
        }
        for (int i = 0; all != null && i < all.length(); i++) {
            Entry e = ranked(all.optJSONObject(i));
            if (e == null) continue;
            b.known.add(e);
            if (board != null && !e.address.isEmpty() && seen.add(e.address)) b.shown.add(e);
        }
        b.empty = board != null && board.length() == 0 && b.shown.isEmpty();
        return b;
    }

    private static Entry ranked(JSONObject e) {
        if (e == null) return null;
        String address = e.isNull("address") ? "" : e.optString("address", "");
        return new Entry(address, str(e, "name"), str(e, "rank"), str(e, "score"), null, true, 0, e);
    }

    /** 規則只換掉「掉出前 10」的人，所以前 10 名一定包含名單內的 6 人。 */
    private static final int TOP = 10;

    /** 前 10 名，照名次；名單內的 6 人（和首頁、回測相同）由 listed 標出來。 */
    static Board ofList(JSONObject list, boolean fresh) {
        Board b = new Board(Source.LIST, Screen.parseInstant(list.optString("at")), Screen.parseInstant(list.optString("dataTime")),
                str(list, "pool"), str(list, "total"), fresh, null);
        b.changeUsd = list.optDouble("changeUsd", 250_000);
        JSONArray rows = list.optJSONArray("rows");
        for (int i = 0; rows != null && i < rows.length(); i++) {
            JSONObject r = rows.optJSONObject(i);
            if (r == null) continue;
            Entry e = new Entry(r.optString("a"), str(r, "name"), str(r, "place"), "", Side.parse(r.optJSONObject("side")),
                    r.optBoolean("held"), r.optInt("days"), r);
            b.known.add(e);
            if (e.listed || r.optInt("place") <= TOP) b.shown.add(e);
        }
        b.shown.sort(Comparator.comparingInt(e -> e.file.optInt("place")));
        b.empty = b.shown.isEmpty();
        return b;
    }

    /** 畫面放得下幾行，就列哪些人：放不下所有人時只列名單內的，才不會讓名單外的人擠掉他們。 */
    List<Entry> fitting(int rows) {
        if (shown.size() <= rows) return shown;
        List<Entry> out = new ArrayList<>();
        for (Entry e : shown) {
            if (e.listed && out.size() < rows) out.add(e);
        }
        return out;
    }

    /** 要去讀倉位的地址：列出來的人裡有地址的，照順序、不重複。 */
    List<String> addresses() {
        List<String> out = new ArrayList<>();
        for (Entry e : shown) {
            if (!e.address.isEmpty() && !out.contains(e.address)) out.add(e.address);
        }
        return out;
    }

    /** 這一份檔案讀到了，而且裡面真的沒有人：這時沒讀到任何倉位不算更新失敗。 */
    boolean empty() {
        return empty;
    }

    /** 這個地址的明細；查不到就是 null。 */
    Entry detail(String address) {
        for (Entry e : known) {
            if (e.address.equals(address)) return e;
        }
        return null;
    }

    Tally tally() {
        Tally t = new Tally();
        for (Entry e : shown) {
            if (!e.listed) continue;
            switch (e.side == null ? Side.Dir.UNKNOWN : e.side.dir) {
                case LONG: t.longs++; break;
                case SHORT: t.shorts++; break;
                case FLAT: t.flat++; break;
                default: t.unknown++;
            }
        }
        return t;
    }

    /** 檔案裡的字或數字照原樣寫出來；其他東西（缺欄位、null、物件）一律是空字串。 */
    private static String str(JSONObject o, String key) {
        Object v = o.opt(key);
        return v instanceof String || v instanceof Number ? String.valueOf(v) : "";
    }
}
