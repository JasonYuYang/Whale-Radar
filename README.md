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

- 2026-10-28 至 2026-12-27 12:00 UTC 是固定資料，288 個帳戶、12 檔幣；之後每小時增加（見下一節）。帳戶和幣是 12/27 定的，之後的資料才是真正的樣本外測試。
- 結論：46 天賺 18.3%，但 7 項能判定的檢查全部沒通過；沒有任何訊號達到建議開倉的門檻。
- `node backtest/test.mjs` 核對網頁引擎和 [`study/`](study/) 的研究結果一致，並檢查沒有用到未來資料。`study/` 需要原始成交資料，平常不必執行。
- 回測用的是另一套規則和另一份名單，成績不代表首頁或小工具上的 6 人。
- 統一名單、每小時更新、公開紀錄和小工具 1.7 的規格在 [`prompts/live-suggestions.md`](prompts/live-suggestions.md)。

## 每小時資料與公開紀錄

固定規則寫在 [`backtest/rule.json`](backtest/rule.json)，從第一天起不能改：288 個帳戶、12 檔幣，每天 14:00 UTC 用前 14 天的「每日平均報酬 ÷ 標準差」重選前 6 名，掉出前 10 才換，延遲 1 小時成交，單邊成本 6.5 bp 加資金費，每個帳戶槓桿上限 3 倍。改任何一項就是另一套規則：換一個 `id`，公開紀錄從第 1 天重新算，舊紀錄保留。測試會核對這個檔的雜湊值。

- **每小時** GitHub Action [`update-live`](.github/workflows/update-live.yml) 執行 [`scripts/update-live.js`](scripts/update-live.js)，寫到獨立分支 `live-data`（不會每小時推 `main`）。只讀公開資料，不下單，不需要金鑰。GitHub 的排程常晚好幾個小時，所以每次跑完會等到下一個小時的第 7 分，自己啟動下一次；排程只用來重新接上中斷的鏈。要停止就在 Actions 停用這個 workflow；重新啟用後手動執行一次就會接續。漏跑時，下一次會一次補齊。
- `days/YYYY-MM-DD.json`：每個已結束的小時一筆，只增加、不修改。內容是 12 檔幣的收盤價和資金費、倉位有變的帳戶與新倉位（幣數）、有變的淨值、當時讀不到的帳戶。倉位用成交紀錄重建（`startPosition` 加減 `sz`），和回測同一套定義。
- 倉位用成交重建，每次都和交易所回報的倉位比對。有些變動不會出現在成交紀錄裡（例如 TWAP 單）；任何一檔幣差超過 1% 時，這個帳戶這幾個小時標成未知，下一個小時從交易所的數字重新開始。這和原始研究的做法相同。
- `state.json`：最後一小時、各帳戶目前倉位與淨值、檔案清單，以及資料健康（讀不到的帳戶數、可評分人數、缺漏的小時、每次抽 5 個帳戶和交易所核對倉位的結果）。
- `list.json`：固定規則目前的名單，叫「測試中的名單」。`alerts.json`：目前的建議與風險，附完整推理。這兩個之後給首頁和小工具用。
- **資料不完整**：最後一小時結束後超過 3 小時沒有更新，或超過 20% 的帳戶讀不到。這時所有畫面只能寫「資料不完整，無法判斷風險」。每天的 `update-data` 會檢查 `live-data`，超過 6 小時沒更新就失敗，GitHub 會寄信。
- `record/YYYY-MM-DD.json`：**公開紀錄**，一天一個檔，寫下後不再修改。內容是固定規則的模擬組合（名單、部位、當日與累計報酬）、同一批可評分帳戶 1,000 次隨機選人、BTC、24 個起跑時刻的範圍、當天發出的每則建議和前一天建議 24 小時後的結果。這是模擬績效，不是實際交易。
- 第 1 天是每小時更新在 `main` 連續正常 24 小時之後的第一個 14:00 UTC（兩次執行間隔不超過 3 小時、沒有缺漏的小時）。原訂 2026-12-28 14:00 UTC 開始；GitHub 的排程沒有準時執行，所以在開始之前公告延後。開始日定了就不再移動，之後中斷的日子照實寫成 `missed`。之前補回來的小時標 `back`（事後補算），不列入。一天結束後 3 小時內沒寫下，就寫成 `missed`，不補數字。
- 每個紀錄檔有 GitHub 的 artifact attestation：`gh attestation verify record/2026-12-28.json --repo JasonYuYang/Whale-Radar`。它只能證明檔案是什麼時候寫的，不能證明內容正確。
- `node backtest/live.test.mjs`：把固定資料切掉最後 100 小時再用新格式接回去，結果必須相同；漏跑 5 小時後補齊必須和逐小時執行相同；同一小時重跑不會重寫；新資料這一段沒有用到未來資料。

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
