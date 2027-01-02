// The backtest page with the hourly data in four states. Whenever the data cannot be trusted the page must say
// 「資料不完整，無法判斷風險」 and must never claim there is nothing to worry about.
import { test, expect } from '@playwright/test';

const LIVE = 'https://raw.githubusercontent.com/JasonYuYang/Whale-Radar/live-data/**';
const NO = '資料不完整，無法判斷風險';
/** @param {number} hoursAgo @param {number} unread @param {object} [record] */
const state = (hoursAgo, unread, record = { start: null, official: null, days: 0, missed: [], last: null }) => {
  const last = Math.floor(Date.now() / 36e5) - 1 - hoursAgo;
  return { v: 1, rule: 'rule-1', last, files: [], record, health: { last, total: 288, unread, scorable: 59, missing: [] } };
};
/** @param {import('@playwright/test').Page} page @param {object | null} body */
async function open(page, body) {
  await page.context().route(LIVE, (route) => (body ? route.fulfill({ json: body }) : route.abort()));
  await page.goto('/backtest/');
  await expect(page.locator('#age')).toContainText('資料截至', { timeout: 60_000 });
  await expect(page.locator('#sumline')).not.toHaveText('整理訊號中…', { timeout: 60_000 });
}

test('healthy hourly data: says it is updated every hour and how many accounts can be scored', async ({ page }) => {
  await open(page, state(0, 0));
  await expect(page.locator('#age')).toContainText('每小時更新。59/288 個帳戶資料足夠');
  await expect(page.locator('body')).not.toContainText(NO);
  await expect(page.locator('#rec')).toContainText('公開紀錄還沒開始');
  // moments are Taiwan time and say so: the fixed data ends at 12:00 UTC
  await expect(page.locator('#age')).toContainText('資料截至 2026-12-27 20:00（台灣時間）');
  await expect(page.locator('#sumline')).toContainText('2026-12-27 20:00');
  await expect(page.locator('#ah')).toHaveValue('20');
  await expect(page.locator('#cards .ends').first()).toContainText(/最晚 \d\d\/\d\d \d\d:00（台灣時間）/);
});

for (const [name, body, why] of /** @type {[string, object | null, string][]} */ ([
  ['updates stopped five hours ago', state(5, 0), '小時沒有更新'],
  ['21% of the accounts could not be read', state(0, 61), '61 個帳戶讀不到'],
  ['the hourly data cannot be reached', null, '讀不到每小時的新資料'],
])) {
  test(`${name}: the page says the data is incomplete`, async ({ page }) => {
    await open(page, body);
    await expect(page.locator('#age')).toContainText(NO);
    await expect(page.locator('#age')).toContainText(why);
    await expect(page.locator('#stale')).toContainText(NO);
    await expect(page.locator('#stale')).toContainText('不是現在的建議');
    await expect(page.locator('body')).not.toContainText('沒有新的風險警示');
    await expect(page.locator('body')).not.toContainText('每小時更新。');
  });
}

test('public record: shows the day, the three numbers, that it is simulated, and any day that was missed', async ({ page }) => {
  await open(page, state(0, 0, { start: 1441, official: 499551, days: 3, missed: ['2026-12-29'], last: { day: 3, date: '2026-12-30', rule: -0.012, random: 0.004, btc: 0.021 } }));
  const rec = page.locator('#rec');
  await expect(rec).toContainText('公開紀錄第 3 天：照規則 −1.2%，隨機選人 +0.4%，BTC +2.1%。目前不能證明有效。');
  await expect(rec).toContainText('這是模擬績效，不是實際交易');
  await expect(rec).toContainText('缺 1 天沒有在當時寫下：2026-12-29');
  await expect(rec).toContainText('只能證明是什麼時候寫的，不能證明內容正確');
});

test('new-data preset: explains that this stretch is the real test and that it is still too short', async ({ page }) => {
  await open(page, state(0, 0));
  await page.getByRole('button', { name: '12/27 之後（新資料）' }).click();
  await expect(page.locator('#note')).toContainText('這一段才是名單定好之後的測試');
  await expect(page.locator('#note')).toContainText('至少要 3 天才能算');
});

test('wording: nothing on the page calls the list the best or tells anyone to copy it', async ({ page }) => {
  await open(page, state(0, 0));
  const text = await page.locator('body').innerText();
  for (const word of ['最強', '高手', '建議跟單', '至少要 90 天']) expect(text).not.toContain(word);
  await expect(page.locator('#steps')).toContainText('大約也要 9 個月到將近 2 年');
});
