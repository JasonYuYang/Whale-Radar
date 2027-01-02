package tw.whaleradar.widget;

/** 一行放不放得下：字縮幾倍、曲線多寬、要不要用短的「+N」。純計算，不碰畫面。 */
final class Fit {
    static final float CHART_W = 64, CHART_MIN = 32, CHART_MARGIN = 6 + 8;
    /** 字縮到九成還放不下「另 N 個」，就改寫「+N」，不再把字縮得更小。 */
    private static final float LONG_MIN = 0.9f;

    interface Width { float at(float scale, boolean brief); }

    final float scale, chart;
    final boolean brief;

    private Fit(float scale, float chart, boolean brief) {
        this.scale = scale;
        this.chart = chart;
        this.brief = brief;
    }

    /** 曲線優先留著：先縮字，再改短字，連最小的字都放不下才拿掉曲線。 */
    static Fit of(float from, float floor, float room, Width text) {
        float withChart = room - CHART_MARGIN - CHART_MIN;
        float k = shrink(from, Math.max(floor, from * LONG_MIN), withChart, text, false);
        boolean brief = k == 0;
        if (brief) k = shrink(from, floor, withChart, text, true);
        if (k > 0) return new Fit(k, Math.min(CHART_W, room - CHART_MARGIN - text.at(k, brief)), brief);
        k = shrink(from, floor, room, text, false);
        if (k > 0) return new Fit(k, 0, false);
        k = shrink(from, floor, room, text, true);
        return new Fit(k > 0 ? k : floor, 0, true);
    }

    /** 不小於 floor、又放得進 room 的最大倍數；沒有就是 0。留白不會跟著字縮，所以逐步試，不用比例算。 */
    private static float shrink(float from, float floor, float room, Width text, boolean brief) {
        for (float k = from; ; k = Math.max(floor, k - 0.01f)) {
            if (text.at(k, brief) <= room) return k;
            if (k <= floor) return 0;
        }
    }
}
