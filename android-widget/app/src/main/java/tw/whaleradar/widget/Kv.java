package tw.whaleradar.widget;

/** 存字串的地方；手機上是 SharedPreferences，測試時是記憶體。 */
interface Kv {
    String get(String key);

    /** value 為 null 表示刪除。 */
    void put(String key, String value);
}
