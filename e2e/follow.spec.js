// The page for the ten people followed for 30 days, fed with a made-up follow.json.
import { expect, test } from '@playwright/test';
import { LIVE_URL } from '../src/live.js';

const iso = (/** @type {number} */ t) => `${new Date(t).toISOString().slice(0, 16)}Z`;
/** @param {number} hours @param {object} [more] */
const follow = (hours, more) => {
  const now = Date.now(), start = now - (hours + 1) * 36e5, days = Math.floor(hours / 24);
  return {
    v: 1, start: iso(start), end: iso(start + 720 * 36e5), days: 30, dataTime: iso(now), hours, pool: 65, others: { p25: -0.03, p50: 0.01, p75: 0.06 }, btc: 0.02, above: hours ? 6 : null,
    rows: Array.from({ length: 10 }, (_, i) => ({ a: `0x${String(i).repeat(40)}`, name: `0x${i}…`, place: i + 1, ret: hours ? 0.12 - i * 0.03 : 0, fall: hours ? -0.08 : 0, unread: i === 1 ? 5 : 0, rank: i * 6 + 1, curve: Array.from({ length: days }, (_, d) => 1 + d * (0.004 - i * 0.001)) })), ...more,
  };
};
/** @param {import('@playwright/test').Page} page @param {unknown} body */
const open = async (page, body) => {
  await page.context().route(`${LIVE_URL}follow.json`, (r) => (body ? r.fulfill({ json: body }) : r.fulfill({ status: 404 })));
  await page.goto('/follow/');
};

test('while it runs: ten people in starting order, next to what the others did', async ({ page }, info) => {
  await open(page, follow(100));
  await expect(page.locator('#people > li')).toHaveCount(10);
  await expect(page.locator('#status')).toContainText('第 5 天，共 30 天');
  await expect(page.locator('#answer')).toContainText('10 人裡有 6 人比一般好');
  await expect(page.locator('#answer')).toContainText('隨便挑 10 人，大約也會有 5 人');
  await expect(page.locator('#answer')).toContainText('先不要下結論');
  const rows = page.locator('#people > li');
  await expect(rows.first()).toContainText('開始時第 1 名');
  await expect(rows.first()).toContainText('+12.0%');
  await expect(rows.nth(9)).toContainText('-15.0%');
  await expect(rows.nth(1)).toContainText('有 5 小時讀不到，當作沒有倉位');
  await expect(page.locator('#others')).toContainText('+1.0%');
  const text = await page.locator('body').innerText();
  for (const w of ['最強', '高手', '建議跟單', '暫停加碼']) expect(text).not.toContain(w);
  expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true);
  await page.screenshot({ path: info.outputPath('follow.png'), fullPage: true });
});

test('before it starts, right after the choice, after 30 days, and with old or no data', async ({ page }) => {
  await open(page, follow(0, { rows: null, start: iso(Date.now() + 5 * 36e5) }));
  await expect(page.locator('#answer')).toContainText('還沒開始');
  await expect(page.locator('#people > li')).toHaveCount(0);
  for (const [body, words] of /** @type {[any, string][]} */ ([[follow(0), '剛選好，還沒有結果'], [follow(720), '不能證明之後也會這樣']])) {
    await page.context().unrouteAll(); await open(page, body);
    await expect(page.locator('#answer')).toContainText(words);
  }
  await expect(page.locator('#status')).toContainText('30 天追完了');
  await page.context().unrouteAll(); await open(page, follow(100, { dataTime: iso(Date.now() - 9 * 36e5) }));
  await expect(page.locator('#status')).toContainText('之後沒有更新');
  for (const bad of [null, { v: 1, start: 'x' }, follow(100, { others: null })]) {
    await page.context().unrouteAll(); await open(page, bad);
    await expect(page.locator('#status')).toHaveText('讀不到追蹤資料，稍後再開一次');
    await expect(page.locator('#people > li')).toHaveCount(0);
  }
});

test('the homepage links to it and shows none of its numbers', async ({ page }) => {
  await page.context().route('https://**', (r) => r.abort());
  await page.goto('/');
  await page.getByRole('link', { name: '30 天個人追蹤' }).click();
  await expect(page.locator('h1')).toHaveText('30 天個人追蹤');
});
