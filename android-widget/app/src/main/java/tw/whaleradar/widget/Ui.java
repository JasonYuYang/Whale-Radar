package tw.whaleradar.widget;

import android.content.Context;
import android.graphics.Typeface;
import android.widget.LinearLayout;
import android.widget.TextView;

/** App 裡三個頁面共用的排字：一段字、一個標題、dp 換算。顏色都用會跟著深淺色變的資源。 */
final class Ui {
    private final Context context;
    private final float lineSpacing, headingSp;
    private final int headingTopDp;

    /**
     * @param lineSpacing  一段字的行距倍數
     * @param headingSp    標題的字級
     * @param headingTopDp 標題上方留多少
     */
    Ui(Context context, float lineSpacing, float headingSp, int headingTopDp) {
        this.context = context;
        this.lineSpacing = lineSpacing;
        this.headingSp = headingSp;
        this.headingTopDp = headingTopDp;
    }

    int dp(float v) {
        return Math.round(v * context.getResources().getDisplayMetrics().density);
    }

    /** 一個還沒放進版面的 TextView。 */
    TextView label(String s, float sp, boolean bold, int color) {
        TextView t = new TextView(context);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(context.getColor(color));
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }

    /** 在 box 最後加一段字，上方留 topDp。 */
    TextView text(LinearLayout box, String s, float sp, boolean bold, int color, int topDp) {
        TextView t = label(s, sp, bold, color);
        t.setLineSpacing(0, lineSpacing);
        t.setPadding(0, dp(topDp), 0, 0);
        box.addView(t);
        return t;
    }

    void heading(LinearLayout box, int res) {
        text(box, context.getString(res), headingSp, true, R.color.ink, headingTopDp);
    }
}
