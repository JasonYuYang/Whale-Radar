package tw.whaleradar.widget;

/** 時間來源；測試時換成假的。 */
interface Clock {
    /** 牆上時間（毫秒），拿來顯示。 */
    long now();

    /** 開機後經過的毫秒，休眠也算；拿來量經過多久。 */
    long elapsed();

    /** 這是第幾次開機；重開機後 elapsed 會歸零，靠這個分辨。 */
    long boot();
}
