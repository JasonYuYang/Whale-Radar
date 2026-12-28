import assert from 'node:assert/strict';
import { test } from 'node:test';
import * as core from '../src/core.js';

const { DAY } = core;
const T0 = 1_796_000_000_000;

/** One sample a day. @param {number[]} gains */
function month(gains, equity = 1e6) {
  let pnl = 0;
  return [{ t: T0, pnl, equity }, ...gains.map((g, i) => ({ t: T0 + (i + 1) * DAY, pnl: (pnl += g), equity }))];
}
/** @param {string} coin @param {number} size @param {Partial<core.Position>} [more] */
const pos = (coin, size, more) => ({ coin, size, price: 1, value: Math.abs(size), leverage: 1, upnl: 0, liqPct: 50, ...more });
/** @param {string} address @param {number} good 0 to 1 */
const candidate = (address, good) => ({
  address, stats: { days: 30, sharpe: good, drawdown: 1 - good, consistency: good }, risk: { leverage: 1 - good, liqPct: good },
});

test('Sharpe, drawdown and win rate match a hand calculation', () => {
  // +3, -1 repeated: mean 1, squared deviations all 4, sample sd = sqrt(4*20/19).
  const s = core.computeStats(month(Array.from({ length: 20 }, (_, i) => (i % 2 ? -1000 : 3000))));
  assert.ok(s);
  assert.equal(s.days, 20);
  assert.ok(Math.abs(s.sharpe - (1 / Math.sqrt(80 / 19)) * Math.sqrt(365)) < 1e-9);
  assert.ok(Math.abs(s.drawdown - 0.1) < 1e-9);
  assert.equal(s.consistency, 50);
});

test('extra intraday samples do not change the Sharpe', () => {
  const daily = month(Array.from({ length: 25 }, (_, i) => ((i * 7) % 5) * 1000 - 1500));
  const dense = daily.flatMap((p, i) => (i > 18 ? [{ ...p, t: p.t - 8 * 36e5, pnl: p.pnl + 9999 }, p] : [p]));
  assert.equal(core.computeStats(dense)?.sharpe, core.computeStats(daily)?.sharpe);
});

test('a withdrawal does not count as a loss', () => {
  const gains = Array.from({ length: 25 }, (_, i) => (i % 3 ? 2000 : -1000));
  const plain = month(gains);
  const withdrawn = plain.map((p, i) => ({ ...p, equity: i > 20 ? 5e5 : 1e6 }));
  assert.deepEqual(core.computeStats(withdrawn), core.computeStats(plain));
});

test('a ten-day gap is dropped instead of becoming ten smooth days', () => {
  const points = month(Array.from({ length: 30 }, (_, i) => (i % 2 ? 100 : 300))).filter((_, i) => i === 0 || i > 10);
  assert.equal(core.dailyPnl(points).length, 19);
  assert.equal(core.computeStats(points), null);
});

test('days that start with an empty account do not count', () => {
  const points = month(Array(30).fill(0).map((_, i) => i)).map((p, i) => ({ ...p, equity: i < 15 ? 0 : 1e6 }));
  assert.equal(core.dailyPnl(points).length, 15);
});

test('the better account on every measure scores 100, the worst 0', () => {
  const r = core.rankPool([candidate('c', 0.1), candidate('a', 0.9), candidate('b', 0.5), { ...candidate('x', 1), stats: null }]);
  assert.deepEqual(r.map((x) => [x.address, x.rank, Math.round(x.score)]), [['a', 1, 100], ['b', 2, 50], ['c', 3, 0]]);
});

test('identical accounts get identical scores', () => {
  const r = core.rankPool(['a', 'b', 'c'].map((a) => candidate(a, 0.5)));
  assert.deepEqual(r.map((x) => x.score), [50, 50, 50]);
});

test('rotation keeps rank 10, replaces rank 11', () => {
  const ranked = core.rankPool(Array.from({ length: 12 }, (_, i) => candidate(`a${String(i + 1).padStart(2, '0')}`, 1 - i / 12)));
  const board = ['a01', 'a02', 'a03', 'a04', 'a10', 'a11'];
  assert.deepEqual(core.rotate(board, ranked), ['a01', 'a02', 'a03', 'a04', 'a05', 'a10']);
  assert.deepEqual(core.rotate([], ranked), ['a01', 'a02', 'a03', 'a04', 'a05', 'a06']);
});

