import assert from 'node:assert/strict';
import test from 'node:test';
import { DEFAULTS } from '../backtest/engine.js';
import { money } from '../src/core.js';
import { CHANGE_USD, against, changeText, changesFrom, clock, dayText, price, tally } from '../src/day.js';

const say = (/** @type {number} */ was, /** @type {number} */ now) => changeText({ coin: 'ETH', was, now }, money);

test('times are Taiwan time on any phone, with the date when it is not today', () => {
  const now = Date.parse('2027-01-02T17:30Z');     // 01:30 on 1/3 in Taiwan
  assert.equal(clock(Date.parse('2027-01-02T16:05Z'), now), '00:05');
  assert.equal(clock(Date.parse('2027-01-02T14:00Z'), now), '1/2 22:00');
});

test('what one account did in 24 hours', () => {
  assert.equal(say(3.73e6, 0), '平掉 ETH 多單 $373萬');
  assert.equal(say(0, -5e5), '新開 ETH 空單 $50萬');
  assert.equal(say(1.38e6, 8.27e6), 'ETH 多單由 $138萬 加到 $827萬');
  assert.equal(say(-8e6, -2e6), 'ETH 空單由 $800萬 減到 $200萬');
  assert.equal(say(100.1e6, 100.4e6), 'ETH 多單 $1.00億，加了 $30萬');
  assert.equal(say(1e6, -2e6), 'ETH 由多單 $100萬 反手成空單 $200萬');
  assert.equal(dayText([{ coin: 'ETH', was: 3.73e6, now: 0 }], { money }), '24 小時內：平掉 ETH 多單 $373萬');
  assert.match(dayText([1, 2, 3].map(() => ({ coin: 'ETH', was: 3.73e6, now: 0 })), { money }), /，另有 1 筆變動$/);
});

test('not read is never written as nothing happened', () => {
  for (const x of [null, undefined]) assert.equal(dayText(x, { money }), '24 小時內的變動讀不到');
  assert.equal(dayText([], { money, scope: '，12 檔幣' }), '24 小時內，12 檔幣沒有超過 $25萬 的變動');
  assert.equal(dayText([], { money, cut: true }), '24 小時內成交太多，變動讀不完整');
});

test('the size worth a line is the one the cards already use', () => assert.equal(CHANGE_USD, DEFAULTS.eventUsd));

test('changes from my own accounts: trades give the start, the book gives the end, and the price alone is no change', () => {
  const f = (/** @type {Record<string, any>} */ x) => ({ coin: 'ETH', side: 'B', px: '2000', time: 5, startPosition: '0', ...x });
  const eth = { coin: 'ETH', size: 3000, price: 2000 };
  // closed: no position left, valued at the last price traded
  assert.deepEqual(changesFrom([f({ side: 'A', startPosition: '1000' })], []), [{ coin: 'ETH', was: 2e6, now: 0 }]);
  // one order filled in pieces within one millisecond, returned backwards
  assert.deepEqual(changesFrom([f({ startPosition: '2000' }), f({ startPosition: '1000' })], [eth]), [{ coin: 'ETH', was: 2e6, now: 6e6 }]);
  assert.deepEqual(changesFrom([f({ side: 'A', startPosition: '2000' }), f({ side: 'A', startPosition: '3000' })], []), [{ coin: 'ETH', was: 6e6, now: 0 }]);
  // in and out again, spot, other markets and small changes say nothing
  assert.deepEqual(changesFrom([f({ startPosition: '3000' }), f({ time: 6, side: 'A', startPosition: '9000' })], [eth]), []);
  assert.deepEqual(changesFrom([f({ coin: '@107' }), f({ coin: 'PURR/USDC' }), f({ coin: 'xyz:GOLD' }), f({ startPosition: '2999' })], [eth]), []);
  assert.throws(() => changesFrom([f({ startPosition: undefined })], [eth]));
});

test('counts per coin keep the unread apart, largest first', () => {
  const t = tally([{ coins: { BTC: 5e6, ETH: -58e4 } }, { coins: { BTC: -1e6 } }, { coins: { ETH: 127, SOL: -16 } }, { coins: null }, {}]);
  assert.equal(t.unread, 2);
  assert.deepEqual(t.coins, [{ coin: 'BTC', long: 1, short: 1, longUsd: 5e6, shortUsd: 1e6 }, { coin: 'ETH', long: 0, short: 1, longUsd: 0, shortUsd: 58e4 }]);
});

test('a side never hides the largest holding against it', () => {
  assert.deepEqual(against({ VVV: 15e5, ETH: -58e4, SOL: -1e5 }, true), { coin: 'ETH', usd: -58e4 });
  assert.equal(against({ VVV: 15e5, ETH: -900 }, true), null);
  assert.equal(against(null, true), null);
});

test('prices keep the digits that matter', () => assert.deepEqual([49457.1, 22.4289, 0.54848, 0.0031604].map(price), ['49,457', '22.43', '0.5485', '0.00316']));
