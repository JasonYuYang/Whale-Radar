// Six named accounts from the video, then 24 sampled on 2026-12-26 from the public
// leaderboard: equity > $1M, monthly volume $20M+ and under 150x equity, open
// positions worth at least half of equity, spread evenly from best to worst monthly P&L
// so that losers are in the pool too.

/** @type {{address:string, name:string}[]} */
export const DEFAULT_POOL = [
  ['0x082e843a431aef031264dc232693dd710aedca88', 'HYPE頭號'],
  ['0x218a65e21eddeece7a9df38c6bbdd89f692b7da2', 'BTC空頭'],
  ['0x5d2822d7cf7f3aeefa3b92826645b5838b75caca', 'BTC抄底'],
  ['0xeeade075ad49c18774e0aee2443633389226ec4d', 'ETH新戶'],
  ['0xf17ee7727b73d356efcca6156f96e0be27de1332', 'BTC反手'],
  ['0x020ca66c30bec2c4fe3861a94e4db4a498a35872', '麻吉'],
  ...[
    '0xb695651daa495f59dd2725c6fe98322d8b51a92d', '0xf02d16a272a842f8bac1d9a9e773aba1933454c6',
    '0x99466e1f59811cce3f71a8fa8bf3430ec367f6b9', '0xbcd420d13362532756c968f663f96ba95e240dd2',
    '0xdd53c5297309130ab5fe5623dc905752e3342b13', '0x8afacaa08de7189d84db9d87b9c21c2f1ac28113',
    '0x98e073b579fd483eac8f10d5bd0b32c8c3bbd7e0', '0x757df2c060ec6c7ba898fa6570aa98c1f46294ba',
    '0xab81fef97356d57cd30f8ceb15285b988682c608', '0x9a12c794fba37287b3e7c1e86149d8b79770ebad',
    '0x67fcc46ed2a63971697dad2fc7bb0091fe89e51d', '0xdcd62a213d1009992da52d8428b5562adee065b0',
    '0xe09726ff25f5001f37b15049f54116cb83d7d0fe', '0x5c1b55d30981425dbc58dda9caba0171eb44a11d',
    '0xe73fcbcf1450395bdae5eaea4201f17bdcdb5929', '0x6ea486a3426563e23023125f18867117878f0ea7',
    '0x53845d839c8c92822b784f2748c4932385617049', '0x92cbb22a9b9fc01da9914c9b39ed904dd61b859c',
    '0xacb66d1996501bcc82a0e7819c9e041599f5efbd', '0xbd108d958b14a3548f21f1773f6d447b1a3d0dca',
    '0xbbdcac586b62ca6434a0682a9fbf01627026dec4', '0xb1ec7febea4f841d525785955b7fe0e812d6e86a',
    '0xd4f0e0b9d37d0941a49710a875242e68ea453b0e', '0x939f95036d2e7b6d7419ec072bf9d967352204d2',
  ].map((a) => [a, a.slice(0, 6)]),
].map(([address, name]) => ({ address, name }));
