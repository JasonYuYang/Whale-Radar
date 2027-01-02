// The homepage once it reads the list under test and the line about risk from the hourly files.
// The list here is made by the same function that writes list.json, from the data in this repository.
import { expect, test } from '@playwright/test';
import fs from 'node:fs';
import zlib from 'node:zlib';
import * as E from '../backtest/engine.js';
import { listNow } from '../backtest/live.js';
import { LIVE_URL } from '../src/live.js';
import { POOL_URL } from '../src/pool.js';

const NO = '資料不完整，無法判斷風險';
const QUIET = '今天沒有新的風險警示';
const read = (/** @type {string} */ f) => JSON.parse(fs.readFileSync(new URL(`../backtest/${f}`, import.meta.url), 'utf8'));
const data = read('data.json'), rule = read('rule.json');
const M = E.load(data, new Uint8Array(zlib.gunzipSync(Buffer.from(read('weights.json').gz, 'base64'))));
/** @type {{at:string, pool:number, total:number, selectedAt:number, rows:{a:string, place:number, held:boolean, lev:number|null}[]}} */
const made = listNow(M, E, rule);
const iso = (/** @type {number} */ t) => `${new Date(t).toISOString().slice(0, 16)}Z`;

/** @param {object} [more] @returns {any} */
const info = (more) => ({
  equity: 1e6, allTimePnl: 5e5, net: 3e6, gross: 3e6, upnlPct: 2, top: { coin: 'BTC', long: true, value: 3e6, entry: 1, hedgedPct: 0 },
  otherNotional: 0, stops: 0, trips: 30, unpaired: 0, gaps: 0, winRate: 50, profitFactor: 1, holdHours: 5, worstPct: -1, adds: 0, addsLosing: 0,
  liquidations: 0, coins: ['BTC'], longShare: 50, fillsFrom: 0, fillsCapped: false, unread: [], sameAs: null, ranks: [], ...more,
});
// Row 1 is long, row 2 is short overall although its biggest position is long, row 3 is hedged with a warning, row 4 was not read.
const SIDES = [{ dir: 'long', label: '偏多' }, { dir: 'short', label: '淨空' }, { dir: 'flat', label: '已對沖' }, { dir: 'unknown', label: '方向不明' }, { dir: 'long', label: '偏多' }, { dir: 'short', label: '偏空' }];
const INFO = [info(), info({ net: -1e6 }), info({ top: { coin: 'ETH', long: false, value: 3e6, entry: 1, hedgedPct: 80 }, liquidations: 2 }), null, info(), info({ net: -3e6, top: { coin: 'BTC', long: false, value: 3e6, entry: 1, hedgedPct: 0 } })];
/** @param {boolean} ready @returns {any} */
const list = (ready) => ({
  v: 2, rule: rule.id, at: made.at, dataTime: iso(Date.now() - 36e5), pool: made.pool, total: made.total, status: 'ok', ready,
  rows: made.rows.map((r, i) => ({ ...r, turn: i === 3 ? null : 0.4, turnDays: i === 3 ? null : 14, name: i === 0 ? '第一位' : `${r.a.slice(0, 6)}…${r.a.slice(-4)}`, side: SIDES[i] ?? SIDES[0], info: INFO[i] ?? null, infoAt: null })),
});
/** @param {object} [more] */
const alerts = (more) => ({ v: 1, status: 'ok', dataTime: iso(Date.now()), goodUntil: iso(Date.now() + 3 * 36e5), ifStale: NO, line: { code: 'none', text: QUIET }, cards: [], ...more });
const HELD = made.rows.filter((r) => r.held).map((r) => r.a);
const MINE = `0x${'9'.repeat(40)}`;

