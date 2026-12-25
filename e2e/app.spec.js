import { expect, test } from '@playwright/test';
import { DEFAULT_POOL } from '../src/pool.js';

const DAY = 864e5;

/** Fake exchange. Lower index means steadier gains, so the pool order is the expected ranking. @param {import('@playwright/test').Page} page */
async function fake(page) {
  const world = { down: false, requests: 0, size: /** @type {Record<string, number>} */ ({}) };
  await page.route('https://api.hyperliquid.xyz/info', async (route) => {
    if (world.down) return route.abort();
    world.requests++;
    const { type, user } = route.request().postDataJSON();
    const i = Math.max(0, DEFAULT_POOL.findIndex((p) => p.address === user));
    const now = Date.now();
    const series = Array.from({ length: 31 }, (_, d) => [now - (30 - d) * DAY, String(d * 5000 + (d % 2) * 900 * (i + 1))]);
    const period = { pnlHistory: series, accountValueHistory: series.map(([t]) => [t, '1000000']) };
    const size = world.size[user] ?? (i % 2 ? -100 : 100);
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
  world.size[DEFAULT_POOL[0].address] = -100;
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
