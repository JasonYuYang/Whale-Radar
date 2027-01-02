package tw.whaleradar.widget;

import org.json.JSONArray;
import org.json.JSONObject;

import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 跟單前要知道的事：排名檔裡每個帳戶的 info 換成畫面上的字。不依賴 Android。
 * 這裡只描述過去和現在的帳面，不給建議；數字都來自排名檔，這裡不產生數字。
 */
final class Notes {
    /** 浮動虧損佔淨值超過這個比例算「扛單」。 */
    static final double CARRY_PCT = 10;
    /** 最大倉被現貨對沖超過這個比例，就不該當成方向單看。 */
    static final int HEDGE_PCT = 50;
    /** 加倉至少這麼多次才談比例；在更差的價位加倉佔這個比例以上算攤平。 */
    static final int MIN_ADDS = 10;
    static final double LOSING_ADDS = 0.6;
    /** 完整交易至少這麼多筆才寫持倉時間。 */
    static final int MIN_TRIPS_FOR_STYLE = 5;

    /** 一個警示：tag 是小工具上的短字，line 是明細頁的一句話。 */
    static final class Note {
        final String tag, line;

        Note(String tag, String line) {
            this.tag = tag;
            this.line = line;
        }
    }

    private Notes() {
    }

    /** 警示，最重要的在前面。info 是 null（舊的排名檔、或那個帳戶沒讀到）就沒有。 */
    static List<Note> warnings(JSONObject info, ZoneId zone, Words w) {
        List<Note> out = new ArrayList<>();
        if (info == null) return out;
        boolean zh = w.zh();
        // 成交太多的帳戶 API 只給最近一萬筆，涵蓋不到 30 天：照實寫從哪一天起
        String since = info.optBoolean("fillsCapped") && !info.isNull("fillsFrom")
                ? (zh ? w.md(info.optLong("fillsFrom"), zone) + " 起" : "Since " + w.md(info.optLong("fillsFrom"), zone) + ",")
                : (zh ? "近 30 天" : "In the last 30 days");
        int same = info.optInt("sameAs");
        if (same > 0) {
            out.add(new Note(zh ? "同 #" + same : "Same as #" + same,
                    zh ? "持倉和 #" + same + " 幾乎一樣，很可能是同一個操盤者。兩個都跟，等於同一筆單下兩次。"
                            : "Holds almost the same book as #" + same + ", most likely one operator. Following both is the same trade twice."));
        }
        JSONObject top = info.optJSONObject("top");
        int hedged = top == null || top.isNull("hedgedPct") ? 0 : top.optInt("hedgedPct");
        if (hedged >= HEDGE_PCT) {
            String what = w.side(top.optBoolean("long")) + " " + top.optString("coin");
            out.add(new Note(zh ? "對沖 " + hedged + "%" : hedged + "% hedged",
                    zh ? "最大倉（" + what + "）有 " + hedged + "% 被他帳上的現貨抵銷。這不是在賭方向，照著做你拿到的是另一筆交易。"
                            : hedged + "% of the top position (" + what + ") is offset by spot he holds. It is not a directional bet; copying it gives you a different trade."));
        }
        if (!info.isNull("upnlPct") && info.optDouble("upnlPct") <= -CARRY_PCT) {
            String pct = pct(-info.optDouble("upnlPct"));
            out.add(new Note(zh ? "浮虧 " + pct : "Down " + pct,
                    zh ? "目前倉位的浮動虧損（被現貨抵銷的部分不算）是帳戶淨值的 " + pct + "，他正在扛單。"
                            : "Open positions, not counting what spot offsets, are losing " + pct + " of the account's equity right now."));
        }
        int liq = info.optInt("liquidations");
        if (liq > 0) {
            out.add(new Note(zh ? "強平 " + liq + " 次" : "Liquidated ×" + liq,
                    zh ? since + "被強制平倉 " + liq + " 次。" : since + " liquidated " + liq + " time(s)."));
        }
        int adds = info.optInt("adds"), losing = info.optInt("addsLosing");
        if (adds >= MIN_ADDS && losing >= adds * LOSING_ADDS) {
            out.add(new Note(zh ? "逆勢加倉" : "Averages down",
                    zh ? since + "有 " + adds + " 張加倉的單，其中 " + losing + " 張下在比均價更差的位置（攤平）。行情不回頭時這種做法虧得最快。"
                            : since + " placed " + adds + " adding orders, " + losing + " of them at a worse price than his average entry."));
        }
        if (!info.isNull("allTimePnl") && info.optDouble("allTimePnl") < 0) {
            out.add(new Note(zh ? "歷史總虧" : "All-time loss",
                    zh ? "開戶以來的總損益是 " + w.signed(info.optDouble("allTimePnl")) + "。這 30 天的成績不代表長期。"
                            : "All-time P&L is " + w.signed(info.optDouble("allTimePnl")) + ". These 30 days are not his long-run record."));
        }
        return out;
    }

