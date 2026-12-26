package tw.whaleradar.widget;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.SystemClock;
import android.provider.Settings;

/** 把不依賴 Android 的部分接到手機上：儲存、時鐘、網路、重畫。 */
final class App {
    static final Clock CLOCK = new Clock() {
        @Override
        public long now() {
            return System.currentTimeMillis();
        }

        @Override
        public long elapsed() {
            return SystemClock.elapsedRealtime();
        }

        @Override
        public long boot() {
            return bootCount;
        }
    };

    private static volatile long bootCount;
    private static Store store;
    private static Updater updater;
    private static JobRunner runner;

    private App() {}

    static synchronized Store store(Context context) {
        if (store == null) {
            SharedPreferences prefs = context.getApplicationContext().getSharedPreferences("radar", Context.MODE_PRIVATE);
            bootCount = Settings.Global.getInt(context.getContentResolver(), Settings.Global.BOOT_COUNT, 0);
            store = new Store(new Kv() {
                @Override
                public String get(String key) {
                    return prefs.getString(key, null);
                }

                @Override
                public void put(String key, String value) {
                    // commit()：行程隨時可能被關掉，寫完才算數
                    prefs.edit().putString(key, value).commit();
                }
            }, CLOCK);
        }
        return store;
    }

    static synchronized Updater updater(Context context) {
        if (updater == null) {
            Context app = context.getApplicationContext();
            updater = new Updater(store(app), Api.NET, CLOCK, () -> Render.all(app));
        }
        return updater;
    }

    static synchronized JobRunner runner(Context context) {
        if (runner == null) runner = new JobRunner(store(context), updater(context));
        return runner;
    }
}