/** @param {import('@playwright/test').Page} page @param {Record<string, unknown>} live */
async function fake(page, live) {
  const world = { down: false, slow: 0, mute: '', live, positions: /** @type {any[]|null} */ (null), fills: /** @type {Record<string, any[]>|null} */ (null), types: /** @type {string[]} */ ([]), users: /** @type {Set<string>} */ (new Set()) };
  await page.context().route(POOL_URL, (route) => route.abort());
  await page.context().route(`${LIVE_URL}**`, (route) => {
    const f = world.live[route.request().url().slice(LIVE_URL.length).split('?')[0]];
    return world.down ? route.abort() : f ? route.fulfill({ json: f }) : route.fulfill({ status: 404 });
  });
  await page.context().route('https://api.hyperliquid.xyz/info', async (route) => {
    if (world.down) return route.abort();
    if (world.slow) await new Promise((r) => setTimeout(r, world.slow));
    const { type, user } = route.request().postDataJSON();
    if (user === world.mute) return route.abort();
    world.types.push(type); world.users.add(user);
    const now = Date.now(), n = parseInt(String(user).slice(2, 6), 16) % 7 + 1, series = Array.from({ length: 31 }, (_, d) => [now - (30 - d) * 864e5, String(d * 5000 + (d % 2) * 900 * n)]);   // steady gains with some noise, so the old page can rank them
    const period = { pnlHistory: series, accountValueHistory: series.map(([t]) => [t, '1000000']) };
    /** @type {Record<string, unknown>} */
    const bodies = {
      portfolio: [['week', period], ['month', period]],
      ...(world.fills ?? {}),
      clearinghouseState: { assetPositions: world.positions?.map((p) => ({ position: { liquidationPx: '80000', unrealizedPnl: '5000', leverage: { type: 'cross', value: 5 }, ...p } })) ?? [{ position: { coin: 'BTC', szi: '10', positionValue: '900000', liquidationPx: '80000', unrealizedPnl: '5000', leverage: { type: 'cross', value: 5 } } }] },
      userNonFundingLedgerUpdates: [], spotClearinghouseState: { balances: [] }, subAccounts: null,
    };
    return route.fulfill({ json: bodies[type] });
  });
  return world;
}
const ids = (/** @type {import('@playwright/test').Page} */ page) => page.locator('#board > li > button').evaluateAll((els) => els.map((e) => e.id.slice(4)));

test('after the switch: the six from list.json, in its order, with places and no scores', async ({ page }, testInfo) => {
  const world = await fake(page, { 'list.json': list(true), 'alerts.json': alerts() });
  await page.goto('/');
  await expect(page.locator('#board > li')).toHaveCount(6);
  expect(await ids(page)).toEqual(HELD);
  const rows = made.rows.filter((r) => r.held);
  await expect(page.locator('#board > li').first()).toContainText(`第 ${rows[0].place} 名　第一位`);
  await expect(page.locator('#summary')).toHaveText(`測試中的名單 6 人：偏多 2・偏空 2・已對沖或空倉 1・方向不明 1　${made.pool}/288 可評分`);
  await expect(page.locator('#board')).not.toContainText(/\d+ 分/);
  // a book that is short overall is counted as short even though its biggest position is long
  await expect(page.locator('#board > li').nth(1)).toContainText('淨空');
  await expect(page.locator('#board > li').nth(2)).toContainText('對沖 80%・強平 2 次');
  await expect(page.locator('#board-note')).toContainText('測試中的名單');
  // what the page answers, and that nothing is proven, come before the names
  await expect(page.locator('#about')).toHaveText('這是大戶現在的部位，不是叫你買。目前沒有證據顯示這份名單能贏過隨機選人。');
  expect(await page.evaluate(() => !!(/** @type {Node} */ (document.getElementById('about')).compareDocumentPosition(/** @type {Node} */ (document.getElementById('board'))) & Node.DOCUMENT_POSITION_FOLLOWING))).toBe(true);
  await expect(page.locator('#status')).toContainText('台灣時間');
  await page.locator('#board > li').nth(2).getByRole('button').click();
  const detail = page.locator('#board > li').nth(2).locator('.detail');
  await expect(detail).toContainText('他怎麼交易');
  await expect(detail).toContainText('這不是在賭方向');
  await expect(detail).toContainText('近 30 天被強制平倉 2 次');
  await page.locator('#board > li').nth(3).getByRole('button').click();
  await expect(page.locator('#board > li').nth(3).locator('.detail')).toContainText('不代表沒有問題');
  await page.screenshot({ path: testInfo.outputPath('list.png'), fullPage: true });
  // nothing is ranked on the phone any more: no histories are read, and only the six are asked for
  await expect.poll(() => world.types.includes('spotClearinghouseState')).toBe(true);
  expect(world.types).not.toContain('portfolio');
  expect([...world.users].sort()).toEqual([...HELD].sort());
  await page.locator('#ranking-title').click();
  await expect(page.locator('#all > li')).toHaveCount(made.rows.length + 2);
  await expect(page.locator('#ranking-title')).toHaveText('測試中的名單（到第 30 名）');
  expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true);
});

