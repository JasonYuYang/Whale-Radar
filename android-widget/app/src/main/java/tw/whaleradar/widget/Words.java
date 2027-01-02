package tw.whaleradar.widget;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.Locale;

/** 畫面上的用語，中文和英文各一套；跟著手機語言選。不依賴 Android。 */
abstract class Words {
    static final Words ZH = new Zh(), EN = new En();

    /**
     * @param lang 字串資源裡的 lang：系統挑了哪一份字串檔，用語就跟哪一份
     *             （values-zh、values-b+zh+Hant 是 "zh"，預設的 values 是 "en"）
     */
    static Words of(String lang) {
        return "zh".equals(lang) ? ZH : EN;
    }

    /** 這一套用語是不是中文。 */
    abstract boolean zh();

    abstract String updating();

    abstract String failed();

    /** 頂部的讀取時間，例如「10:42 讀到」。 */
    abstract String read(String when);

    abstract String notReadYet();

    abstract String ranking(String date, boolean expired);

    abstract String rankingDateUnknown();

    abstract String rankingUnavailable();

    abstract String emptyBoard();

    abstract String noDataYet();

    /** 名字下面那行：名次和分數。 */
    abstract String sub(String rank, String score);

    /** 名單切換後名字下面那行：名次和方向，沒有分數。 */
    abstract String place(String place, String side);

    /** 在名單上，已經連續幾天；0 是檔案沒寫。 */
    abstract String onList(int days);

    /** 名單寫的方向，用這個語言怎麼說。 */
    abstract String sideLabel(Side side);

    /** 標題列：名單是哪一天選的；太久沒更新就寫出來。 */
    abstract String listed(String date, boolean old);

    abstract String scorable(String pool, String total);

    /** 名單內的人各在哪一邊。 */
    abstract String sides(Board.Tally n);

    /** 資料不完整時，最上面那一行固定寫這一句；不能寫成「沒有新的風險警示」。 */
    abstract String incomplete();

    /** 最上面那一行風險。中文照檔案的字；英文照代碼寫，不認得的代碼照檔案的字。資料不完整一律是 incomplete()。 */
    abstract String risk(Live.Line line);

    /** 一張建議卡的種類。 */
    abstract String cardKind(String code);

    abstract String stale(String when);

    /** 只寫分數（高度不夠放三行時，和「舊」的時間併成一行用；名次看行的順序就知道）。 */
    abstract String score(String score);

    /** 一行字的高度是字級的幾倍；中文字比較高。 */
    abstract float lineHeight();

    abstract String side(boolean isLong);

    /** 接在最大那筆倉位後面：另外還有幾個倉位；沒有就是空字串。 */
    abstract String more(int n);

    /** 24 小時內一個幣的淨變動，兩端都是以現價計的美元，多單是正數。和網頁 src/day.js 的 changeText() 一致。 */
    abstract String change(String coin, double was, double now);

    abstract String noPosition();

    /** 成交方向：API 給的英文（"Open Long"、"Close Short"、"Long > Short"…）換成這個語言；不認得的照原樣。 */
    abstract String dir(String raw);

    /** 帶正負號的金額：+$1.2萬、-$4436。 */
    String signed(double v) {
        return (v > 0 ? "+" : "") + money(v);
    }

    abstract String unavailable();

    /** 有倉位但沒有強平價。 */
    abstract String noLiquidationPrice();

    abstract String monthDay(int month, int day);

    abstract String money(double v);

    String md(long ms, ZoneId zone) {
        ZonedDateTime t = Instant.ofEpochMilli(ms).atZone(zone);
        return monthDay(t.getMonthValue(), t.getDayOfMonth());
    }

