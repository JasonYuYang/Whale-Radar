// Six named accounts from the video, then 24 sampled on 2026-12-26 from the public
// leaderboard: equity > $1M, monthly volume $20M+ and under 150x equity, spread evenly
// from best to worst monthly P&L so that losers are in the pool too.

/** @type {{address:string, name:string}[]} */
export const DEFAULT_POOL = [
  ['0x082e843a431aef031264dc232693dd710aedca88', 'HYPE頭號'],
  ['0x218a65e21eddeece7a9df38c6bbdd89f692b7da2', 'BTC空頭'],
  ['0x5d2822d7cf7f3aeefa3b92826645b5838b75caca', 'BTC抄底'],
  ['0xeeade075ad49c18774e0aee2443633389226ec4d', 'ETH新戶'],
  ['0xf17ee7727b73d356efcca6156f96e0be27de1332', 'BTC反手'],
  ['0x020ca66c30bec2c4fe3861a94e4db4a498a35872', '麻吉'],
  ...[
    '0xe867fbdad3291530e41530301ecb77693850c78e', '0xca4903c207a0df58bf37d4bc8bbc5210726f53c8',
    '0x960b6c2c4b1498681b8422eb572a8b3a6aa3f0fc', '0x152e41f0b83e6cad4b5dc730c1d6279b7d67c9dc',
    '0xbf49647d017805fcc576ac10f33a788e636f4258', '0xae6446c95cc4e455e9cf56f28757ab728d88e81e',
    '0x7bfee91193d9df2ac0bfe90191d40f23c773c060', '0x92ae4209e3a5760903aff0c423312392eb3f86a8',
    '0x215d41b79d0aa6a8cf5f25377a88b612746af80a', '0x9c68cd0568eb47bad36ecd8090e6c1d1396a7783',
    '0xc298efc4785f2f282838924103509156c9578a9c', '0xd320d8420c35035581c754305582511bf45d099a',
    '0x692e75cb2638a36e8b4c0e9541d365a6daa384c1', '0xe16e9578b019151e2ab3e2ec0a27a84b6f5e6ab4',
    '0xe2321c8324c1da7b3ba790627d0e4ee444188a23', '0xfc079a49e371976f559bea0cd1c1f87a5f5b9464',
    '0x41f18c7d037a523d5473150276b25ddcd774d8ac', '0x8ed318c5eefd8c9b15b6ee351734c8a350b2f23a',
    '0x8fb5c6f3c336033deeedbb54ad95e96453c9eaa4', '0xd223626a37fdd7f3aa0727edebcf1b94d2e5ae69',
    '0xbbdcac586b62ca6434a0682a9fbf01627026dec4', '0x62cd732421df4824f53a59c422b519bb97e8fd51',
    '0x82b56f288a9aad6c3d60c2c290e1c4d17419d688', '0x0ad9e656d9e6211d0ea1c5462342e1fc94cc4cbf',
  ].map((a) => [a, a.slice(0, 6)]),
].map(([address, name]) => ({ address, name }));
