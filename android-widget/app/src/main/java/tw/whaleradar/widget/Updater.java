package tw.whaleradar.widget;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

/** 一次更新 = 下載每小時的兩個檔和排名 + 對每個地址抓倉位和曲線。不依賴 Android。 */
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

    /** 哪些事件要重新讀一次（其餘只重畫）：按 ↻、時鐘被改（往回調時原本的排程不會跑）。 */
    static boolean startsUpdate(String action) {
        return "tw.whaleradar.widget.REFRESH".equals(action) || "android.intent.action.TIME_SET".equals(action);
    }

    /**
     * 不排背景工作，現在就讀，最多等 ms（背景受限制時用：工作和鬧鐘都不會執行）。
     * 回傳時畫面上一定沒有這一筆「更新中」：讀完了，或是放棄並標成「更新失敗」。
     *
     * @return 有沒有在時間內讀完
     */
    boolean runWithin(long ms) {
        Store.Run run = new Store.Run();
        long busyId = -1;
        boolean finished = false;
        try {
            busyId = store.announce(ms + 2_000);
            redraw.run();
            long id = busyId;
            Thread t = new Thread(() -> run(id, run));
            t.start();
            t.join(ms);
            finished = !t.isAlive();
        } catch (InterruptedException ignored) {
        } finally {
            if (!finished) {
                // 之後才回來的結果不可以再寫入
                store.stop(run);
                if (busyId >= 0) store.abandon(busyId);
            }
            redraw.run();
        }
        return finished;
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

    /** 一次更新的三段：每小時的兩個檔、要讀誰、每個人的倉位和曲線；最後一起寫入。 */
    private void fetchAndCommit(Store.Run run, long seq) throws InterruptedException {
        Hourly hourly = readHourly(run);
        JSONObject list = hourly.list;
        // 名單切換之後不再讀排名檔，畫面上的人來自 list.json；排名檔讀不到就用上次存的
        Board board = store.boardFor(seq, list);
        JSONObject ranking = null;
        if (board == null || board.source == Board.Source.RANKING) {
            ranking = read(() -> Api.ranking(http));
            if (ranking != null) board = Board.ofRanking(ranking);
        }
        List<Store.Res> results = readAccounts(run, board == null ? new ArrayList<>() : board.addresses());
        // 「讀到」的時間是最後一筆倉位的時間，不是整次更新收尾的時間
        long readAt = 0;
        for (Store.Res r : results) {
            if (r.pos != null) readAt = Math.max(readAt, r.posAt);
        }
        // 兩個檔是整次更新最先送出的請求：網路剛恢復時它們最容易落空，後面的倉位卻讀得到。
        // 那一行這次沒讀到、而網路其實是通的，就再讀一次，不讓它白白舊到下一次更新
        if (!hourly.alertsRead && readAt > 0) store.saveAlerts(run, read(() -> Live.alerts(http)));
        store.commit(run, seq, list, ranking, results, readAt);
    }

    /** 每小時的兩個檔這次讀到了什麼。 */
    private static final class Hourly {
        /** 這次讀到的 list.json；讀不到是 null。它和倉位一起寫入（見 Store.commit）。 */
        final JSONObject list;
        /** alerts.json 這次有沒有讀到（讀到的已經存好了）。 */
        final boolean alertsRead;

        Hourly(JSONObject list, boolean alertsRead) {
            this.list = list;
            this.alertsRead = alertsRead;
        }
    }

    /**
     * 每小時的兩個檔同時讀、各讀各的：哪一個讀不到就保留舊的並標成舊的，不影響另一個。
     * 那一行風險讀到就先存、先畫，不等交易所：交易所最慢的時候正是最需要它的時候。
     */
    private Hourly readHourly(Store.Run run) throws InterruptedException {
        ExecutorService pool = Executors.newFixedThreadPool(2);
        Future<JSONObject> list = pool.submit(() -> read(() -> Live.list(http)));
        Future<JSONObject> alerts = pool.submit(() -> read(() -> Live.alerts(http)));
        pool.shutdown();
        JSONObject a = got(alerts);
        store.saveAlerts(run, a);
        redraw.run();
        return new Hourly(got(list), a != null);
    }

    /** 讀不到（連不上、格式不對、花太久）一律是 null。 */
    private JSONObject read(Api.Call<JSONObject> call) {
        try {
            return Api.timed(clock, call).value;
        } catch (Exception e) {
            return null;
        }
    }

    private static JSONObject got(Future<JSONObject> f) throws InterruptedException {
        try {
            return f.get();
        } catch (ExecutionException e) {
            return null;
        }
    }

    /**
     * 每個地址的倉位和曲線，最多 6 個請求同時進行。
     * 超過上限還沒讀完的請求可能在這之後才回來：回傳的是照下來的一份，之後只用這份，
     * 「讀到」的時間和寫進去的資料才會一致。
     */
    private List<Store.Res> readAccounts(Store.Run run, List<String> addrs) throws InterruptedException {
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
                        r.posStarted = t.started;
                        r.pos = t.value;
                    } catch (Exception ignored) {
                    }
                });
                pool.execute(() -> {
                    if (store.stopped(run)) return;
                    try {
                        Api.Timed<JSONArray> t = Api.timed(clock, () -> Api.weekPnl(http, addr));
                        r.curveAt = t.at;
                        r.curveStarted = t.started;
                        r.curve = t.value;
                    } catch (Exception ignored) {
                    }
                });
            }
            pool.shutdown();
            if (!pool.awaitTermination(3, TimeUnit.MINUTES)) pool.shutdownNow();
        }
        List<Store.Res> done = new ArrayList<>();
        for (Store.Res r : results) {
            Store.Res copy = new Store.Res(r.addr);
            copy.pos = r.pos; // 先讀資料再讀時間：資料寫入時，時間一定已經寫好
            copy.posAt = r.posAt;
            copy.posStarted = r.posStarted;
            copy.curve = r.curve;
            copy.curveAt = r.curveAt;
            copy.curveStarted = r.curveStarted;
            done.add(copy);
        }
        return done;
    }
}
