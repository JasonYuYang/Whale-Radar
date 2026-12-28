import { expect, test } from '@playwright/test';
import { FIXED, POOL_URL } from '../src/pool.js';
import { LIVE_URL } from '../src/live.js';

const POOL = [...FIXED, ...Array.from({ length: 24 }, (_, i) => ({ address: `0x${String(i + 1).padStart(40, '0')}`, name: `測試${i + 1}` }))];
const LIST = { updatedAt: '2026-12-26', accounts: POOL };

const DAY = 864e5;

/** Fake exchange. Lower index means steadier gains, so the pool order is the expected ranking. @param {import('@playwright/test').Page} page */
async function fake(page) {
  const world = { down: false, requests: 0, failing: '', list: LIST, size: /** @type {Record<string, number>} */ ({}), live: /** @type {Record<string, unknown>} */ ({}) };
  // the hourly files: absent unless a test puts them there, so these tests never depend on the real branch
  await page.route(`${LIVE_URL}**`, (route) => { const f = world.live[route.request().url().slice(LIVE_URL.length).split('?')[0]]; return world.down ? route.abort() : f ? route.fulfill({ json: f }) : route.fulfill({ status: 404 }); });
  await page.route(POOL_URL, (route) => (world.down ? route.abort() : route.fulfill({ json: world.list })));
  await page.route('https://api.hyperliquid.xyz/info', async (route) => {
    if (world.down) return route.abort();
    world.requests++;
    const { type, user } = route.request().postDataJSON();
    if (type === world.failing) return route.fulfill({ status: 500 });
    const i = Math.max(0, POOL.findIndex((p) => p.address === user));
    const now = Date.now();
    const series = Array.from({ length: 31 }, (_, d) => [now - (30 - d) * DAY, String(d * 5000 + (d % 2) * 900 * (i + 1))]);
    const period = { pnlHistory: series, accountValueHistory: series.map(([t]) => [t, '1000000']) };
    const size = world.size[user] ?? (i % 2 ? -1000 : 1000);
    /** @type {Record<string, unknown>} */
    const bodies = {
      portfolio: [['week', period], ['month', period]],
      clearinghouseState: { assetPositions: [{ position: {
        coin: 'BTC', szi: String(size), positionValue: String(Math.abs(size) * 1000 * (i + 1)), liquidationPx: String(1000 * (i + 1) * 0.92),
        unrealizedPnl: '5000', leverage: { type: 'cross', value: 5 } } }] },
      userNonFundingLedgerUpdates: [], spotClearinghouseState: { balances: [] }, subAccounts: null,
    };
    return route.fulfill({ json: bodies[type] });
  });
  return world;
}

test('shows the six best accounts and explains a score', async ({ page }, info) => {
  await fake(page);
  await page.goto('/');
  const rows = page.locator('#board > li');
  await expect(rows).toHaveCount(6);
  await expect(rows.first()).toContainText('HYPE頭號');
  await expect(rows.first()).toContainText('8.0%');
  await expect(page.locator('#summary')).toContainText('有效帳戶 30/30');
  await page.screenshot({ path: info.outputPath('board.png') });
  await rows.first().getByRole('button').click();
  await expect(rows.first().locator('tfoot')).toContainText('30 天資料');
  await page.screenshot({ path: info.outputPath('detail.png') });
  expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true);
});

test('one refresh loads everything once and then stops', async ({ page }) => {
  const world = await fake(page);
  await page.goto('/');
  await expect(page.locator('#board > li')).toHaveCount(6);
  await page.waitForTimeout(1500);
  // 30 histories, 30 position reads, and 3 extra lookups for each of the 6 shown.
  expect(world.requests).toBe(78);
});

test('a flipped position is reported, and an outage keeps old data', async ({ page }) => {
  const world = await fake(page);
  await page.goto('/');
  await expect(page.locator('#board > li')).toHaveCount(6);
  world.size[POOL[0].address] = -1000;
  await page.getByRole('button', { name: '重新整理' }).click();
  await expect(page.locator('#board > li').first()).toContainText('反手 BTC');
  world.down = true;
  await page.getByRole('button', { name: '重新整理' }).click();
  await expect(page.locator('#notice')).toContainText('連不上 Hyperliquid');
  await expect(page.locator('#board > li')).toHaveCount(6);
});

test('accounts can be added and removed, and survive a reload', async ({ page }) => {
  await fake(page);
  await page.goto('/');
  await expect(page.locator('#board > li')).toHaveCount(6);
  await page.locator('#pool > summary').click();
  await page.getByRole('button', { name: '移除 HYPE頭號' }).click();
  await expect(page.locator('#board')).not.toContainText('HYPE頭號');
  await page.getByLabel('地址').fill(`0x${'Ab'.repeat(20)}`);
  await page.getByLabel('名字').fill('<b>新人</b>');
  await page.getByRole('button', { name: '加入' }).click();
  await expect(page.locator('#accounts')).toContainText('<b>新人</b>');
  await page.reload();
  await expect(page.locator('#accounts')).toContainText('<b>新人</b>');
  await expect(page.locator('#accounts')).not.toContainText('HYPE頭號');
});

