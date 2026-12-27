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
    static List<Note> warnings(JSONObject info, Words w) {
        List<Note> out = new ArrayList<>();
        if (info == null) return out;
        boolean zh = w.zh();
        int same = info.optInt("sameAs");
        if (same > 0) {
            out.add(new Note(zh ? "同 #" + same : "Same as #" + same,
                    zh ? "持倉和 #" + same + " 幾乎一樣，很可能是同一個操盤者。兩個都跟，等於同一筆單下兩次。"
                            : "Holds almost the same book as #" + same + ", most likely one operator. Following both is the same trade twice."));
        }
        JSONObject top = info.optJSONObject("top");
        int hedged = top == null ? 0 : top.optInt("hedgedPct");
        if (hedged >= HEDGE_PCT) {
            String what = w.side(top.optBoolean("long")) + " " + top.optString("coin");
            out.add(new Note(zh ? "對沖 " + hedged + "%" : hedged + "% hedged",
                    zh ? "最大倉（" + what + "）有 " + hedged + "% 被他帳上的現貨抵銷。這不是在賭方向，照著做你拿到的是另一筆交易。"
                            : hedged + "% of the top position (" + what + ") is offset by spot he holds. It is not a directional bet; copying it gives you a different trade."));
        }
        if (!info.isNull("upnlPct") && info.optDouble("upnlPct") <= -CARRY_PCT) {
            String pct = pct(-info.optDouble("upnlPct"));
            out.add(new Note(zh ? "浮虧 " + pct : "Down " + pct,
                    zh ? "目前所有倉位合計的浮動虧損是帳戶淨值的 " + pct + "，他正在扛單。"
                            : "Open positions are losing " + pct + " of the account's equity right now."));
        }
        int liq = info.optInt("liquidations");
        if (liq > 0) {
            out.add(new Note(zh ? "強平 " + liq + " 次" : "Liquidated ×" + liq,
                    zh ? "近 30 天被強制平倉 " + liq + " 次。" : "Liquidated " + liq + " time(s) in the last 30 days."));
        }
        int adds = info.optInt("adds"), losing = info.optInt("addsLosing");
        if (adds >= MIN_ADDS && losing >= adds * LOSING_ADDS) {
            out.add(new Note(zh ? "逆勢加倉" : "Averages down",
                    zh ? "近 30 天有 " + adds + " 張加倉的單，其中 " + losing + " 張下在比均價更差的位置（攤平）。行情不回頭時這種做法虧得最快。"
                            : "Placed " + adds + " adding orders in 30 days, " + losing + " of them at a worse price than his average entry."));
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
        List<Note> notes = warnings(info, w);
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < notes.size() && i < 2; i++) b.append(i == 0 ? "" : " · ").append(notes.get(i).tag);
        return b.toString();
    }

    /** 明細頁上不帶評價的事實。 */
    static List<String> facts(JSONObject info, ZoneId zone, Words w) {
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
            String s = (zh ? "所有倉位合計 " : "All positions ") + w.money(gross) + (zh ? "，多空相抵後淨" : ", net ")
                    + w.side(net >= 0) + " " + w.money(Math.abs(net));
            if (other > 0) s += zh ? "（其中 " + w.money(other) + " 在 xyz 市場，小工具那一行看不到）" : " (" + w.money(other) + " of it on the xyz market, not shown on the widget row)";
            out.add(s);
        }
        int trips = info.optInt("trips");
        if (!info.isNull("holdHours") && trips > 0) {
            String s = (zh ? "持倉時間中位數 " : "Median holding time ") + span(info.optDouble("holdHours"), zh)
                    + (zh ? "（" + trips + " 筆完整交易）" : " (" + trips + " round trips)");
            out.add(s);
        }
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
        } else if (trips > 0) {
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
                    ? (zh ? "成交太多，交易風格只算了 " + from + " 起的前 8,000 筆，較近的沒算到，數字不完整" : "Too many fills: style covers only the first 8,000 since " + from + ", the most recent are missing")
                    : (zh ? "交易風格依據 " + from + " 起的成交，不含 TWAP" : "Style is based on fills since " + from + ", TWAP excluded"));
        }
        return out;
    }

    /** 小工具頂部那一句：榜上的人是不是同一個方向。沒有資料就是空字串。 */
    static String consensus(JSONObject rank, Words w) {
        JSONObject c = rank == null ? null : rank.optJSONObject("consensus");
        if (c == null || c.optInt("size") == 0) return "";
        boolean zh = w.zh();
        int size = c.optInt("size"), l = c.optInt("long"), s = c.optInt("short"), n = c.optInt("coinCount");
        String out = zh ? "榜上 " + size + " 人：" + s + " 人淨做空、" + l + " 人淨做多" : "Board of " + size + ": " + s + " net short, " + l + " net long";
        // 現貨把合約抵銷掉、或沒有倉位的人，兩邊都不算
        int flat = size - l - s;
        if (flat > 0) out += zh ? "、" + flat + " 人沒有淨方向" : ", " + flat + " flat or hedged";
        if (n >= 2 && !c.isNull("coin")) {
            String what = w.side(c.optBoolean("coinLong")) + " " + c.optString("coin");
            out += zh ? " · " + n + " 人最大倉是" + what : " · " + n + " have " + what + " on top";
        }
        return out;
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