    /** 小工具一行上放的短字：最多兩個警示。 */
    static String tag(JSONObject info, Words w) {
        List<Note> notes = warnings(info, ZoneId.of("UTC"), w);
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < notes.size() && i < 2; i++) b.append(i == 0 ? "" : " · ").append(notes.get(i).tag);
        return b.toString();
    }

    /** 明細頁上不帶評價的事實：帳面、持倉時間、交易紀錄。 */
    static List<String> facts(JSONObject info, ZoneId zone, Words w) {
        List<String> out = book(info, w);
        String hold = medianHold(info, w.zh());
        if (hold != null) out.add((w.zh() ? "持倉時間中位數 " : "Median holding time ") + hold);
        out.addAll(record(info, zone, w));
        return out;
    }

    /** 持倉時間的中位數和它根據幾筆交易；兩三筆交易的中位數沒有意義，不夠就是 null。 */
    private static String medianHold(JSONObject info, boolean zh) {
        if (info == null || info.isNull("holdHours") || info.optInt("trips") < MIN_TRIPS_FOR_STYLE) return null;
        return span(info.optDouble("holdHours"), zh) + (zh ? "（" + info.optInt("trips") + " 筆完整交易）" : " (" + info.optInt("trips") + " round trips)");
    }

    /**
     * 他怎麼交易：槓桿、方向、換手、持倉時間、集中度。都是 list.json 裡的數字，這裡不算新的。
     * 這是習慣，不是成績，所以不寫好壞。
     *
     * @param e    名單裡的這個人；查不到就是 null（什麼都不寫）
     * @param side 這一行要寫的方向（已換成這個語言）
     */
    static List<String> habits(Board.Entry e, String side, ZoneId zone, Words w) {
        List<String> out = new ArrayList<>();
        if (e == null) return out;
        boolean zh = w.zh();
        JSONObject row = e.file, info = e.info();
        if (row.isNull("lev")) {
            out.add(zh ? "槓桿：算不出來（這一小時讀不到他的倉位，或他的淨值太久沒讀到）" : "Leverage: not known (positions unread this hour, or equity not read for too long)");
        } else {
            double lev = row.optDouble("lev");
            out.add((zh ? "槓桿：" : "Leverage: ") + (lev >= 2.99 ? (zh ? "3 倍以上" : "3× or more") : num(lev) + (zh ? " 倍" : "×"))
                    + (zh ? "（只算 12 檔追蹤的幣）" : " (the 12 tracked coins only)"));
        }
        String read = row.isNull("infoAt") ? "" : w.md(Screen.parseInstant(row.optString("infoAt")), zone) + " " + Screen.hm(Screen.parseInstant(row.optString("infoAt")), zone);
        out.add((zh ? "方向：" : "Side: ") + side + (zh ? "（所有市場的多空和現貨相抵之後" : " (after longs, shorts and spot in every market are set against each other")
                + (read.isEmpty() ? "" : zh ? "，" + read + " 讀" : ", read " + read) + (zh ? "）" : ")"));
        out.add(row.isNull("turn") ? (zh ? "換手：還沒有足夠的紀錄" : "Turnover: not enough records yet")
                : (zh ? "換手：最近 " + row.optInt("turnDays") + " 天平均每天約淨值的 " + num(row.optDouble("turn")) + " 倍"
                : "Turnover: about " + num(row.optDouble("turn")) + "× equity a day over the last " + row.optInt("turnDays") + " days"));
        String hold = medianHold(info, zh);
        out.add(hold != null ? (zh ? "持倉時間：中位數 " : "Holding time: median ") + hold
                : zh ? "持倉時間：完整交易太少，不寫" : "Holding time: too few round trips to say");
        JSONObject top = info == null ? null : info.optJSONObject("top");
        double gross = info == null ? 0 : info.optDouble("gross", 0);
        if (top != null && gross > 0) {
            out.add((zh ? "集中度：最大一筆（" : "Concentration: the largest position (") + w.side(top.optBoolean("long")) + " " + top.optString("coin")
                    + (zh ? "）佔所有倉位的 " : ") is ") + pct(Math.min(100, top.optDouble("value") / gross * 100)) + (zh ? "" : " of everything held"));
        } else {
            out.add(zh ? "集中度：沒有倉位，或還沒讀到" : "Concentration: no positions, or not read yet");
        }
        return out;
    }

    /**
     * 24 小時內做了什麼：list.json 的 changes（12 檔幣、進出後的淨變動），一筆一行。
     * 讀不到（或舊檔案沒有這一項）就寫讀不到，不能寫成沒有變動。
     */
    static List<String> day(JSONObject row, double changeUsd, Words w) {
        List<String> out = new ArrayList<>();
        JSONArray changes = row == null ? null : row.optJSONArray("changes");
        for (int i = 0; changes != null && i < changes.length(); i++) {
            JSONObject c = changes.optJSONObject(i);
            double was = c == null ? Double.NaN : c.optDouble("was"), now = c == null ? Double.NaN : c.optDouble("now");
            if (Double.isNaN(was) || Double.isNaN(now) || c.optString("coin").isEmpty()) return day(null, changeUsd, w);
            out.add(w.change(c.optString("coin"), was, now));
        }
        if (changes == null) out.add(w.zh() ? "24 小時內的變動讀不到" : "Changes over 24 hours could not be read");
        else if (out.isEmpty()) out.add(w.zh() ? "12 檔幣沒有超過 " + w.money(changeUsd) + " 的變動" : "No change above " + w.money(changeUsd) + " in the 12 coins");
        return out;
    }

    /** 帳面：淨值、所有倉位合計和淨方向、成交紀錄接不上的地方。 */
    static List<String> book(JSONObject info, Words w) {
        List<String> out = new ArrayList<>();
        if (info == null) return out;
        boolean zh = w.zh();
        if (!info.isNull("equity")) {
            String s = (zh ? "帳戶總淨值 " : "Total equity ") + w.money(info.optDouble("equity")) + (zh ? "（含現貨）" : " (incl. spot)");
            if (!info.isNull("allTimePnl")) s += (zh ? " · 開戶以來 " : " · all-time ") + w.signed(info.optDouble("allTimePnl"));
            out.add(s);
        }
        double gross = info.optDouble("gross", 0), net = info.optDouble("net", 0), other = info.optDouble("otherNotional", 0);
        if (gross > 0) {
            String s = (zh ? "所有倉位合計 " : "All positions ") + w.money(gross)
                    + (Math.abs(net) < 1 ? (zh ? "，多空和現貨相抵後沒有淨方向" : ", no net side after offsets")
                    : (zh ? "，多空和現貨相抵後淨" : ", net ") + w.side(net > 0) + " " + w.money(Math.abs(net)));
            if (other > 0) s += zh ? "（其中 " + w.money(other) + " 在主市場以外，小工具那一行看不到）" : " (" + w.money(other) + " of it outside the main market, not shown on the widget row)";
            out.add(s);
        }
        int gaps = info.optInt("gaps");
        if (gaps > 0) out.add(zh ? "成交紀錄有 " + gaps + " 處接不上（多半是 TWAP 單，API 不放在一起）；那幾段不算進下面的持倉時間、勝率和加倉"
                : gaps + " breaks in the fill history (mostly TWAP orders); those stretches are left out of holding time, win rate and adds");
        return out;
    }

    /** 交易紀錄：主要做哪些幣、勝率、最大單筆虧損、停損單、名次變化、成交涵蓋的期間。 */
    static List<String> record(JSONObject info, ZoneId zone, Words w) {
        List<String> out = new ArrayList<>();
        if (info == null) return out;
        boolean zh = w.zh();
        double gross = info.optDouble("gross", 0);
        int trips = info.optInt("trips");
        JSONArray coins = info.optJSONArray("coins");
        if (coins != null && coins.length() > 0) {
            StringBuilder b = new StringBuilder(zh ? "主要做 " : "Mostly trades ");
            for (int i = 0; i < coins.length(); i++) b.append(i == 0 ? "" : zh ? "、" : ", ").append(coins.optString(i));
            if (!info.isNull("longShare")) b.append(zh ? " · 開倉金額 " + info.optInt("longShare") + "% 是做多" : " · " + info.optInt("longShare") + "% of opening volume is long");
            out.add(b.toString());
        }
        if (!info.isNull("winRate")) {
            String s = (zh ? "完整交易勝率 " : "Round-trip win rate ") + info.optInt("winRate") + "%";
            if (!info.isNull("profitFactor")) s += (zh ? " · 賺的總額是賠的 " : " · gains are ") + num(info.optDouble("profitFactor")) + (zh ? " 倍" : "× losses");
            out.add(s + (zh ? "（攤平的人勝率會很高，要和最大單筆虧損一起看）" : " (averaging down inflates this; read it with the worst loss)"));
        } else if (!info.isNull("trips")) {
            out.add(zh ? "完整交易只有 " + trips + " 筆，不到 20 筆不算勝率" : "Only " + trips + " round trips; no win rate below 20");
        }
        if (!info.isNull("worstPct")) out.add((zh ? "最大單筆虧損：淨值的 " : "Worst single loss: ") + pct(-info.optDouble("worstPct")) + (zh ? "" : " of equity"));
        if (!info.isNull("stops") && gross > 0) {
            int stops = info.optInt("stops");
            out.add(stops > 0 ? (zh ? "掛著 " + stops + " 張停損單" : stops + " stop order(s) resting")
                    : zh ? "帳上沒有掛停損單（也可能是人工停損）" : "No stop orders resting (he may stop out by hand)");
        }
        JSONArray ranks = info.optJSONArray("ranks");
        if (ranks != null && ranks.length() >= 2) {
            StringBuilder b = new StringBuilder(zh ? "最近 " + ranks.length() + " 天的名次：" : "Rank over the last " + ranks.length() + " days: ");
            for (int i = 0; i < ranks.length(); i++) b.append(i == 0 ? "" : " → ").append(ranks.optInt(i));
            out.add(b.toString());
        }
        if (!info.isNull("fillsFrom")) {
            String from = w.md(info.optLong("fillsFrom"), zone);
            out.add(info.optBoolean("fillsCapped")
                    ? (zh ? "成交太多，只拿得到 " + from + " 起的成交，不滿 30 天" : "Too many fills: only those since " + from + " are available, less than 30 days")
                    : (zh ? "交易風格依據 " + from + " 起的成交，不含 TWAP" : "Style is based on fills since " + from + ", TWAP excluded"));
        }
        return out;
    }

    /**
     * 榜上的人是不是同一個方向。沒有資料就是空字串。
     *
     * @param c 排名檔的 consensus
     */
    static String consensus(JSONObject c, Words w) {
        if (c == null || c.optInt("size") == 0) return "";
        boolean zh = w.zh();
        int size = c.optInt("size"), l = c.optInt("long"), s = c.optInt("short"), n = c.optInt("coinCount");
        int copies = c.optInt("copies"), unread = c.optInt("unread");
        String out = zh ? "榜上 " + size + " 人：" + s + " 人淨做空、" + l + " 人淨做多" : "Board of " + size + ": " + s + " net short, " + l + " net long";
        // 現貨把合約抵銷掉、或沒有倉位的人，兩邊都不算
        int flat = size - l - s - copies - unread;
        if (flat > 0) out += zh ? "、" + flat + " 人沒有淨方向" : ", " + flat + " flat or hedged";
        if (copies > 0) out += zh ? "、" + copies + " 人和別人重複不計" : ", " + copies + " a copy";
        if (unread > 0) out += zh ? "、" + unread + " 人讀不到" : ", " + unread + " unread";
        if (n >= 2 && !c.isNull("coin")) {
            String what = w.side(c.optBoolean("coinLong")) + " " + c.optString("coin");
            out += zh ? " · " + n + " 人最大倉是" + what : " · " + n + " have " + what + " on top";
        }
        return out;
    }

    /** 每天的工作沒讀到的項目；這些相關的檢查沒有做，不能當成沒問題。沒有就是空字串。 */
    static String unread(JSONObject info, Words w) {
        JSONArray u = info == null ? null : info.optJSONArray("unread");
        if (u == null || u.length() == 0) return "";
        boolean zh = w.zh();
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < u.length(); i++) {
            String k = u.optString(i);
            String what = "fills".equals(k) ? (zh ? "成交（強平、加倉、持倉時間沒有檢查）" : "fills (liquidations, adds, holding time not checked)")
                    : "spot".equals(k) ? (zh ? "現貨（對沖、浮虧沒有檢查）" : "spot (hedge, open loss not checked)")
                    : "other".equals(k) ? (zh ? "主市場以外的倉位（合計和淨方向可能少算）" : "positions outside the main market (totals may be short)")
                    : "orders".equals(k) ? (zh ? "掛單" : "open orders")
                    : "equity".equals(k) ? (zh ? "帳戶淨值" : "equity") : k;
            b.append(i == 0 ? "" : zh ? "；" : "; ").append(what);
        }
        return (zh ? "這次沒讀到：" : "Not read this time: ") + b;
    }

    private static String pct(double v) {
        return String.format(Locale.US, v >= 10 ? "%.0f%%" : "%.1f%%", v);
    }

    private static String num(double v) {
        return String.format(Locale.US, v >= 10 ? "%.0f" : "%.1f", v);
    }

    private static String span(double hours, boolean zh) {
        if (hours < 1) return Math.max(1, Math.round(hours * 60)) + (zh ? " 分鐘" : " min");
        if (hours < 48) return num(hours) + (zh ? " 小時" : " h");
        return num(hours / 24) + (zh ? " 天" : " d");
    }
}
