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
        // 逾時的「更新中」在這裡拿掉並改成「更新失敗」
        store.expire();
        Jobs.scheduleBusyTimeout(c, store.nextDeadline(), App.CLOCK.elapsed());
        AppWidgetManager m = AppWidgetManager.getInstance(c);
        int[] medium = m.getAppWidgetIds(new ComponentName(c, MediumWidget.class));
        int[] large = m.getAppWidgetIds(new ComponentName(c, LargeWidget.class));
        if (medium.length == 0 && large.length == 0) return;
        JSONObject state = store.view();
        boolean busy = store.busy();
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
        // 用語跟著實際載入的字串資源走，欄名和內文才不會一中一英
        Words words = Words.of(c.getString(R.string.lang));
        // Android 12 以上是可以捲動的清單，榜上所有人都放進去；以下的版本只能放固定幾行
        boolean scroll = Build.VERSION.SDK_INT >= 31;
        Screen screen = Screen.of(s, now, scroll ? Integer.MAX_VALUE : maxRows, busy, ZoneId.systemDefault(), words);
        List<Screen.Row> rows = screen.rows;

        // 狀態各自一格、不會被截斷：更新失敗、更新中
        String failed = screen.failed ? words.failed() : "", updating = screen.busy ? words.updating() : "";
        rv.setTextViewText(R.id.status_failed, failed);
        rv.setViewVisibility(R.id.status_failed, failed.isEmpty() ? View.GONE : View.VISIBLE);
        rv.setTextViewText(R.id.status_busy, updating);
        rv.setViewVisibility(R.id.status_busy, updating.isEmpty() ? View.GONE : View.VISIBLE);

        // 10:42 · Dec 26 ranking · 27/30；排名日期過期時那一段是紅的
        String hRead = screen.read, hRank = screen.rankDate.isEmpty() ? "" : " · " + screen.rankDate;
        String hRest = screen.rankRest.isEmpty() ? "" : " · " + screen.rankRest;
        rv.setTextViewText(R.id.head_read, hRead);
        rv.setTextViewText(R.id.head_rank, hRank);
        color(c, rv, R.id.head_rank, "setTextColor", screen.rankDateRed ? R.color.down : R.color.sub);
        rv.setTextViewText(R.id.head_rest, hRest);

        rv.setOnClickPendingIntent(R.id.refresh, PendingIntent.getBroadcast(c, 0,
                new Intent(c, EventReceiver.class).setAction(Jobs.ACTION_REFRESH),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE));

        // 點標題開說明頁
        rv.setOnClickPendingIntent(R.id.head, PendingIntent.getActivity(c, 0,
                new Intent(c, MainActivity.class), PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE));

        rv.removeAllViews(R.id.rows);
        rv.setViewVisibility(R.id.rows, scroll && !rows.isEmpty() ? View.GONE : View.VISIBLE);
        rv.setViewVisibility(R.id.list, scroll && !rows.isEmpty() ? View.VISIBLE : View.GONE);
        // 同一個畫面會被重複套用：前一次（沒資料時）藏起來的欄名，這次要明確叫回來
        // 最上面那一行風險：字來自 alerts.json。固定高度的版面（Android 8–11）沒有多一行的空間，改從說明頁進入
        rv.setTextViewText(R.id.risk, screen.risk);
        rv.setViewVisibility(R.id.risk, scroll && !screen.risk.isEmpty() ? View.VISIBLE : View.GONE);
        color(c, rv, R.id.risk, "setTextColor", screen.riskWarn ? R.color.warn : R.color.sub);
        rv.setOnClickPendingIntent(R.id.risk, PendingIntent.getActivity(c, 2,
                new Intent(c, AlertsActivity.class), PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE));
        rv.setViewVisibility(R.id.col_position, rows.isEmpty() ? View.INVISIBLE : View.VISIBLE);
        rv.setViewVisibility(R.id.col_liq, rows.isEmpty() ? View.INVISIBLE : View.VISIBLE);
        if (rows.isEmpty()) {
            RemoteViews msg = new RemoteViews(pkg, R.layout.msg);
            msg.setTextViewText(R.id.msg, screen.message);
            rv.addView(R.id.rows, msg);
            fitHeader(c, rv, 1f, wDp, failed, updating, hRead + hRank + hRest);
            return rv;
        }

        // 高度不夠時縮小字，寬度不夠時先縮曲線，文字不截斷
        DisplayMetrics dm = c.getResources().getDisplayMetrics();
        float font = c.getResources().getConfiguration().fontScale;
        int n = rows.size();
        boolean anyStale = false;
        for (Screen.Row r : rows) anyStale |= !r.stale.isEmpty();
        float floor = Math.min(1f, MIN_SCALE / font); // 最小字級以沒放大的字為準，不隨系統字體放大
        float lineH = words.lineHeight();
        // 高度：標題、欄名和各行一起縮，直到放得下。
        // 有舊資料時每行三行字；縮到最小還放不下，就把分數和「舊」併成一行
        float k = 1f, rowDp = 0;
        boolean merged = false;
        if (hDp > 0 && !scroll) {
            float fit = fit(hDp, n, (NAME_SP + SUB_SP + (anyStale ? STALE_SP : 0)) * lineH, lineH, font);
            if (anyStale && fit < floor) {
                merged = true;
                fit = fit(hDp, n, (NAME_SP + SUB_SP) * lineH, lineH, font);
            }
            k = Math.max(floor, Math.min(1f, fit));
            rowDp = (hDp - PAD_V_DP - Math.max(48, HEADER_SP * lineH * font * k) - LABEL_SP * lineH * font * k) / n;
        }
        if (merged) {
            for (Screen.Row r : rows) {
                if (r.stale.isEmpty()) continue;
                r.sub = r.listed ? r.score + " · " + r.stale : words.scoreAndStale(r.score, r.stale);
                r.stale = "";
                r.subStale = true;
            }
        }
        fitHeader(c, rv, k, wDp, failed, updating, hRead + hRank + hRest);
        // 各行寬度：先縮曲線，再縮字保住曲線，真的放不下才拿掉曲線
        String colPosition = c.getString(R.string.col_position), colLiq = c.getString(R.string.col_liq);
        float chartW = CHART_W_DP, chartH = rowDp > 0 ? Math.max(12, Math.min(CHART_H_DP, rowDp - 8)) : CHART_H_DP;
        if (wDp > 0) {
            float room = wDp - SIDE_DP, text = textWidth(rows, colPosition, colLiq, k, font);
            if (room - CHART_MARGIN_DP - text < CHART_MIN_DP) {
                k = Math.max(floor, k * (room - CHART_MARGIN_DP - CHART_MIN_DP) / text);
                text = textWidth(rows, colPosition, colLiq, k, font);
            }
            chartW = Math.min(CHART_W_DP, room - CHART_MARGIN_DP - text);
            if (chartW < CHART_MIN_DP - 1) {
                chartW = 0;
                if (text > room) k = Math.max(floor, k * room / text);
            }
        }
        // 離強平那一欄各行同寬，欄名才對得齊
        int liqPx = (int) Math.ceil(liqWidth(rows, colLiq, k, font) * dm.density);
        rv.setInt(R.id.col_liq, "setWidth", liqPx);
        rv.setTextViewTextSize(R.id.col_position, TypedValue.COMPLEX_UNIT_SP, LABEL_SP * k);
        rv.setTextViewTextSize(R.id.col_liq, TypedValue.COMPLEX_UNIT_SP, LABEL_SP * k);
        RemoteViews.RemoteCollectionItems.Builder items = scroll ? new RemoteViews.RemoteCollectionItems.Builder() : null;
        int index = 0;
        for (Screen.Row r : rows) {
            RemoteViews v = new RemoteViews(pkg, scroll ? R.layout.row_item : R.layout.row);
            // 點一行開這個人的明細
            Intent open = new Intent().putExtra(TraderActivity.EXTRA_ADDRESS, r.address).putExtra(TraderActivity.EXTRA_NAME, r.name);
            if (scroll) {
                v.setOnClickFillInIntent(R.id.row, open);
            } else {
                v.setOnClickPendingIntent(R.id.row, PendingIntent.getActivity(c, 10 + index,
                        open.setClass(c, TraderActivity.class).setData(android.net.Uri.parse("radar:" + r.address)),
                        PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE));
            }
            v.setTextViewText(R.id.name, r.name);
            v.setTextViewTextSize(R.id.name, TypedValue.COMPLEX_UNIT_SP, NAME_SP * k);
            v.setTextViewText(R.id.sub, r.sub);
            v.setTextViewTextSize(R.id.sub, TypedValue.COMPLEX_UNIT_SP, SUB_SP * k);
            color(c, v, R.id.sub, "setTextColor", r.subStale ? R.color.stale : R.color.sub);
            v.setTextViewText(R.id.tag, r.tag);
            v.setTextViewTextSize(R.id.tag, TypedValue.COMPLEX_UNIT_SP, STALE_SP * k);
            // 固定行數的版面沒有多一行的高度，警示只放在可捲動的清單裡；明細頁兩種都看得到
            v.setViewVisibility(R.id.tag, scroll && !r.tag.isEmpty() ? View.VISIBLE : View.GONE);
            v.setTextViewText(R.id.stale, r.stale);
            v.setTextViewTextSize(R.id.stale, TypedValue.COMPLEX_UNIT_SP, STALE_SP * k);
            v.setViewVisibility(R.id.stale, r.stale.isEmpty() ? View.GONE : View.VISIBLE);
            v.setTextViewText(R.id.value, r.value);
            v.setTextViewTextSize(R.id.value, TypedValue.COMPLEX_UNIT_SP, (r.pill.isEmpty() ? MUTED_SP : VALUE_SP) * k);
            color(c, v, R.id.value, "setTextColor", tone(r.valueTone));
            v.setTextViewText(R.id.pill, r.pill);
            v.setTextViewTextSize(R.id.pill, TypedValue.COMPLEX_UNIT_SP, PILL_SP * k);
            v.setViewVisibility(R.id.pill, r.pill.isEmpty() ? View.GONE : View.VISIBLE);
            v.setInt(R.id.pill, "setBackgroundResource",
                    r.pillTone == Screen.Tone.UP ? R.drawable.pill_up : R.drawable.pill_down);
            v.setTextViewText(R.id.liq, r.liq);
            v.setTextViewTextSize(R.id.liq, TypedValue.COMPLEX_UNIT_SP, LIQ_SP * k);
            v.setInt(R.id.liq, "setWidth", liqPx);
            color(c, v, R.id.liq, "setTextColor", tone(r.liqTone));
            if (chartW == 0) {
                v.setViewVisibility(R.id.spark, View.GONE);
            } else {
                // 沒有曲線就留空（透明），欄位寬度照留，各行才對得齊。
                // 線先畫成白的，顏色用濾鏡上：手機切換深淺色時不必重畫圖
                v.setImageViewBitmap(R.id.spark, spark(r.curve,
                        Math.round(chartW * dm.density), Math.round(chartH * dm.density), dm.density));
                color(c, v, R.id.spark, "setColorFilter", r.curveTone == Screen.Tone.UP ? R.color.up_line
                        : r.curveTone == Screen.Tone.DOWN ? R.color.down_line : R.color.old);
            }
            if (scroll) items.addItem(index, v);
            else rv.addView(R.id.rows, v);
            index++;
        }
        if (scroll) {
            rv.setRemoteAdapter(R.id.list, items.setViewTypeCount(1).setHasStableIds(true).build());
            // 清單裡每一行的點擊共用這一個，再由各行補上是誰
            rv.setPendingIntentTemplate(R.id.list, PendingIntent.getActivity(c, 3, new Intent(c, TraderActivity.class),
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_MUTABLE));
        }
        return rv;
    }

    /** 上下留白（dp），和 widget.xml 一致。 */
    private static final float PAD_V_DP = 10 + 8;
    private static final float HEADER_SP = 17 + 12, SIDE_DP = 32, CHART_MARGIN_DP = 6 + 8, LIQ_GAP_DP = 8, PILL_PAD_DP = 10;
    private static final float NAME_SP = 15, SUB_SP = 11.5f, STALE_SP = 10.5f, VALUE_SP = 14, MUTED_SP = 12, PILL_SP = 10.5f,
            LIQ_SP = 12, LABEL_SP = 10;
    private static final float CHART_W_DP = 64, CHART_H_DP = 22, MIN_SCALE = 0.7f, CHART_MIN_DP = 32;

    /** 要放進 hDp 的高度，字要縮成幾倍。rowText 是一行（沒放大時）的文字高度。 */
    private static float fit(float hDp, int n, float rowText, float lineH, float font) {
        float inner = hDp - PAD_V_DP - n, label = LABEL_SP * lineH * font, rows = rowText * font * n;
        float k = inner / (HEADER_SP * lineH * font + label + rows);
        if (HEADER_SP * lineH * font * k < 48) k = (inner - 48) / (label + rows); // 標題列最矮就是按鈕的 48dp
        return k;
    }

    /** 標題列寬度：狀態字和排名日期不能被截，放不下就縮字。 */
    private static void fitHeader(Context c, RemoteViews rv, float k, float wDp, String failed, String updating, String line) {
        float font = c.getResources().getConfiguration().fontScale, floor = Math.min(1f, MIN_SCALE / font), head = k;
        if (wDp > 0) {
            float room = wDp - 16 - 48;
            float need = Math.max(width(c.getString(R.string.app_name), 17 * head, true, font)
                            + (failed.isEmpty() ? 0 : 8 + width(failed, 12 * head, true, font))
                            + (updating.isEmpty() ? 0 : 8 + width(updating, 12 * head, true, font)),
                    width(line, 12 * head, false, font));
            if (need > room) head = Math.max(Math.min(floor, head), head * room / need);
        }
        rv.setTextViewTextSize(R.id.title, TypedValue.COMPLEX_UNIT_SP, 17 * head);
        for (int id : new int[] {R.id.status_failed, R.id.status_busy, R.id.head_read, R.id.head_rank, R.id.head_rest}) {
            rv.setTextViewTextSize(id, TypedValue.COMPLEX_UNIT_SP, 12 * head);
        }
    }

    private static int tone(Screen.Tone t) {
        switch (t) {
            case INK: return R.color.ink;
            case UP: return R.color.up;
            case DOWN: return R.color.down;
            case OLD: return R.color.old;
            default: return R.color.sub;
        }
    }

    /**
     * 用顏色資源上色，手機切換深色／淺色時才會跟著變。
     * Android 12 以上交給桌面在顯示時解析；之前的版本只能現在解析，要等下一次重畫才跟上。
     */
    private static void color(Context c, RemoteViews v, int id, String method, int colorRes) {
        if (Build.VERSION.SDK_INT >= 31) v.setColor(id, method, colorRes);
        else v.setInt(id, method, c.getColor(colorRes));
    }

    /** 左欄、右欄、離強平欄文字需要的寬度（dp），取各行最寬的。 */
    private static float textWidth(List<Screen.Row> rows, String colPosition, String colLiq, float k, float font) {
        float left = 0, right = width(colPosition, LABEL_SP * k, true, font);
        for (Screen.Row r : rows) {
            left = Math.max(left, Math.max(width(r.name, NAME_SP * k, true, font),
                    Math.max(width(r.sub, SUB_SP * k, false, font), width(r.stale, STALE_SP * k, true, font))));
            right = Math.max(right, Math.max(width(r.value, (r.pill.isEmpty() ? MUTED_SP : VALUE_SP) * k, true, font),
                    r.pill.isEmpty() ? 0 : width(r.pill, PILL_SP * k, true, font) + PILL_PAD_DP));
        }
        return left + right + LIQ_GAP_DP + liqWidth(rows, colLiq, k, font);
    }

    private static float liqWidth(List<Screen.Row> rows, String colLiq, float k, float font) {
        float w = width(colLiq, LABEL_SP * k, true, font);
        for (Screen.Row r : rows) w = Math.max(w, width(r.liq, LIQ_SP * k, true, font));
        return w;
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
    private static Bitmap spark(JSONArray pts, int w, int h, float d) {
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
        p.setColor(0xFFFFFFFF);
        new Canvas(bmp).drawPath(path, p);
        return bmp;
    }
}