test('first open without a network says what to do', async ({ page }) => {
  (await fake(page)).down = true;
  await page.goto('/');
  await expect(page.locator('#notice')).toContainText('請檢查網路');
});

test('hedge status is readable at 320px and focus survives a render', async ({ page }) => {
  await page.setViewportSize({ width: 320, height: 640 });
  const world = await fake(page);
  world.failing = 'subAccounts';
  await page.goto('/');
  const row = page.locator('#board > li').first().getByRole('button');
  const line = row.locator('.sub').first();
  await expect(line).toContainText('對沖不明');
  expect(await line.evaluate((el) => el.scrollWidth <= el.clientWidth)).toBe(true);
  await row.focus();
  await page.keyboard.press('Enter');
  await expect(row).toBeFocused();
  await expect(row).toHaveAttribute('aria-expanded', 'true');
  expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true);
});

test('an account removed in one tab stays removed after another tab refreshes', async ({ page, context }) => {
  await fake(page);
  await page.goto('/');
  await expect(page.locator('#board > li')).toHaveCount(6);
  const other = await context.newPage();
  await fake(other);
  await other.goto('/');
  await expect(other.locator('#status')).toContainText('讀到');
  await page.locator('#pool > summary').click();
  await page.getByRole('button', { name: '移除 麻吉' }).click();
  await expect(page.locator('#status')).toContainText('讀到');
  await other.getByRole('button', { name: '重新整理' }).click();
  await expect(other.locator('#status')).toContainText('讀到');
  await page.reload();
  await expect(page.locator('#accounts')).not.toContainText('麻吉');
});

test.describe('installed app', () => {
  test.use({ serviceWorkers: 'allow' });
  test('opens from cache when the network hangs or is gone', async ({ page, context, browserName }) => {
    test.skip(browserName !== 'chromium', 'Playwright can only intercept service worker traffic in Chromium');
    await page.goto('/');
    await page.evaluate(() => navigator.serviceWorker.ready);
    await context.route('**/*', () => {});
    await page.reload({ waitUntil: 'commit', timeout: 8000 });
    await expect(page.getByRole('heading', { name: '大戶輪動雷達' })).toBeVisible();
    await context.unroute('**/*');
    await context.setOffline(true);
    await page.reload();
    await expect(page.locator('#notice')).toContainText('請檢查網路');
  });
});

test('a new weekly list arrives by itself and keeps my own changes', async ({ page }) => {
  const world = await fake(page);
  await page.clock.install({ time: new Date('2026-12-26T08:00:00+08:00') });
  await page.goto('/');
  await expect(page.locator('#summary')).toContainText('/30');
  await page.locator('#pool > summary').click();
  await page.getByRole('button', { name: '移除 麻吉' }).click();
  await page.getByLabel('地址').fill(`0x${'ab'.repeat(20)}`);
  await page.getByLabel('名字').fill('我加的');
  await page.getByRole('button', { name: '加入' }).click();
  await page.getByLabel('地址').fill(`0x${'ef'.repeat(20)}`);
  await page.getByLabel('名字').fill('後悔加的');
  await page.getByRole('button', { name: '加入' }).click();
  await page.getByRole('button', { name: '移除 後悔加的' }).click();
  world.list = { updatedAt: '2027-01-04', accounts: [...POOL.slice(0, 29), { address: `0x${'ef'.repeat(20)}`, name: '又來了' }, { address: `0x${'cd'.repeat(20)}`, name: '新大戶' }] };
  await page.clock.fastForward('13:00:00');
  await expect(page.locator('#status')).toContainText('讀到');
  await page.getByRole('button', { name: '重新整理' }).click();
  await expect(page.locator('#list-date')).toContainText('2027-01-04');
  await expect(page.locator('#accounts')).toContainText('新大戶');
  await expect(page.locator('#accounts')).toContainText('我加的');
  await expect(page.locator('#accounts')).not.toContainText('又來了');
  await expect(page.locator('#accounts')).not.toContainText('麻吉');
  await expect(page.locator('#accounts')).not.toContainText(POOL[29].name);
});

test('old scores stay marked as old when a new list arrives', async ({ page }) => {
  const world = await fake(page);
  await page.clock.install({ time: new Date('2026-12-26T08:00:00+08:00') });
  await page.goto('/');
  await expect(page.locator('#summary')).toContainText('/30');
  world.failing = 'portfolio';
  world.list = { updatedAt: '2027-01-01', accounts: POOL.slice(0, 29) };
  await page.clock.fastForward(3 * DAY);
  await expect(page.locator('#list-date')).toContainText('2027-01-01');
  await expect(page.locator('#notice')).toContainText('分數是 12/26');
});
