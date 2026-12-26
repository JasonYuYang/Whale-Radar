# 大戶輪動雷達：Android 主畫面小工具

原生 Android App（Java、無第三方套件、Android 8 以上），提供中尺寸（前 3 人）與大尺寸（6 人）兩個主畫面小工具。

- 每 15 分鐘在背景更新（Android 允許的最短週期），午夜重畫一次。
- 每次更新讀本儲存庫 `main` 分支的 `ranking.json`，再向 `api.hyperliquid.xyz/info` 讀每個地址的倉位與近 7 天盈虧。
- 讀不到的資料沿用舊值並標「舊 M/D HH:MM」，不會讓舊資料看起來像新的。

## 安裝

把 `whale-radar-widget.apk` 傳到手機安裝（debug 簽章，需允許安裝未知來源的 App），開一次 App 後按「加入中尺寸」或「加入大尺寸」。

## 自行編譯

需要 JDK 17 以上與 Android SDK（platform 35、build-tools 35.0.0）：

```
ANDROID_HOME=/path/to/sdk ./gradlew assembleDebug
```

產物在 `app/build/outputs/apk/debug/app-debug.apk`。自行編譯的 debug 簽章與這裡附的 APK 不同，要先移除舊的才能安裝。

## 尚未驗證

沒有在實機或模擬器上跑過。排版用 Google layoutlib（Android 15 的繪製引擎）檢查過，`render-check.png` 是其中幾個狀態；背景排程、午夜鬧鐘、按鈕觸發只用模擬方式測過。