test('the distance to liquidation is never cut off, even when other markets make the label long', async ({ page }) => {
  const l = list(true);
  l.rows[0].info = info({ otherNotional: 47e4 });
  await fake(page, { 'list.json': l, 'alerts.json': alerts() });
  for (const width of [320, 360, 412]) {
    await page.setViewportSize({ width, height: 800 });
    await page.goto('/');
    const liq = page.locator('#board > li').first().locator('.right .sub').last();
    await expect(liq).toHaveText(/^主市場離強平 \d+\.\d%$/);
    // text wider or taller than its box is what the reader sees as “…”
    expect(await liq.evaluate((e) => e.scrollWidth <= e.clientWidth && getComputedStyle(e).textOverflow !== 'ellipsis'), `${width}px`).toBe(true);
    expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth), `${width}px`).toBe(true);
  }
});

test('the list says what each one did in 24 hours, the average entry, and how many more positions there are', async ({ page }, testInfo) => {
  const l = list(true); l.changeUsd = 25e4;
  Object.assign(l.rows[0], { coins: {}, changes: [{ coin: 'ETH', was: 3.73e6, now: 0 }] });
  Object.assign(l.rows[1], { coins: { BTC: 9e5 }, changes: [] });
  Object.assign(l.rows[2], { coins: null, changes: null });
  const world = await fake(page, { 'list.json': l, 'alerts.json': alerts() });
  world.positions = [{ coin: 'BTC', szi: '10', positionValue: '900000', entryPx: '49457.1' }, { coin: 'ETH', szi: '-1', positionValue: '2000', entryPx: '2100.5' }, { coin: 'SOL', szi: '1', positionValue: '100', entryPx: '95.5' }];
  await page.goto('/');
  const row = (/** @type {number} */ n) => page.locator('#board > li').nth(n);
  await expect(row(0)).toContainText('24 小時內：平掉 ETH 多單 $373萬');
  await expect(row(0)).toContainText('做多 BTC $90萬（均價 49,457），另有 2 個倉位');
  await expect(row(0)).not.toContainText('+2');
  await expect(row(1)).toContainText('24 小時內，12 檔幣沒有超過 $25萬 的變動');
  await expect(row(2)).toContainText('24 小時內的變動讀不到');
  await expect(row(3)).toContainText('24 小時內的變動讀不到');     // a file from before these fields
  await row(0).getByRole('button').click();
  await expect(row(0).locator('.detail')).toContainText('進場均價 2,101');
  await page.screenshot({ path: testInfo.outputPath('day.png'), fullPage: true });
});

test('the list down to 30th: totals, how many are on each side of each coin, and the biggest position of each', async ({ page }, testInfo) => {
  const l = list(true); l.rows.forEach((/** @type {any} */ r) => { r.coins = {}; });
  Object.assign(l.rows[7], { info: info({ top: { coin: 'VVV', long: true, value: 148e4, entry: 22.4289, hedgedPct: 0 } }), coins: { VVV: 148e4, ETH: -58e4 } });
  Object.assign(l.rows[8], { info: null, coins: { ETH: -2e6 } }); Object.assign(l.rows[9], { info: null, coins: null });
  Object.assign(l.rows[10], { info: info({ top: null, net: 0, gross: 0 }), side: SIDES[3], coins: { BTC: -9475885 } });     // traded since his details were read
  Object.assign(l.rows[11], { side: SIDES[3], coins: {} });     // his biggest position was in another market
  await fake(page, { 'list.json': l, 'alerts.json': alerts() });
  await page.goto('/');
  await page.locator('#ranking > summary').click();
  const all = page.locator('#all > li'), n = l.rows.length;
  await expect(all.nth(0)).toContainText(`合計 ${n} 人：偏多`);
  await expect(all.nth(1)).toContainText(`${n - 1} 人讀得到、1 人讀不到`);
  await expect(all.nth(1).locator('tbody tr').nth(1)).toHaveText('ETH02 人 $258萬');
  await expect(all.nth(1).locator('tbody tr').nth(2)).toHaveText('VVV1 人 $148萬0');
  await expect(all.nth(9)).toContainText('最大倉 做多 VVV $148萬（均價 22.43），也有做空 ETH $58萬');
  await expect(all.nth(10)).toContainText('最大倉 做空 ETH $200萬');
  await expect(all.nth(11)).toContainText('倉位沒讀到');
  await expect(all.nth(12)).toContainText('12 檔幣最大倉 做空 BTC $948萬');
  await expect(all.nth(13)).toContainText('12 檔幣沒有倉位，其他的沒讀到');
  await page.setViewportSize({ width: 320, height: 800 });
  expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true);
  await page.screenshot({ path: testInfo.outputPath('all.png'), fullPage: true });
});

