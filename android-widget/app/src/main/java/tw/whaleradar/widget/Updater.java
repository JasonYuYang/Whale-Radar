package tw.whaleradar.widget;

import android.content.Context;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/** 一次更新 = 下載排名 + 對每個地址抓倉位和曲線。 */
final class Updater {
    /** 辨認「這個行程」；行程被系統回收後，記憶體裡的計數會歸零。 */
    static final long PROC = System.nanoTime();
    private static final AtomicInteger RUNNING = new AtomicInteger();

    private Updater() {}

    static boolean busy() {
        return RUNNING.get() > 0;
    }

    /** 開始一次更新：領序號、顯示「更新中」。之後一定要呼叫 run()。 */
    static long begin(Context c) {
        RUNNING.incrementAndGet();
        long seq = Store.nextSeq(c);
        Render.all(c);
        return seq;
    }

    static void run(Context c, long seq) {
        try {
            fetchAndCommit(c, seq);
        } catch (Throwable ignored) {
        } finally {
            RUNNING.decrementAndGet();
            Render.all(c);
        }
    }

    private static void fetchAndCommit(Context c, long seq) throws InterruptedException {
        JSONObject ranking = null;
        try {
            ranking = Api.ranking();
        } catch (Exception ignored) {
        }
        // 排名檔讀不到就用上次存的名單
        List<String> addrs = Store.addresses(
                ranking != null ? ranking.optJSONArray("board") : Store.board(Store.load(c)));
        List<Store.Res> results = new ArrayList<>();
        if (!addrs.isEmpty()) {
            ExecutorService pool = Executors.newFixedThreadPool(6);
            for (String addr : addrs) {
                Store.Res r = new Store.Res(addr);
                results.add(r);
                pool.execute(() -> {
                    try {
                        JSONObject pos = Api.positions(addr);
                        r.posAt = System.currentTimeMillis();
                        r.pos = pos;
                    } catch (Exception ignored) {
                    }
                });
                pool.execute(() -> {
                    try {
                        org.json.JSONArray curve = Api.weekPnl(addr);
                        r.curveAt = System.currentTimeMillis();
                        r.curve = curve;
                    } catch (Exception ignored) {
                    }
                });
            }
            pool.shutdown();
            if (!pool.awaitTermination(3, TimeUnit.MINUTES)) pool.shutdownNow();
        }
        // 「讀到」的時間是最後一筆倉位真正讀到的時間，不是整次更新收尾的時間
        long readAt = 0;
        for (Store.Res r : results) {
            if (r.pos != null) readAt = Math.max(readAt, r.posAt);
        }
        Store.commit(c, seq, ranking, results, readAt);
    }
}
