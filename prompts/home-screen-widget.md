# 主畫面小工具 prompt

需要 Claude Pro、Max 或 Ultra，iOS 26.4 以上或 Android 12 以上。
在手機的 Claude App 開新對話，貼上下面整段。兩支手機各做一次，第一行只留自己的系統。

排名由 GitHub 每天算好，小工具只下載結果，再抓榜上 6 人的即時倉位。

```
幫我做一個【Android／iPhone】主畫面小工具「大戶輪動雷達」，中、大尺寸，繁體中文。
純程式抓資料和計算，不要呼叫 Claude。需要兩個網站，請向我要求權限：
raw.githubusercontent.com 和 api.hyperliquid.xyz

【自動更新】用系統允許的最短間隔在背景自動更新，不必打開 App；午夜也要重畫一次，讓昨天的時間帶上日期。

【每次更新做兩件事】
1. 下載今天的排名：
GET https://raw.githubusercontent.com/JasonYuYang/Whale-Radar/main/ranking.json
{"rankedAt":"2026-12-26T00:23:00.000Z","listDate":"2026-12-26","ranked":27,"total":30,
 "board":[{"address":"0x…","name":"0xab81","rank":1,"score":84}]}
名次、名字、分數、順序都照檔案顯示，不要自己重算或重排。

2. 對 board 裡每個地址，抓即時資料：
POST https://api.hyperliquid.xyz/info，Content-Type: application/json
- {"type":"clearinghouseState","user":地址}
  讀 assetPositions[].position 的 coin、szi、positionValue、liquidationPx（都是字串，可能是 null）
  szi 大於 0 是做多，小於 0 是做空
  現價 = positionValue ÷ |szi|
  離強平% = |現價 − liquidationPx| ÷ 現價 × 100
  只看 positionValue 達到該帳戶最大倉位 5% 的倉位，取其中最小的離強平%；都沒有就顯示「無」
- {"type":"portfolio","user":地址}
  回傳 [["day",{…}],["week",{…}],…]，取 "week" 的 pnlHistory：[[時間毫秒,"累計盈虧"],…]

【版面】白底、細線分隔、一人一行。大尺寸 6 人，中尺寸前 3 人
- 左：名次、名字；下方小字顯示價值最大的倉位「做多/做空 幣種 金額」，還有其他倉位加「+N」；
  做多綠、做空紅；沒有倉位顯示「空倉」
- 中：近 7 天盈虧曲線，最後一點 ≥ 0 用綠色，否則紅色；用簡單線條畫，不要用圖表套件
- 右：「84 分」；下方小字「離強平 X%」，低於 10% 變紅
- 頂部：標題、「HH:MM 讀到」、「M/D 排名・27/30 個帳戶」；
  M/D 用 rankedAt 換成手機當地日期，不要用 listDate（那是帳戶名單的日期）
- 右上角「↻」按鈕，夠大好按：按了立刻重做上面兩件事，期間顯示「更新中」；
  同時有兩次更新時，較早開始的不能蓋掉較晚開始的結果，全部結束才拿掉「更新中」

【不能讓舊資料看起來像新的】
- 成功讀到的資料都存起來。某個地址讀不到倉位時，那一行沿用舊資料並標「舊 M/D HH:MM」；沒有舊資料就寫「讀不到」
- 曲線讀不到時，舊曲線畫成灰色；沒有舊曲線就留空
- 「HH:MM 讀到」只在這次至少有一個地址成功時才更新；全部失敗就保留原時間並加上「更新失敗」
- 不是今天的時間都要加日期
- 排名檔讀不到就用上次存的；rankedAt 超過 36 小時，排名日期變紅並加「過期」
- 預覽可用示例數字，但要標「示例」；手機上只用真資料，不要編數字
```