test('times are Taiwan time even when the phone is set to another zone', async ({ browser, baseURL }) => {
  const page = await (await browser.newContext({ timezoneId: 'America/New_York', locale: 'zh-TW', serviceWorkers: 'block' })).newPage();
  await fake(page, { 'list.json': { ...list(true), at: '2026-12-31T14:00Z' }, 'alerts.json': alerts() });
  await page.goto(String(baseURL));
  await expect(page.locator('#board-note')).toContainText('12/31 22:00 由固定規則選出');
  await page.close();
});

test('我的觀察: what my own account did in 24 hours comes from its trades, and a failed read says so', async ({ page }) => {
  const world = await fake(page, { 'list.json': list(true), 'alerts.json': alerts() });
  world.fills = { userFillsByTime: [{ coin: 'ETH', side: 'A', px: '2000', sz: '1000', time: Date.now() - 36e5, startPosition: '1000' }], userTwapSliceFillsByTime: [] };
  await page.goto('/');
  await expect(page.locator('#board > li')).toHaveCount(6);
  await page.locator('#pool > summary').click();
  await page.getByLabel('地址').fill(MINE);
  await page.getByRole('button', { name: '加入' }).click();
  await expect(page.locator('#accounts')).toContainText('24 小時內：平掉 ETH 多單 $200萬');
  // the exchange drops old trades of a busy account: a full answer cannot say where the 24 hours began, so no number is made from it
  const forget = () => page.evaluate(() => { for (const k of Object.keys(localStorage)) { const s = JSON.parse(localStorage[k]); if (s.days) localStorage[k] = JSON.stringify({ ...s, days: {} }); } });
  world.fills = { ...world.fills, userFillsByTime: Array.from({ length: 2000 }, () => ({ coin: 'ETH', side: 'A', px: '2000', sz: '1', time: Date.now() - 36e5, startPosition: '1000' })) };
  await forget(); await page.reload();
  await expect(page.locator('#accounts')).toContainText('24 小時內成交太多，變動讀不完整');
  await expect(page.locator('#accounts')).not.toContainText('平掉');
  world.fills = null;
  await forget(); await page.reload();
  await expect(page.locator('#accounts')).toContainText('24 小時內的變動讀不到');
});

test('after the switch: an account I add goes under 我的觀察 with its position, and is not ranked', async ({ page }) => {
  await fake(page, { 'list.json': list(true), 'alerts.json': alerts() });
  await page.goto('/');
  await expect(page.locator('#board > li')).toHaveCount(6);
  await page.locator('#pool-title').click();
  await expect(page.locator('#pool-title')).toHaveText('我的觀察');
  await page.getByLabel('地址').fill(MINE);
  await page.getByLabel('名字').fill('我的');
  await page.getByRole('button', { name: '加入' }).click();
  await expect(page.locator('#accounts > li')).toHaveCount(1);
  await expect(page.locator('#accounts > li')).toContainText('做多 BTC');
  expect(await ids(page)).toEqual(HELD);
  await expect(page.locator('#all')).not.toContainText('我的');
});

test('before the switch: the page keeps its own six and says the backtest is about another list', async ({ page }) => {
  await fake(page, { 'list.json': list(false), 'alerts.json': alerts() });
  await page.goto('/');
  await expect(page.locator('#board > li')).toHaveCount(6);
  expect(await ids(page)).not.toEqual(HELD);
  await expect(page.locator('#board-note')).toHaveText('回測用的是另一份名單，成績不代表上面這 6 人。');
  await expect(page.locator('#risk')).toContainText(QUIET);
});

