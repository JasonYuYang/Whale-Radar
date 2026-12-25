# 主畫面小工具 prompt

需要 Claude Pro、Max 或 Ultra，iOS 26.4 以上或 Android 12 以上。
在手機的 Claude App 開新對話，貼上下面整段。兩支手機各做一次，第一行選自己的系統。

```
幫我做一個【iPhone／Android】主畫面小工具「大戶輪動雷達」，中、大尺寸，繁體中文。
純程式計算，不要呼叫 Claude。

【帳戶】放成好修改的清單：
0x082e843a431aef031264dc232693dd710aedca88 HYPE頭號
0x218a65e21eddeece7a9df38c6bbdd89f692b7da2 BTC空頭
0x5d2822d7cf7f3aeefa3b92826645b5838b75caca BTC抄底
0xeeade075ad49c18774e0aee2443633389226ec4d ETH新戶
0xf17ee7727b73d356efcca6156f96e0be27de1332 BTC反手
0x020ca66c30bec2c4fe3861a94e4db4a498a35872 麻吉
0xb695651daa495f59dd2725c6fe98322d8b51a92d
0xf02d16a272a842f8bac1d9a9e773aba1933454c6
0x99466e1f59811cce3f71a8fa8bf3430ec367f6b9
0xbcd420d13362532756c968f663f96ba95e240dd2
0xdd53c5297309130ab5fe5623dc905752e3342b13
0x8afacaa08de7189d84db9d87b9c21c2f1ac28113
0x98e073b579fd483eac8f10d5bd0b32c8c3bbd7e0
0x757df2c060ec6c7ba898fa6570aa98c1f46294ba
0xab81fef97356d57cd30f8ceb15285b988682c608
0x9a12c794fba37287b3e7c1e86149d8b79770ebad
0x67fcc46ed2a63971697dad2fc7bb0091fe89e51d
0xdcd62a213d1009992da52d8428b5562adee065b0
0xe09726ff25f5001f37b15049f54116cb83d7d0fe
0x5c1b55d30981425dbc58dda9caba0171eb44a11d
0xe73fcbcf1450395bdae5eaea4201f17bdcdb5929
0x6ea486a3426563e23023125f18867117878f0ea7
0x53845d839c8c92822b784f2748c4932385617049
0x92cbb22a9b9fc01da9914c9b39ed904dd61b859c
0xacb66d1996501bcc82a0e7819c9e041599f5efbd
0xbd108d958b14a3548f21f1773f6d447b1a3d0dca
0xbbdcac586b62ca6434a0682a9fbf01627026dec4
0xb1ec7febea4f841d525785955b7fe0e812d6e86a
0xd4f0e0b9d37d0941a49710a875242e68ea453b0e
0x939f95036d2e7b6d7419ec072bf9d967352204d2
（沒有名字的用地址前 6 碼）

【資料】POST https://api.hyperliquid.xyz/info（公開、免金鑰），向我要求網站權限
- {"type":"portfolio","user":地址}：用 "month"，不要用 "perpMonth"，後者漏算現貨帳戶的錢
- {"type":"clearinghouseState","user":地址}：倉位
- portfolio 每次更新只抓 5 個帳戶並快取，輪流更新

【評分】每天一次，每項換成池內百分位 0–100
- 資料點間隔不固定：從最後一點往回每 24 小時切一天，
  兩端 13 小時內沒有資料點就丟掉那天；當天起始淨值低於 1 萬美元也丟掉
- 不足 20 天標「資料不足」，總倉位低於淨值 10% 標「幾乎空倉」，兩者都不排名
- Sharpe 35%：每日美元盈虧的 平均 ÷ 樣本標準差 × √365
- 最大回撤 25%：累計盈虧從高點到低點的最大跌幅 ÷ 淨值中位數，越小越好
- 風控 25%：總倉位 ÷ 淨值（越低越好）與離強平百分比（越遠越好）各半
- 賺錢天數比例 15%
- 顯示前 6 名；已在榜上的，跌出前 10 才換掉

【版面】白底、細線分隔、一人一行
- 左：名次、名字，下方「做多/做空 幣種 倉位」，做多綠、做空紅
- 中：近 7 天盈虧曲線，賺綠虧紅，用輕量的線條畫，不要用圖表元件
- 右：分數，下方「離強平 X%」，低於 10% 變紅
- 頂部：讀取時間、有效帳戶數；少於 15 個時標「樣本太少」
- 右上角放「↻」重新整理按鈕，至少 44×44，按了立刻重抓榜上 6 人的倉位並更新讀取時間；
  更新中顯示「更新中」，失敗就保留舊資料並標「更新失敗」；按按鈕不重算每日排名

預覽可用示例並標「示例」。手機上只用真資料，讀不到就寫「讀不到」。
```