    private static final class Zh extends Words {
        @Override boolean zh() { return true; }
        @Override String dir(String raw) {
            switch (raw) {
                case "Open Long": return "開多";
                case "Close Long": return "平多";
                case "Open Short": return "開空";
                case "Close Short": return "平空";
                case "Long > Short": return "多翻空";
                case "Short > Long": return "空翻多";
                case "Buy": return "買進";
                case "Sell": return "賣出";
                default: return raw;
            }
        }
        @Override String updating() { return "更新中"; }
        @Override String failed() { return "更新失敗"; }
        @Override String read(String when) { return when + " 讀到"; }
        @Override String notReadYet() { return "尚未讀到"; }
        @Override String ranking(String date, boolean expired) { return date + " 排名" + (expired ? " 過期" : ""); }
        @Override String rankingDateUnknown() { return "排名日期不明"; }
        @Override String rankingUnavailable() { return "讀不到排名"; }
        @Override String emptyBoard() { return "排名檔裡沒有帳戶"; }
        @Override String noDataYet() { return "尚未讀到資料"; }
        @Override String sub(String rank, String score) { return "#" + rank + " · " + score + " 分"; }
        @Override String place(String place, String side) { return "#" + place + " · " + side; }
        @Override String onList(int days) { return days > 0 ? "名單 " + days + " 天" : "名單內"; }
        @Override String sideLabel(Side side) {
            switch (side) {
                case LONG: return "偏多";
                case SHORT: return "偏空";
                case NET_LONG: return "淨多";
                case NET_SHORT: return "淨空";
                case HEDGED: return "已對沖";
                case FLAT: return "空倉";
                default: return "方向不明";
            }
        }
        @Override String listed(String date, boolean old) { return date + " 名單" + (old ? " 舊" : ""); }
        @Override String scorable(String pool, String total) { return pool + "/" + total + " 可評分"; }
        @Override String sides(Board.Tally n) {
            return "測試中的名單 " + n.total() + " 人：偏多 " + n.longs + "・偏空 " + n.shorts + "・已對沖或空倉 " + n.flat + (n.unknown > 0 ? "・方向不明 " + n.unknown : "");
        }
        @Override String incomplete() { return "資料不完整，無法判斷風險"; }
        @Override String risk(Live.Line line) { return line.code == Live.Code.INCOMPLETE ? incomplete() : line.text; }
        @Override String cardKind(String code) {
            switch (code) {
                case "risk": return "急跌";
                case "recovered": return "急跌後回升";
                case "trade-long": case "trade-short": return "進入人工複核";
                case "conflict": return "訊號互相矛盾";
                case "cut": case "cut-long": case "cut-short": return "有大戶減倉";
                case "crowd-long": case "crowd-short": return "同一邊擁擠";
                case "crowd-shift": return "持倉人數改變";
                case "research": return "只觀察";
                case "unchanged": return "進出後沒有變";
                default: return "";
            }
        }
        @Override String stale(String when) { return "舊 " + when; }
        @Override String score(String score) { return score + " 分"; }
        @Override float lineHeight() { return 1.48f; }
        @Override String side(boolean isLong) { return isLong ? "做多" : "做空"; }
        @Override String more(int n) { return n > 0 ? " 另 " + n + " 個" : ""; }
        @Override String change(String coin, double was, double now) {
            String a = money(Math.abs(was)), b = money(Math.abs(now)), from = was > 0 ? "多單" : "空單", to = now > 0 ? "多單" : "空單";
            if (was == 0) return "新開 " + coin + " " + to + " " + b;
            if (now == 0) return "平掉 " + coin + " " + from + " " + a;
            if (was * now < 0) return coin + " 由" + from + " " + a + " 反手成" + to + " " + b;
            if (a.equals(b)) return coin + " " + to + " " + b + "，" + (Math.abs(now) > Math.abs(was) ? "加" : "減") + "了 " + money(Math.abs(now - was));
            return coin + " " + to + "由 " + a + (Math.abs(now) > Math.abs(was) ? " 加到 " : " 減到 ") + b;
        }
        @Override String noPosition() { return "空倉"; }
        @Override String unavailable() { return "讀不到"; }
        @Override String noLiquidationPrice() { return "無"; }
        @Override String monthDay(int month, int day) { return month + "/" + day; }

        /** 中文單位，和網頁版 src/core.js 的 money() 一致。 */
        @Override
        String money(double v) {
            if (Double.isNaN(v)) return "";
            double a = Math.abs(v);
            // BigDecimal(double) 是浮點數真正的值，四捨五入的結果才會和 JS 的 toFixed(2) 一樣
            String s = a >= 1e8 ? new BigDecimal(a / 1e8).setScale(2, RoundingMode.HALF_UP).toPlainString() + "億"
                    : a >= 1e4 ? Math.round(a / 1e4) + "萬"
                    : String.valueOf(Math.round(a));
            return (v < 0 ? "-" : "") + "$" + s;
        }
    }

    private static final class En extends Words {
        @Override boolean zh() { return false; }
        @Override String dir(String raw) {
            return raw;
        }
        private static final String[] MONTHS = {"Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec"};