test('positions from a real response', () => {
  const [p] = core.parsePositions({ assetPositions: [{ type: 'oneWay', position: {
    coin: 'HYPE', szi: '1380042.6599999999', positionValue: '96874854.6040199995', liquidationPx: '59.1824180038',
    unrealizedPnl: '43500924.5572720021', leverage: { type: 'cross', value: 5 } } }] });
  assert.equal(p.price.toFixed(3), '70.197');
  assert.equal(p.liqPct?.toFixed(1), '15.7');
});

test('dust positions do not set the liquidation distance', () => {
  assert.equal(core.nearestLiq([pos('BTC', -1000, { liqPct: 25 }), pos('ETH', 1, { liqPct: 2 })]), 25);
  assert.equal(core.nearestLiq([pos('BTC', 1000, { liqPct: null })]), null);
  assert.equal(core.nearestLiq(Array.from({ length: 21 }, (_, i) => pos(`C${i}`, 1, { liqPct: 1 }))), 1);
});

test('an account with next to no position is not ranked as safe', () => {
  assert.equal(core.computeRisk([], 1e6), null);
  assert.equal(core.computeRisk([pos('BTC', 1000)], 1e6), null);
  assert.deepEqual(core.computeRisk([pos('BTC', 2e6)], 1e6), { leverage: 2, liqPct: 50 });
  assert.deepEqual(core.rankPool([candidate('a', 0.5), { ...candidate('b', 1), risk: null }]).map((r) => r.address), ['a']);
});

test('slow buying adds up to a report', () => {
  let base = { BTC: 100 };
  const texts = [104, 108, 112, 116].flatMap((size) => {
    const r = core.describeTrades(base, [pos('BTC', size)]);
    base = /** @type {typeof base} */ (r.base);
    return r.texts;
  });
  assert.deepEqual(texts, ['加倉 BTC', '加倉 BTC']);
});

test('trade descriptions', () => {
  const before = [pos('A', 100), pos('B', 100), pos('C', 100), pos('D', 100), pos('E', 100)];
  const after = [pos('A', 110), pos('B', 90), pos('C', -100), pos('D', 104), pos('F', 1)];
  assert.deepEqual(core.describeTrades(core.sizesOf(before), after).texts.sort(), ['加倉 A', '減倉 B', '反手 C', '清倉 E', '開倉 F'].sort());
});

test('transfers: in, out, and self moves', () => {
  const me = '0xAA';
  const send = { type: 'send', usdcValue: '3000000.0', user: '0xaa', destination: '0xbb' };
  const got = core.parseTransfers([
    { time: 1, delta: send },
    { time: 2, delta: { ...send, user: '0xbb', destination: '0xaa' } },
    { time: 3, delta: { ...send, destination: '0xaa' } },
    { time: 4, delta: { type: 'deposit', usdc: '50000' } },
    { time: 5, delta: { type: 'accountClassTransfer', usdc: '50000', toPerp: true } },
  ], me);
  assert.deepEqual(got.map((e) => e.text), ['轉出 $300萬', '轉入 $300萬', '轉入 $5萬']);
});

test('hedge: opposite spot or sub-account only', () => {
  const spot = { balances: [{ coin: 'UBTC', total: '60' }, { coin: 'HYPE', total: '50' }] };
  assert.deepEqual(core.findHedges([pos('BTC', -100), pos('HYPE', 100)], core.holdingsElsewhere(spot, null)), ['BTC']);
  // under half offset is still a directional bet: the same 50% line as the widget
  assert.deepEqual(core.findHedges([pos('BTC', -100)], core.holdingsElsewhere({ balances: [{ coin: 'UBTC', total: '40' }] }, null)), []);
  const subs = [{ clearinghouseState: { assetPositions: [{ position: { coin: 'HYPE', szi: '-80', positionValue: '80', liquidationPx: null, unrealizedPnl: '0', leverage: { value: 1 } } }] } }];
  assert.deepEqual(core.findHedges([pos('HYPE', 100)], core.holdingsElsewhere({ balances: [] }, subs)), ['HYPE']);
});

test('malformed responses are rejected', () => {
  assert.throws(() => core.parsePortfolio([], 'month'));
  assert.throws(() => core.parsePortfolio([['month', { pnlHistory: [[1, 'x']], accountValueHistory: [[1, '1']] }]], 'month'));
  assert.throws(() => core.parsePositions({ error: 'busy' }));
});