for (const [name, files, text] of /** @type {[string, Record<string, unknown>, string][]} */ ([
  ['nothing to report', { 'alerts.json': alerts() }, QUIET],
  ['a sharp fall', { 'alerts.json': alerts({ line: { code: 'risk', coins: ['ETH', 'SOL', 'BTC'], text: '急跌：ETH、SOL 等 3 檔，預期波動變大，方向不明' } }) }, '急跌：ETH、SOL 等 3 檔，預期波動變大，方向不明'],
  ['the job says the data is incomplete (21% unread)', { 'alerts.json': alerts({ status: 'incomplete', line: { code: 'incomplete', text: NO } }) }, NO],
  ['updates stopped: the file is past its time', { 'alerts.json': alerts({ goodUntil: iso(Date.now() - 2 * 36e5) }) }, NO],
  ['the files cannot be read at all', {}, NO],
])) {
  test(`risk line: ${name}`, async ({ page }) => {
    await fake(page, { 'list.json': list(true), ...files });
    await page.goto('/');
    await expect(page.locator('#risk')).toHaveText(text === NO ? NO : new RegExp(`^${text}（資料 .+）$`));
    await expect(page.locator('#risk')).toHaveAttribute('href', './backtest/#sug');
    if (text === NO) await expect(page.locator('body')).not.toContainText(QUIET);
  });
}

test('risk line: with the network gone, an old "nothing new" turns into incomplete once its time is up', async ({ page }) => {
  const world = await fake(page, { 'list.json': list(true), 'alerts.json': alerts({ goodUntil: new Date(Date.now() + 4000).toISOString() }) });
  await page.goto('/');
  await expect(page.locator('#risk')).toContainText(QUIET);
  world.down = true;
  await page.waitForTimeout(4500);
  await page.reload();
  await expect(page.locator('#risk')).toHaveText(NO);
  await expect(page.locator('body')).not.toContainText(QUIET);
  // the list stays, so the page is not empty
  await expect(page.locator('#board > li')).toHaveCount(6);
});

test('risk line: a new warning shows at once, even while the exchange is slow to answer', async ({ page }) => {
  const world = await fake(page, { 'list.json': list(true), 'alerts.json': alerts() });
  await page.goto('/');
  await expect(page.locator('#risk')).toContainText(QUIET);
  await expect(page.locator('#status')).toContainText('讀到');
  world.slow = 6000;
  world.live['alerts.json'] = alerts({ line: { code: 'risk', coins: ['BTC'], text: '急跌：BTC，預期波動變大，方向不明' } });
  await page.getByRole('button', { name: '重新整理' }).click();
  await expect(page.locator('#risk')).toContainText('急跌：BTC，預期波動變大，方向不明', { timeout: 3000 });
});

test('after the switch: adding and removing my own account keeps the positions of the six on screen', async ({ page }) => {
  const world = await fake(page, { 'list.json': list(true), 'alerts.json': alerts() });
  await page.goto('/');
  await expect(page.locator('#board > li').first()).toContainText('最大倉');
  world.down = true;
  await page.locator('#pool-title').click();
  await page.getByLabel('地址').fill(MINE);
  await page.getByRole('button', { name: '加入' }).click();
  await expect(page.locator('#accounts > li')).toHaveCount(1);
  for (let i = 0; i < 6; i++) await expect(page.locator('#board > li').nth(i)).toContainText('最大倉 做多 BTC');
});

test('after the switch: what could not be read is said, and the side is not guessed', async ({ page }) => {
  const l = list(true);
  l.rows[0].info = info({ unread: ['spot'] }); l.rows[0].side = { dir: 'unknown', label: '方向不明' }; l.rows[0].infoAt = new Date().toISOString();
  l.dataTime = iso(Date.now() - 6 * 36e5);
  await fake(page, { 'list.json': l, 'alerts.json': alerts() });
  await page.goto('/');
  await page.locator('#board > li').first().getByRole('button').click();
  await expect(page.locator('#board > li').first().locator('.detail')).toContainText('這次沒讀到：現貨（對沖、浮虧沒有檢查）');
  await expect(page.locator('#board > li').first().locator('.detail')).toContainText('方向與警示讀於');
  // a list that has not been renewed for hours is said to be old
  await expect(page.locator('#notice')).toContainText('之後還沒能更新');
});