        @Override String updating() { return "Updating…"; }
        @Override String failed() { return "Update failed"; }
        @Override String read(String when) { return when; }
        @Override String notReadYet() { return "Not read yet"; }
        @Override String ranking(String date, boolean expired) { return date + " ranking" + (expired ? " · expired" : ""); }
        @Override String rankingDateUnknown() { return "Ranking date unknown"; }
        @Override String rankingUnavailable() { return "Ranking unavailable"; }
        @Override String emptyBoard() { return "No accounts in the ranking"; }
        @Override String noDataYet() { return "No data yet"; }
        @Override String sub(String rank, String score) { return "#" + rank + " · Score " + score; }
        @Override String place(String place, String side) { return "#" + place + " · " + side; }
        @Override String onList(int days) { return days > 0 ? "listed " + days + "d" : "listed"; }
        @Override String sideLabel(Side side) {
            switch (side) {
                case LONG: return "Long";
                case SHORT: return "Short";
                case NET_LONG: return "Net long";
                case NET_SHORT: return "Net short";
                case HEDGED: return "Hedged";
                case FLAT: return "Flat";
                default: return "Side unknown";
            }
        }
        @Override String listed(String date, boolean old) { return date + " list" + (old ? " · old" : ""); }
        @Override String scorable(String pool, String total) { return pool + "/" + total + " scorable"; }
        @Override String sides(Board.Tally n) {
            return "List under test, " + n.total() + " accounts: " + n.longs + " long, " + n.shorts + " short, " + n.flat + " hedged or flat" + (n.unknown > 0 ? ", " + n.unknown + " unknown" : "");
        }
        @Override String incomplete() { return "Data incomplete, risk cannot be judged"; }
        @Override String risk(Live.Line line) {
            switch (line.code) {
                case INCOMPLETE: return incomplete();
                case NONE: return "No new risk warning today";
                case RISK: {
                    StringBuilder b = new StringBuilder("Sharp fall: ");
                    for (int i = 0; i < line.coins.size() && i < 2; i++) b.append(i == 0 ? "" : ", ").append(line.coins.get(i));
                    if (line.coins.size() > 2) b.append(" and ").append(line.coins.size() - 2).append(" more");
                    return b + ". Expect larger swings; direction unknown";
                }
                default: return line.text;
            }
        }
        @Override String cardKind(String code) {
            switch (code) {
                case "risk": return "Sharp fall";
                case "recovered": return "Recovered after a fall";
                case "trade-long": case "trade-short": return "For manual review";
                case "conflict": return "Signals disagree";
                case "cut": case "cut-long": case "cut-short": return "Some large accounts reducing";
                case "crowd-long": case "crowd-short": return "Crowded on one side";
                case "crowd-shift": return "Holders shifting";
                case "research": return "Watch only";
                case "unchanged": return "No net change";
                default: return "";
            }
        }
        @Override String stale(String when) { return "Stale " + when; }
        @Override String score(String score) { return "Score " + score; }
        @Override float lineHeight() { return 1.22f; }
        @Override String side(boolean isLong) { return isLong ? "Long" : "Short"; }
        @Override String more(int n) { return n > 0 ? " +" + n : ""; }
        @Override String change(String coin, double was, double now) {
            String a = money(Math.abs(was)), b = money(Math.abs(now)), from = was > 0 ? "long" : "short", to = now > 0 ? "long" : "short";
            if (was == 0) return "Opened " + coin + " " + to + ", " + b;
            if (now == 0) return "Closed " + coin + " " + from + ", " + a;
            if (was * now < 0) return coin + " turned from " + from + " " + a + " to " + to + " " + b;
            if (a.equals(b)) return coin + " " + to + " " + b + ", " + (Math.abs(now) > Math.abs(was) ? "raised" : "cut") + " by " + money(Math.abs(now - was));
            return coin + " " + to + (Math.abs(now) > Math.abs(was) ? " raised from " : " cut from ") + a + " to " + b;
        }
        @Override String noPosition() { return "No position"; }
        @Override String unavailable() { return "Unavailable"; }
        @Override String noLiquidationPrice() { return "None"; }
        @Override String monthDay(int month, int day) { return MONTHS[month - 1] + " " + day; }

        /** 三位有效數字：$1.57M、$16.9M、$169M；不到一千顯示整數。 */
        @Override
        String money(double v) {
            if (Double.isNaN(v)) return "";
            double a = Math.abs(v);
            String sign = v < 0 ? "-" : "";
            double[] units = {1e9, 1e6, 1e3};
            String[] names = {"B", "M", "K"};
            for (int i = 0; i < units.length; i++) {
                double x = a / units[i];
                // 999,600 要寫成 $1.00M，不是 $1000K
                if (x < 0.9995) continue;
                int decimals = x < 9.995 ? 2 : x < 99.95 ? 1 : 0;
                return sign + "$" + new BigDecimal(x).setScale(decimals, RoundingMode.HALF_UP).toPlainString() + names[i];
            }
            return sign + "$" + Math.round(a);
        }
    }
}
