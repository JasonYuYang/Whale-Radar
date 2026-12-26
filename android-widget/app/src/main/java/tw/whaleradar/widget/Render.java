package tw.whaleradar.widget;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Typeface;
import android.os.Build;
import android.os.Bundle;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.util.DisplayMetrics;
import android.util.SizeF;
import android.util.TypedValue;
import android.view.View;
import android.widget.RemoteViews;

import org.json.JSONArray;
import org.json.JSONObject;

import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** 把 Screen 算好的文字畫到小工具上，並依小工具大小排版。 */
final class Render {
    private Render() {}

    /** synchronized：確保最後送到主畫面的一定是最新的狀態。 */
    static synchronized void all(Context c) {
        Store store = App.store(c);
        long elapsed = App.CLOCK.elapsed();
        // 逾時的「更新中」在這裡拿掉並改成「更新失敗」
        store.expire(elapsed);
        Jobs.scheduleBusyTimeout(c, store.nextDeadline(elapsed), elapsed);
        AppWidgetManager m = AppWidgetManager.getInstance(c);
        int[] medium = m.getAppWidgetIds(new ComponentName(c, MediumWidget.class));
        int[] large = m.getAppWidgetIds(new ComponentName(c, LargeWidget.class));
        if (medium.length == 0 && large.length == 0) return;
        JSONObject state = store.load();
        boolean busy = store.busy(elapsed);
        long now = App.CLOCK.now();
        for (int id : medium) m.updateAppWidget(id, sized(c, m.getAppWidgetOptions(id), state, busy, 3, now));
        for (int id : large) m.updateAppWidget(id, sized(c, m.getAppWidgetOptions(id), state, busy, 6, now));
        Jobs.scheduleMidnight(c);
    }

    /** 依小工具實際大小排版；Android 12 以上直式、橫式各給一份。 */
    private static RemoteViews sized(Context c, Bundle o, JSONObject s, boolean busy, int rows, long now) {
        if (Build.VERSION.SDK_INT >= 31) {
            ArrayList<SizeF> sizes = o.getParcelableArrayList(AppWidgetManager.OPTION_APPWIDGET_SIZES);
            if (sizes != null && !sizes.isEmpty()) {
                Map<SizeF, RemoteViews> map = new HashMap<>();
                for (SizeF z : sizes) map.put(z, build(c, s, busy, rows, now, z.getWidth(), z.getHeight()));
                return new RemoteViews(map);
            }
        }
        boolean land = c.getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE;
        return build(c, s, busy, rows, now,
                o.getInt(land ? AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH : AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH),
                o.getInt(land ? AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT : AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT));
    }

    /** @param wDp,hDp 小工具大小（dp）；不知道就傳 0，用預設排版 */
    static RemoteViews build(Context c, JSONObject s, boolean busy, int maxRows, long now, float wDp, float hDp) {
        String pkg = c.getPackageName();
        RemoteViews rv = new RemoteViews(pkg, R.layout.widget);
        Screen screen = Screen.of(s, now, maxRows, busy, ZoneId.systemDefault());
        List<Screen.Row> rows = screen.rows;

        // 狀態自己一格、不會被截斷：更新失敗、更新中
        SpannableStringBuilder status = new SpannableStringBuilder();
        if (screen.failed) colored(status, "更新失敗", Screen.DOWN);
        if (screen.busy) colored(status, (status.length() > 0 ? " · " : "") + "更新中", Screen.INK);
        rv.setTextViewText(R.id.status, status);

        String h1 = screen.read;
        rv.setTextViewText(R.id.head1, h1);

        // M/D 排名・27/30 個帳戶
        SpannableStringBuilder h2 = new SpannableStringBuilder();
        if (!screen.rankDate.isEmpty()) colored(h2, screen.rankDate, screen.rankDateRed ? Screen.DOWN : Screen.SUB);
        h2.append(screen.rankRest);
        rv.setTextViewText(R.id.head2, h2);

        rv.setOnClickPendingIntent(R.id.refresh, PendingIntent.getBroadcast(c, 0,
                new Intent(c, EventReceiver.class).setAction(Jobs.ACTION_REFRESH),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE));

        rv.removeAllViews(R.id.rows);
        if (rows.isEmpty()) {
            RemoteViews msg = new RemoteViews(pkg, R.layout.msg);
            msg.setTextViewText(R.id.msg, screen.message);
            rv.addView(R.id.rows, msg);
            return rv;
        }

        // 高度不夠時縮小字，寬度不夠時先縮曲線，文字不截斷
        DisplayMetrics dm = c.getResources().getDisplayMetrics();
        float font = c.getResources().getConfiguration().fontScale;
        float floor = Math.min(1f, MIN_SCALE / font); // 最小字級以沒放大的字為準，不隨系統字體放大
        int n = rows.size();
        // 高度：標題和各行一起縮，直到放得下
        float k = 1f, rowDp = 0;
        if (hDp > 0) {
            float inner = hDp - 6 - n, rowText = LINES_SP * LINE_PER_SP * font * n;
            k = inner / (HEADER_TEXT_DP * font + rowText);
            if (HEADER_TEXT_DP * font * k < 48) k = (inner - 48) / rowText; // 標題列最矮就是按鈕的 48dp
            k = Math.max(floor, Math.min(1f, k));
            rowDp = (hDp - 6 - Math.max(48, HEADER_TEXT_DP * font * k)) / n;
        }
        // 標題列寬度：狀態字和排名日期不能被截
        float head = k;
        if (wDp > 0) {
            float room = wDp - 12 - 48;
            float need = Math.max(width("大戶輪動雷達", 13 * head, true, font)
                            + (status.length() > 0 ? 6 + width(status.toString(), 12 * head, false, font) : 0),
                    Math.max(width(h1, 12 * head, false, font), width(h2.toString(), 12 * head, false, font)));
            if (need > room) head = Math.max(floor, head * room / need);
        }
        rv.setTextViewTextSize(R.id.title, TypedValue.COMPLEX_UNIT_SP, 13 * head);
        for (int id : new int[] {R.id.status, R.id.head1, R.id.head2}) {
            rv.setTextViewTextSize(id, TypedValue.COMPLEX_UNIT_SP, 12 * head);
        }
        // 各行寬度：先縮曲線，再縮字保住曲線，真的放不下才拿掉曲線
        float chartW = CHART_W_DP, chartH = rowDp > 0 ? Math.max(12, Math.min(CHART_H_DP, rowDp - 6)) : CHART_H_DP;
        if (wDp > 0) {
            float room = wDp - SIDE_DP, text = textWidth(rows, k, font);
            if (room - CHART_MARGIN_DP - text < CHART_MIN_DP) {
                k = Math.max(floor, k * (room - CHART_MARGIN_DP - CHART_MIN_DP) / text);
                text = textWidth(rows, k, font);
            }
            chartW = Math.min(CHART_W_DP, room - CHART_MARGIN_DP - text);
            if (chartW < CHART_MIN_DP - 1) {
                chartW = 0;
                if (text > room) k = Math.max(floor, k * room / text);
            }
        }
        float big = 13 * k, small = 11 * k;
        for (Screen.Row r : rows) {
            RemoteViews v = new RemoteViews(pkg, R.layout.row);
            v.setTextViewText(R.id.name, r.name);
            v.setTextViewText(R.id.score, r.score);
            v.setTextViewText(R.id.pos, r.pos);
            v.setTextColor(R.id.pos, r.posColor);
            v.setTextViewText(R.id.liq, r.liq);
            v.setTextColor(R.id.liq, r.liqColor);
            v.setTextViewText(R.id.stale, r.stale);
            v.setViewVisibility(R.id.stale, r.stale.isEmpty() ? View.GONE : View.VISIBLE);
            for (int id : new int[] {R.id.name, R.id.score}) v.setTextViewTextSize(id, TypedValue.COMPLEX_UNIT_SP, big);
            for (int id : new int[] {R.id.pos, R.id.liq, R.id.stale}) {
                v.setTextViewTextSize(id, TypedValue.COMPLEX_UNIT_SP, small);
            }
            if (chartW == 0) {
                v.setViewVisibility(R.id.spark, View.GONE);
            } else {
                // 沒有曲線就留空（透明），欄位寬度照留，各行才對得齊
                v.setImageViewBitmap(R.id.spark, spark(r.curve, r.curveColor,
                        Math.round(chartW * dm.density), Math.round(chartH * dm.density), dm.density));
            }
            rv.addView(R.id.rows, v);
        }
        return rv;
    }