test('after the switch: a side that counts other markets never sits beside a main-market position as if that were the whole book', async ({ page }) => {
  // the real case: net short because of a short in another market, while the only position this page reads is a long
  const l = list(true);
  l.rows[4].side = { dir: 'short', label: '偏空' }; l.rows[4].infoAt = iso(Date.now() - 36e5);
  l.rows[4].info = info({ net: -1.6e6, gross: 4.6e6, otherNotional: 3.1e6, top: { coin: 'xyz:ANT', long: false, value: 3.1e6, entry: 1, hedgedPct: 0 } });
  await fake(page, { 'list.json': l, 'alerts.json': alerts() });
  await page.goto('/');
  const row = page.locator('#board > li').nth(4);
  await expect(row).toContainText('淨空');
  await expect(row).not.toContainText('偏空');
  await expect(row).toContainText('主市場最大倉 做多 BTC');
  await expect(row).toContainText('其他市場另有 $310萬，沒有列在這裡');
  await expect(row).toContainText('主市場離強平');
  await row.getByRole('button').click();
  await expect(row.locator('.detail')).toContainText('他最大的一筆是做空 xyz:ANT $310萬');
  await expect(row.locator('.detail')).toContainText('目前倉位（只有主市場）');
  // an account with nothing elsewhere is not given the qualifier
  await expect(page.locator('#board > li').first()).not.toContainText('主市場');
});

test('after the switch: a side that was not read this hour carries its own time', async ({ page }) => {
  const l = list(true);
  l.rows.forEach((/** @type {any} */ r, /** @type {number} */ i) => { r.infoAt = iso(Date.now() - (i < 6 ? 0.9 : 20) * 36e5); });
  await fake(page, { 'list.json': l, 'alerts.json': alerts() });
  await page.goto('/');
  await expect(page.locator('#board > li').first()).toContainText('偏多');
  await expect(page.locator('#board')).not.toContainText('讀）');
  await page.locator('#ranking-title').click();
  await expect(page.locator('#all > li').nth(2)).not.toContainText('讀）');
  await expect(page.locator('#all > li').nth(8)).toContainText(/偏多（.+ 讀）/);
  await expect(page.locator('#board-note')).toContainText('不是這一小時讀的會寫出時間');
});

test('risk line: when alerts.json stops being readable, an earlier "nothing new" does not stay', async ({ page }) => {
  const world = await fake(page, { 'list.json': list(true), 'alerts.json': alerts() });
  await page.goto('/');
  await expect(page.locator('#risk')).toContainText(QUIET);
  await expect(page.locator('#status')).toContainText('讀到');
  delete world.live['alerts.json'];     // the server answers 404
  await page.getByRole('button', { name: '重新整理' }).click();
  await expect(page.locator('#risk')).toHaveText(NO);
  await expect(page.locator('#board > li')).toHaveCount(6);
});

test('with no accounts kept on this phone, the line about risk and the list are still read', async ({ page }) => {
  const world = await fake(page, { 'list.json': list(false), 'alerts.json': alerts() });
  await page.goto('/');
  await expect(page.locator('#board > li')).toHaveCount(6);
  await page.locator('#pool-title').click();
  for (let i = 0; i < 6; i++) await page.locator('#accounts button').first().click();
  await expect(page.locator('#accounts > li')).toHaveCount(0);
  world.live['alerts.json'] = alerts({ status: 'incomplete', line: { code: 'incomplete', text: NO } });
  await page.getByRole('button', { name: '重新整理' }).click();
  await expect(page.locator('#risk')).toHaveText(NO);
  world.live['list.json'] = list(true);
  await page.reload();
  await expect(page.locator('#risk')).toHaveText(NO);
  await expect(page.locator('#board > li')).toHaveCount(6);
  expect(await ids(page)).toEqual(HELD);
});

test('the page of the release before this one works with this script: the cache can pair them', async ({ page }) => {
  const old = fs.readFileSync(new URL('./fixtures/index-before-risk-line.html', import.meta.url), 'utf8');     // index.html as it was before this change
  expect(old).not.toContain('id="risk"');
  await page.route((url) => url.pathname === '/' || url.pathname === '/index.html', (route) => route.fulfill({ contentType: 'text/html', body: old }));
  await fake(page, { 'list.json': list(true), 'alerts.json': alerts() });
  await page.goto('/');
  await expect(page.locator('#risk')).toContainText(QUIET);
  await expect(page.locator('#board > li')).toHaveCount(6);
  await expect(page.locator('#pool-title')).toHaveText('我的觀察');
  await page.reload();
  await expect(page.locator('#board > li')).toHaveCount(6);
});

