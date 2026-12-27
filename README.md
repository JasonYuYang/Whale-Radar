# 大戶輪動雷達

替 Hyperliquid 帳戶評分排名，只顯示目前最強的 6 個。iPhone 和 Android 共用同一份網頁 App。

## 裝到手機

用手機開 <https://jasonyuyang.github.io/Whale-Radar/>：

- **iPhone**：Safari → 分享 → 加入主畫面
- **Android**：Chrome → ⋮ → 加到主畫面／安裝應用程式

它是點開來看的 App。要直接顯示在桌面上的小工具，用 [`prompts/home-screen-widget.md`](prompts/home-screen-widget.md) 請 Claude App 製作。

## 評分

每天一次。每項換成帳戶池內的百分位，再加權。

| 指標 | 權重 | 算法 |
|---|---|---|
| Sharpe | 35% | 每日美元盈虧，平均 ÷ 標準差 × √365 |
| 最大回撤 | 25% | 累計盈虧的最大跌幅 ÷ 淨值中位數 |
| 風控 | 25% | 實際槓桿與離強平距離，各半 |
| 賺錢天數 | 15% | 賺錢天數 ÷ 有效天數 |

- 不足 20 個有效天數，或總倉位不到淨值 10%（幾乎空倉）的帳戶不排名。
- 有帳戶讀不到時，榜單先標「暫定」並重試 10 分鐘，之後才以讀到的帳戶定案。
- 榜上的帳戶跌出前 10 才換掉。
- 用美元盈虧算 Sharpe，所以出入金不會被當成賺賠。
- 做法來自 YouTube 留言者 @LionHYE 的想法；權重與門檻是這個專案自己定的，沒有回測過（下面的回測用的是另一套較簡單的評分）。

## 自動更新

GitHub Actions 每天早上約 8:30 執行 [`update-data`](.github/workflows/update-data.yml)：

- **帳戶名單** [`pool.json`](pool.json)：滿 7 天重建一次。影片裡的 6 個帳戶固定保留，排名前 10 的也保留，其餘從公開排行榜補到 30 個（淨值超過 100 萬美元、有持倉、有 20 天資料），從賺最多到虧最多平均抽，避免只剩倖存者。
- **每日排名** [`ranking.json`](ranking.json)：給桌面小工具用。小工具只下載結果，不自己計算。`board` 是今天的 6 人；`all` 是所有排得出名次的帳戶，附評分四項的原始數字和在帳戶池內的百分位。`all` 每一項的 `info` 是跟單前要知道的事（對沖比例、浮動虧損、逆勢加倉、持倉時間、是否與別的帳戶重複等，算法在 [`src/insights.js`](src/insights.js)），讀不到就是 `null`；`consensus` 是榜上的人的方向分布；`history` 是每個帳戶最近 7 天的名次。
- 失敗就不動舊檔，隔天再試，GitHub 會寄信通知。
- 立刻更新：Actions → update-data → Run workflow。

網頁 App 會下載同一份名單，但在手機上自己排名，因為你可以增減帳戶。兩邊的計算時間不同，名次可能略有差異。

## 回測與建議

[`backtest/`](backtest/) 是可以自選日期的跟單回測：和 1,000 次隨機選人比較，列出賺賠來源、風險，以及附事實、推理和反對證據的建議。

- 資料固定在 2026-10-28 至 2026-12-27 12:00 UTC，288 個帳戶、12 檔幣，還不會自動更新。
- 結論：46 天賺 18.3%，但 7 項能判定的檢查全部沒通過；沒有任何訊號達到建議開倉的門檻。
- `node backtest/test.mjs` 核對網頁引擎和 [`study/`](study/) 的研究結果一致，並檢查沒有用到未來資料。`study/` 需要原始成交資料，平常不必執行。
- 回測用的是另一套規則和另一份名單，成績不代表首頁或小工具上的 6 人。
- 統一名單、每小時更新、公開紀錄和小工具 1.7 的規格在 [`prompts/live-suggestions.md`](prompts/live-suggestions.md)。

## 限制

- 看不到其他交易所的反向單，也不含 HIP-3 市場的倉位。
- 約 30 天的 Sharpe 雜訊很大。這是觀察名單，不是跟單系統，也不是投資建議。
- App 關著就不會更新，也不會發通知。

## 開發

```
npm ci
npx playwright install chromium webkit
npm run verify   # 型別、單元測試、iPhone 與 Android 端對端測試
npm run serve    # http://127.0.0.1:4173
```

## 部署

Settings → Pages → Source 選 GitHub Actions，再到 Actions → ci → Run workflow 跑第一次。之後推到 `main`，測試通過就會自動上線。免費方案的 Pages 需要公開 repo。

## 審查流程

用 [pstack](https://github.com/cursor/plugins/tree/main/pstack) 的 `poteto-mode` 開發，合併前跑 `interrogate`：由互相獨立的審查者嘗試弄壞這次改動，只留下能重現的問題。紀錄在 [`docs/interrogate.md`](docs/interrogate.md)。
