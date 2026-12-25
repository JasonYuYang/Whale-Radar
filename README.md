# 大戶輪動雷達

替 Hyperliquid 帳戶評分排名，只顯示目前最強的 6 個。iPhone 和 Android 共用同一份網頁 App。

## 裝到手機

先部署（見下方），再用手機開網址：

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
- 做法來自 YouTube 留言者 @LionHYE 的想法；權重與門檻是這個專案自己定的，沒有回測過。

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

Settings → Pages → Source 選 GitHub Actions，再到 Settings → Secrets and variables → Actions → Variables 新增 `DEPLOY_PAGES` = `true`。之後推到 `main`，測試通過就會自動上線。免費方案的 Pages 需要公開 repo。

## 審查流程

用 [pstack](https://github.com/cursor/plugins/tree/main/pstack) 的 `poteto-mode` 開發，合併前跑 `interrogate`：由互相獨立的審查者嘗試弄壞這次改動，只留下能重現的問題。紀錄在 [`docs/interrogate.md`](docs/interrogate.md)。
