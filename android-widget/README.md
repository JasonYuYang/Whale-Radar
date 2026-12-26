# 大戶輪動雷達：Android 主畫面小工具

原生 Android App（Java、無第三方套件、Android 8 以上），提供中尺寸（前 3 人）與大尺寸（6 人）兩個主畫面小工具。

- 每 15 分鐘在背景更新（Android 允許的最短週期），午夜重畫一次。
- 每次更新讀本儲存庫 `main` 分支的 `ranking.json`，再向 `api.hyperliquid.xyz/info` 讀每個地址的倉位與近 7 天盈虧。
- 讀不到的資料沿用舊值並標「舊 M/D HH:MM」，不會讓舊資料看起來像新的。

## 安裝

把 `whale-radar-widget.apk`（1.1）傳到手機安裝（debug 簽章，需允許安裝未知來源的 App），開一次 App 後按「加入中尺寸」或「加入大尺寸」。1.1 和 1.0 用同一把金鑰簽，可以直接覆蓋安裝，已存的資料會沿用。

如果 App 的電池用量被設成「受限制」，背景更新不會執行；說明頁會顯示提示和前往設定的按鈕。

## 自行編譯與測試

需要 JDK 17 以上與 Android SDK（platform 35、build-tools 35.0.0）：

```
ANDROID_HOME=/path/to/sdk ./gradlew testDebugUnitTest assembleDebug lintDebug
```

產物在 `app/build/outputs/apk/debug/app-debug.apk`。自行編譯（包含 CI 上傳的那顆）的 debug 簽章與這裡附的 APK 不同，要先移除舊的才能安裝。

## 程式怎麼分

- 不依賴 Android、可在 JVM 上測的部分：`Api`（讀取與計算）、`Store`（儲存、序號、「更新中」）、`Updater`（一次更新）、`JobRunner`（工作的開始與停止）、`Screen`（畫面上的文字與顏色）。
- 接到手機上的部分：`App`、`Jobs`、`UpdateJob`、`EventReceiver`、`Render`、`RadarWidget`、`MainActivity`。
- 單元測試在 `app/src/test`，用假的儲存、時鐘和網路。

## 尚未驗證

沒有在實機上跑過；模擬器在沒有硬體加速的環境裡慢到系統介面沒有回應，只確認到 App 裝得上、說明頁和「加入小工具」對話框的預覽會出現，小工具沒能放上桌面。所以加入小工具、按 ↻、關掉行程、重開機後繼續更新、跨午夜，都沒有在 Android 上實測，只用單元測試（假時鐘、假網路）驗過邏輯。

排版用 Google layoutlib（Android 15 的繪製引擎）檢查過，`render-check.png` 是其中幾個狀態。
