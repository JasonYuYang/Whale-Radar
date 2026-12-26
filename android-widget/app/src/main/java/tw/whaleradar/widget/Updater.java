package tw.whaleradar.widget;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/** 一次更新 = 下載排名 + 對每個地址抓倉位和曲線。不依賴 Android。 */
final class Updater {
    private static final long RECENT_MS = 5 * 60 * 1000L;

    private final Store store;
    private final Api.Http http;
    private final Clock clock;
    private final Runnable redraw;

    Updater(Store store, Api.Http http, Clock clock, Runnable redraw) {
        this.store = store;
        this.http = http;
        this.clock = clock;
        this.redraw = redraw;
    }

    void redraw() {
        redraw.run();
    }

    /** 小工具被系統要求更新時，要不要順便抓一次。時鐘被往回調（差值為負）也要抓。 */
    static boolean due(long now, long lastBegin) {
        long since = now - lastBegin;
        return since < 0 || since > RECENT_MS;
    }

    /** 按下 ↻、或背景工作開始：只負責顯示「更新中」，還不領序號。回傳代號給 run()。 */
    long announce() {
        long id = store.announce();
        redraw.run();
        return id;
    }

    /** 真正去讀。回傳時已經寫入，或已經被停止（被停止的不寫入）。 */
    void run(long busyId, Store.Run run) {
        try {
            // 序號在真正開始發請求時才領：誰先開始讀，誰的資料就比較舊。已被停止的不領、也不登記
            long seq = store.begin(run, busyId);
            if (seq < 0) return;
            redraw.run();
            fetchAndCommit(run, seq);
        } catch (Throwable ignored) {
        } finally {
            // 被停止的由停止它的人決定「更新中」要不要留著（等重排）
            if (!store.stopped(run)) store.done(busyId);
            redraw.run();
        }
    }

    private void fetchAndCommit(Store.Run run, long seq) throws InterruptedException {
        JSONObject ranking = null;
        try {
            ranking = Api.timed(clock, () -> Api.ranking(http)).value;
        } catch (Exception ignored) {
        }
        // 排名檔讀不到就用上次存的名單
        List<String> addrs = Store.addresses(
                ranking != null ? ranking.optJSONArray("board") : Store.board(store.load()));
        List<Store.Res> results = new ArrayList<>();
        if (!addrs.isEmpty()) {
            ExecutorService pool = Executors.newFixedThreadPool(6);
            for (String addr : addrs) {
                Store.Res r = new Store.Res(addr);
                results.add(r);
                pool.execute(() -> {
                    if (store.stopped(run)) return;
                    try {
                        Api.Timed<JSONObject> t = Api.timed(clock, () -> Api.positions(http, addr));
                        r.posAt = t.at;
                        r.pos = t.value;
                    } catch (Exception ignored) {
                    }
                });
                pool.execute(() -> {
                    if (store.stopped(run)) return;
                    try {
                        Api.Timed<JSONArray> t = Api.timed(clock, () -> Api.weekPnl(http, addr));
                        r.curveAt = t.at;
                        r.curve = t.value;
                    } catch (Exception ignored) {
                    }
                });
            }
            pool.shutdown();
            if (!pool.awaitTermination(3, TimeUnit.MINUTES)) pool.shutdownNow();
        }
        // 超過上限還沒讀完的請求可能在這之後才回來：先照一張相，之後只用這份，
        // 「讀到」的時間和寫進去的資料才會一致
        List<Store.Res> done = new ArrayList<>();
        long readAt = 0;
        for (Store.Res r : results) {
            Store.Res copy = new Store.Res(r.addr);
            copy.pos = r.pos; // 先讀資料再讀時間：資料寫入時，時間一定已經寫好
            copy.posAt = r.posAt;
            copy.curve = r.curve;
            copy.curveAt = r.curveAt;
            done.add(copy);
            // 「讀到」的時間是最後一筆倉位的時間，不是整次更新收尾的時間
            if (copy.pos != null) readAt = Math.max(readAt, copy.posAt);
        }
        store.commit(run, seq, ranking, done, readAt);
    }
}