    private static final float HEADER_TEXT_DP = 58, SIDE_DP = 24, CHART_MARGIN_DP = 14 + 6;
    private static final float CHART_W_DP = 72, CHART_H_DP = 28, LINES_SP = 24, LINE_PER_SP = 1.45f, MIN_SCALE = 0.7f, CHART_MIN_DP = 36;

    /** 左欄加右欄文字需要的寬度（dp），取各行最寬的。 */
    private static float textWidth(List<Screen.Row> rows, float k, float font) {
        float big = 13 * k, small = 11 * k, left = 0, right = 0;
        for (Screen.Row r : rows) {
            float nameW = width(r.name, big, true, font);
            if (!r.stale.isEmpty()) nameW += 6 + width(r.stale, small, false, font);
            left = Math.max(left, Math.max(nameW, width(r.pos, small, false, font)));
            right = Math.max(right, Math.max(width(r.score, big, true, font), width(r.liq, small, false, font)));
        }
        return left + right;
    }

    /** 文字寬度（dp），多留 6% 給字型較寬的手機。 */
    private static float width(String text, float sp, boolean bold, float fontScale) {
        if (text.isEmpty()) return 0;
        Paint p = new Paint();
        p.setTypeface(bold ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
        p.setTextSize(100);
        return p.measureText(text) / 100 * sp * fontScale * 1.06f;
    }

    /** 簡單折線；pts 為 null 時回傳同樣大小的空白圖。 */
    private static Bitmap spark(JSONArray pts, int color, int w, int h, float d) {
        Bitmap bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        if (pts == null) return bmp;
        float pad = 2 * d;
        int n = pts.length();
        double min = Double.MAX_VALUE, max = -Double.MAX_VALUE;
        for (int i = 0; i < n; i++) {
            double v = pts.optDouble(i, 0);
            min = Math.min(min, v);
            max = Math.max(max, v);
        }
        Path path = new Path();
        for (int i = 0; i < n; i++) {
            float x = pad + (w - 2 * pad) * i / (n - 1);
            double t = max > min ? (pts.optDouble(i, 0) - min) / (max - min) : 0.5;
            float y = (float) (h - pad - (h - 2 * pad) * t);
            if (i == 0) path.moveTo(x, y);
            else path.lineTo(x, y);
        }
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(1.5f * d);
        p.setStrokeJoin(Paint.Join.ROUND);
        p.setStrokeCap(Paint.Cap.ROUND);
        p.setColor(color);
        new Canvas(bmp).drawPath(path, p);
        return bmp;
    }

    // ---- 文字格式 ----

    private static void colored(SpannableStringBuilder b, String text, int color) {
        int start = b.length();
        b.append(text);
        b.setSpan(new ForegroundColorSpan(color), start, b.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
    }
}
