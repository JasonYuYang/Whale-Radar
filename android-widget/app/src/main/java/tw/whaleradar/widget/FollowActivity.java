package tw.whaleradar.widget;

import android.app.Activity;
import android.content.Intent;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.widget.LinearLayout;
import android.widget.ScrollView;

import org.json.JSONObject;

import java.time.ZoneId;

/** 30 天個人追蹤。只有從說明頁進得來；打開時才讀檔，不在背景更新裡。內容都由 Follow 決定，這裡只排版。 */
public class FollowActivity extends Activity {
    private Words words;
    private Ui ui;
    private LinearLayout box;
    private volatile boolean gone;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        words = Words.of(getString(R.string.lang));
        ui = new Ui(this, 1.15f, 17, 24);
        getWindow().setBackgroundDrawable(new ColorDrawable(getColor(R.color.card)));
        ScrollView scroll = new ScrollView(this);
        box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        MainActivity.padForSystemBars(box, 20);
        scroll.addView(box);
        setContentView(scroll);
        ui.text(box, getString(R.string.follow_title), 26, true, R.color.ink, 8);
        ui.text(box, getString(R.string.trader_loading), 15, false, R.color.sub, 14);
        new Thread(this::load).start();
    }

    @Override
    protected void onDestroy() {
        gone = true;
        super.onDestroy();
    }

    private void load() {
        Store store = App.store(this);
        boolean reached = false;
        Boolean complete = null;
        try {
            store.saveFollow(Follow.read(Api.NET));
            reached = true;
            complete = "ok".equals(Live.alerts(Api.NET).optString("status"));
        } catch (Exception ignored) {
            // 讀不到：照已存的顯示，並寫明
        }
        Follow f = Follow.parse(store.loadFollow());
        Board board = store.view().board;
        boolean fresh = reached;
        Boolean whole = complete;
        runOnUiThread(() -> {
            if (!gone) show(f, board, fresh, whole);
        });
    }

    private void show(Follow f, Board board, boolean reached, Boolean complete) {
        ZoneId zone = ZoneId.systemDefault();
        long now = App.CLOCK.now();
        box.removeAllViews();
        ui.text(box, getString(R.string.follow_title), 26, true, R.color.ink, 8);
        if (f == null) {
            ui.text(box, getString(R.string.follow_unread), 15, false, R.color.down, 14);
            return;
        }
        ui.text(box, f.status(now, zone, words), 18, true, R.color.ink, 14);
        ui.text(box, f.data(now, reached, complete, zone, words), 13, false, R.color.sub, 4);
        int i = 0;
        for (String s : f.summary(words)) ui.text(box, s, i++ == 0 ? 17 : 14, i == 1, R.color.ink, i == 1 ? 16 : 6);
        if (!f.done()) ui.text(box, getString(R.string.follow_wait), 14, false, R.color.ink, 14);

        if (!f.people.isEmpty()) ui.heading(box, R.string.follow_people);
        for (Follow.Person p : f.people) {
            Board.Entry e = board == null ? null : board.detail(p.address);
            person(f, p, e == null ? null : e.file, zone);
        }
        ui.heading(box, R.string.follow_how_title);
        ui.text(box, getString(R.string.follow_how), 13.5f, false, R.color.sub, 0);
        ui.text(box, getString(R.string.disclaimer), 12, false, R.color.sub, 24);
    }

    private void person(Follow f, Follow.Person p, JSONObject row, ZoneId zone) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(getColor(R.color.btn));
        bg.setCornerRadius(ui.dp(14));
        card.setBackground(bg);
        card.setPadding(ui.dp(14), ui.dp(12), ui.dp(14), ui.dp(12));
        ui.text(card, p.name, 16, true, R.color.ink, 0);
        int i = 0;
        for (String s : f.about(p, row, zone, words)) ui.text(card, s, 13, false, i++ == 0 ? R.color.sub : R.color.warn, 2);
        String result = f.result(p, words);
        if (result != null) ui.text(card, result, 14, false, R.color.ink, 4);
        card.setOnClickListener(v -> startActivity(new Intent(this, TraderActivity.class)
                .putExtra(TraderActivity.EXTRA_ADDRESS, p.address).putExtra(TraderActivity.EXTRA_NAME, p.name)));
        LinearLayout.LayoutParams at = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        at.topMargin = ui.dp(8);
        box.addView(card, at);
    }
}
