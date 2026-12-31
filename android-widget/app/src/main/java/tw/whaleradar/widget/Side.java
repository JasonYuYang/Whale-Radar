package tw.whaleradar.widget;

import org.json.JSONObject;

/**
 * list.json 寫的方向：所有市場的多空和現貨相抵之後，這個人在哪一邊。不依賴 Android。
 * 檔案一進來就換成這個列舉，之後的程式只看列舉；畫面上的字由 Words 依語言決定。
 */
enum Side {
    LONG(Dir.LONG), NET_LONG(Dir.LONG), SHORT(Dir.SHORT), NET_SHORT(Dir.SHORT), HEDGED(Dir.FLAT), FLAT(Dir.FLAT), UNKNOWN(Dir.UNKNOWN);

    /** 檔案的 side.dir：數人數用這個。 */
    enum Dir { LONG, SHORT, FLAT, UNKNOWN }

    final Dir dir;

    Side(Dir dir) {
        this.dir = dir;
    }

    /**
     * 方向以 side.dir 為準；同一個 dir 底下的細分（淨多、淨空、空倉）檔案只寫在 side.label，
     * 所以只在這裡認那三個詞，其他地方不比對檔案裡的字。認不得的 dir 一律當成方向不明。
     */
    static Side parse(JSONObject side) {
        if (side == null) return UNKNOWN;
        String label = side.optString("label");
        switch (side.optString("dir")) {
            case "long": return "淨多".equals(label) ? NET_LONG : LONG;
            case "short": return "淨空".equals(label) ? NET_SHORT : SHORT;
            case "flat": return "空倉".equals(label) ? FLAT : HEDGED;
            default: return UNKNOWN;
        }
    }

    /**
     * 小工具那一行要寫的方向。方向算了所有市場和現貨，但那一行的最大倉只有主市場的：
     * 兩者方向相反時寫「淨多／淨空」，才不會出現「偏空」旁邊是一筆做多的倉位。
     *
     * @param topLong 主市場最大倉是不是做多；沒有倉位（或沒讀到）傳 null
     */
    Side beside(Boolean topLong) {
        if (topLong == null || dir == Dir.FLAT || dir == Dir.UNKNOWN) return this;
        boolean isLong = dir == Dir.LONG;
        if (topLong == isLong) return this;
        return isLong ? NET_LONG : NET_SHORT;
    }
}