test('the same six in the same order on the homepage, in list.json and on the backtest page', async ({ page }) => {
  await fake(page, { 'list.json': list(true), 'alerts.json': alerts(), 'state.json': { v: 1, rule: rule.id, last: data.h0 + data.T - 1, files: [], record: { start: null, official: null, days: 0, missed: [], last: null }, health: { last: data.h0 + data.T - 1, total: 288, unread: 0, scorable: made.pool, missing: [] } } });
  await page.goto('/');
  await expect(page.locator('#board > li')).toHaveCount(6);
  const home = await ids(page);
  await page.goto('/backtest/');
  await expect(page.locator('#nowlist')).toContainText('測試中的名單', { timeout: 60_000 });
  const back = (await page.locator('#nowlist').getAttribute('data-held'))?.split(',');
  expect(home).toEqual(HELD);
  expect(back).toEqual(HELD);
  // and the simulation itself holds these six from that selection on
  const log = E.run(M, { from: rule.from, to: M.T }).log.at(-1), last = made.selectedAt - data.h0;
  if (log && log.i === last) expect(log.held.map((/** @type {number} */ j) => data.accounts[data.keep[j]]).sort()).toEqual([...HELD].sort());
});

test('wording: no screen calls anyone the best, tells anyone to copy, or tells anyone to stop adding', async ({ page }) => {
  for (const ready of [true, false]) {
    await fake(page, { 'list.json': list(ready), 'alerts.json': alerts() });
    await page.goto('/');
    await expect(page.locator('#board > li')).toHaveCount(6);
    await page.locator('#board > li').first().getByRole('button').click();
    const text = `${await page.locator('html').innerText()} ${await page.locator('meta[name=description]').getAttribute('content')}`;
    expect(text).not.toMatch(/最強|高手|建議跟單|暫停加碼/);
    expect(text).not.toMatch(/18\.[36]%/);
    await page.context().unrouteAll();
  }
});

test('risk line: a warning does not disappear when the data goes stale', async ({ page }) => {
  const line = { code: 'risk', coins: ['ETH', 'SOL', 'BTC'], text: '急跌：ETH、SOL 等 3 檔，預期波動變大，方向不明' }, dataTime = iso(Date.now() - 4 * 36e5);
  const world = await fake(page, { 'list.json': list(true), 'alerts.json': alerts({ dataTime, goodUntil: iso(Date.now() - 36e5), line }) });
  await page.goto('/');
  await expect(page.locator('#risk')).toHaveText(new RegExp(`^${NO}。最後一次警示（.+）：急跌 ETH、SOL 等 3 檔$`));
  // the job itself says incomplete: the file then carries the last warning
  world.live['alerts.json'] = alerts({ status: 'incomplete', line: { code: 'incomplete', text: NO }, lastRisk: { at: dataTime, coins: ['STRK'] } });
  await page.reload();
  await expect(page.locator('#risk')).toHaveText(new RegExp(`^${NO}。最後一次警示（.+）：急跌 STRK$`));
});

test('after the switch: a position that was not read is not shown as safe or flat', async ({ page }) => {
  const world = await fake(page, { 'list.json': list(true), 'alerts.json': alerts() });
  world.mute = HELD[0];
  await page.goto('/');
  const row = page.locator('#board > li').first();
  await expect(page.locator('#board > li').nth(1)).toContainText('最大倉 做多 BTC');
  await expect(row).toContainText('倉位沒讀到');
  await expect(row).toContainText('離強平 不明');
  await expect(row).not.toContainText('離強平 無');
});

for (const [name, more] of /** @type {[string, object][]} */ ([['more than 3 hours old', { dataTime: iso(Date.now() - 3.5 * 36e5) }], ['marked incomplete', { status: 'incomplete' }]])) {
  test(`after the switch: a list ${name} says so`, async ({ page }) => {
    await fake(page, { 'list.json': { ...list(true), ...more }, 'alerts.json': alerts() });
    await page.goto('/');
    await expect(page.locator('#notice')).toContainText('資料不完整：名單是');
  });
}
