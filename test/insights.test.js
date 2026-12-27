import assert from 'node:assert/strict';
import { test } from 'node:test';
import { consensusOf, duplicates, history, insightOf, tripsOf } from '../src/insights.js';

const H = 36e5;
const ME = '0xme';
/** @param {number} t hours @param {string} coin @param {'B'|'A'} side @param {number} px @param {number} sz @param {number} start @param {string} dir @param {number} [pnl] @param {object} [more] */
const fill = (t, coin, side, px, sz, start, dir, pnl = 0, more = {}) => ({ time: t * H, coin, side, px: String(px), sz: String(sz), startPosition: String(start), dir, closedPnl: String(pnl), fee: '1', tid: t, ...more });

test('a round trip runs from flat to flat; holding time and P&L after fees', () => {
  const r = tripsOf([
    fill(0, 'BTC', 'B', 100, 1, 0, 'Open Long'),
    fill(2, 'BTC', 'B', 90, 1, 1, 'Open Long'),
    fill(10, 'BTC', 'A', 110, 2, 2, 'Close Long', 30),
  ], ME);
  assert.deepEqual(r.trips, [{ coin: 'BTC', hours: 10, pnl: 27 }]);
  assert.equal(r.adds, 1);
  assert.equal(r.addsLosing, 1, 'bought lower than the average entry');
  assert.equal(r.longShare, 1);
});

test('adding to a winner is not averaging down; shorts are judged the other way round', () => {
  const r = tripsOf([
    fill(0, 'ETH', 'B', 100, 1, 0, 'Open Long'),
    fill(1, 'ETH', 'B', 120, 1, 1, 'Open Long'),
    fill(2, 'SOL', 'A', 50, 1, 0, 'Open Short'),
    fill(3, 'SOL', 'A', 60, 1, -1, 'Open Short'),
    fill(4, 'SOL', 'A', 40, 1, -2, 'Open Short'),
  ], ME);
  assert.equal(r.adds, 3);
  assert.equal(r.addsLosing, 1, 'only the short added at a higher price');
  assert.equal(r.trips.length, 0, 'nothing was closed');
});

test('an order filled in pieces is one add; a liquidation in several fills is one event', () => {
  const r = tripsOf([
    fill(0, 'BTC', 'B', 100, 1, 0, 'Open Long', 0, { oid: 1 }),
    fill(0.1, 'BTC', 'B', 99, 1, 1, 'Open Long', 0, { oid: 1 }),
    fill(5, 'BTC', 'B', 95, 1, 2, 'Open Long', 0, { oid: 2 }),
    fill(5.1, 'BTC', 'B', 94, 1, 3, 'Open Long', 0, { oid: 2 }),
    fill(9, 'BTC', 'A', 80, 2, 4, 'Close Long', -30, { oid: 3, liquidation: { liquidatedUser: ME } }),
    fill(9.01, 'BTC', 'A', 79, 2, 2, 'Close Long', -30, { oid: 4, liquidation: { liquidatedUser: ME } }),
    fill(9.02, 'ETH', 'B', 10, 1, 0, 'Open Long', 0, { oid: 5 }),
  ], ME);
  assert.equal(r.adds, 1, 'the first order is the entry, the second is the add');
  assert.equal(r.addsLosing, 1);
  assert.equal(r.liquidations, 1);
});

test('fills missing in the middle (TWAP) do not become trips, holding times or adds', () => {
  const r = tripsOf([
    fill(0, 'HYPE', 'B', 60, 10, 0, 'Open Long', 0, { oid: 1 }),
    fill(1, 'HYPE', 'A', 61, 10, 10, 'Close Long', 10, { oid: 2 }),
    // opened by TWAP, unseen: the next fill starts from 50 although the coin was flat
    fill(30, 'HYPE', 'B', 55, 5, 50, 'Open Long', 0, { oid: 3 }),
    fill(31, 'HYPE', 'A', 50, 55, 55, 'Close Long', -400, { oid: 4 }),
    // closed by TWAP, unseen: tracked 20 but the next fill starts flat
    fill(40, 'BTC', 'B', 100, 20, 0, 'Open Long', 0, { oid: 5 }),
    fill(50, 'BTC', 'B', 100, 1, 0, 'Open Long', 0, { oid: 6 }),
    fill(52, 'BTC', 'A', 101, 1, 1, 'Close Long', 1, { oid: 7 }),
  ], ME);
  assert.equal(r.gaps, 2);
  assert.deepEqual(r.trips.map((t) => [t.coin, t.hours]), [['HYPE', 1], ['BTC', 2]]);
  assert.equal(r.adds, 0, 'the fill after the break is not an add: its entry is unknown');
});

test('a position already open at the first fill is not counted as a trip', () => {
  const r = tripsOf([
    fill(5, 'BTC', 'A', 100, 3, 3, 'Close Long', 50),
    fill(6, 'BTC', 'B', 100, 1, 0, 'Open Long'),
    fill(8, 'BTC', 'A', 99, 1, 1, 'Close Long', -1),
  ], ME);
  assert.equal(r.unpaired, 1);
  assert.deepEqual(r.trips, [{ coin: 'BTC', hours: 2, pnl: -3 }]);
});

test('a flip closes one trip and opens the next', () => {
  const r = tripsOf([
    fill(0, 'BTC', 'B', 100, 1, 0, 'Open Long'),
    fill(4, 'BTC', 'A', 110, 3, 1, 'Long > Short', 10),
    fill(9, 'BTC', 'B', 100, 2, -2, 'Close Short', 20),
  ], ME);
  assert.deepEqual(r.trips.map((t) => t.hours), [4, 5]);
});

test('liquidations count only when this account was the one liquidated; spot fills are ignored', () => {
  const r = tripsOf([
    fill(0, 'BTC', 'B', 100, 1, 0, 'Open Long'),
    fill(1, 'BTC', 'A', 80, 1, 1, 'Close Long', -20, { liquidation: { liquidatedUser: '0xME' } }),
    fill(2, 'ETH', 'B', 100, 1, 0, 'Open Long', 0, { liquidation: { liquidatedUser: '0xother' } }),
    fill(3, 'HYPE', 'B', 60, 10, 0, 'Buy'),
  ], ME);
  assert.equal(r.liquidations, 1);
  assert.deepEqual(r.coins, ['BTC', 'ETH']);
});

/** @param {string} coin @param {number} size @param {number} value @param {number} upnl */
const pos = (coin, size, value, upnl) => ({ coin, size, value, price: value / Math.abs(size), leverage: 5, upnl, liqPct: 50 });
const base = { address: ME, other: null, entries: { HYPE: 59 }, spot: null, orders: null, fills: null, fillsCapped: false, equity: 1000, allTimePnl: -5 };

test('a short covered by spot of the same coin is reported as hedged', () => {
  const i = insightOf({ ...base, positions: [pos('HYPE', -100, 6000, -140)], spot: { balances: [{ coin: 'HYPE', total: '95' }, { coin: 'USDC', total: '9' }] } });
  assert.deepEqual(i.top, { coin: 'HYPE', long: false, value: 6000, entry: 59, hedgedPct: 95 });
  assert.equal(i.upnlPct, -0.7, 'the loss on the offset part is not a loss');
  assert.equal(i.net, -300, 'only the part spot does not offset counts as a bet');
});

test('spot does not hedge a long, and wrapped spot counts as the coin', () => {
  assert.equal(insightOf({ ...base, positions: [pos('HYPE', 100, 6000, 0)], spot: { balances: [{ coin: 'HYPE', total: '95' }] } }).top?.hedgedPct, 0);
  assert.equal(insightOf({ ...base, positions: [pos('BTC', -2, 6000, 0)], spot: { balances: [{ coin: 'UBTC', total: '1' }] } }).top?.hedgedPct, 50);
});

test('positions on the other market count towards net, gross and the top position', () => {
  const i = insightOf({ ...base, positions: [pos('BTC', -1, 500, 0)], other: [pos('xyz:SP500', 2, 900, 10)] });
  assert.equal(i.gross, 1400);
  assert.equal(i.net, 400);
  assert.equal(i.top?.coin, 'xyz:SP500');
  assert.equal(i.otherNotional, 900);
});

test('no win rate below 20 round trips; only stop orders count as stops', () => {
  const few = Array.from({ length: 19 }, (_, k) => [fill(k * 2, 'BTC', 'B', 100, 1, 0, 'Open Long'), fill(k * 2 + 1, 'BTC', 'A', 101, 1, 1, 'Close Long', 3)]).flat();
  const a = insightOf({ ...base, positions: [], fills: few, orders: [{ isTrigger: true, orderType: 'Take Profit Market' }, { isTrigger: false, orderType: 'Limit' }] });
  assert.equal(a.trips, 19);
  assert.equal(a.winRate, null);
  assert.equal(a.stops, 0);
  const more = [...few, fill(100, 'BTC', 'B', 100, 1, 0, 'Open Long'), fill(104, 'BTC', 'A', 50, 1, 1, 'Close Long', -50)];
  const b = insightOf({ ...base, positions: [], fills: more, orders: [{ isTrigger: true, orderType: 'Stop Market' }] });
  assert.equal(b.winRate, 95);
  assert.equal(b.profitFactor, 0.37, 'gains 19 x (3 - 2 fees) over a loss of 50 + 2 fees');
  assert.equal(b.worstPct, -5.2);
  assert.equal(b.holdHours, 1);
  assert.equal(b.stops, 1);
});

test('what could not be read is null and named, never a zero', () => {
  const i = insightOf({ ...base, positions: [pos('BTC', -1, 500, -100)], equity: null, allTimePnl: null });
  assert.deepEqual(i.unread, ['fills', 'spot', 'other', 'orders', 'equity']);
  for (const k of ['equity', 'upnlPct', 'stops', 'holdHours', 'fillsFrom', 'trips', 'adds', 'addsLosing', 'liquidations', 'gaps', 'unpaired', 'otherNotional', 'winRate']) {
    assert.equal(/** @type {any} */ (i)[k], null, k);
  }
  assert.equal(i.top?.hedgedPct, null);
  const read = insightOf({ ...base, positions: [pos('BTC', -1, 500, -100)], other: [], spot: { balances: [] }, orders: [], fills: [] });
  assert.deepEqual(read.unread, []);
  assert.deepEqual([read.trips, read.adds, read.liquidations, read.otherNotional, read.stops, read.top?.hedgedPct, read.upnlPct], [0, 0, 0, 0, 0, 0, -10]);
});

test('accounts with the same sizes in two coins are flagged as one operator', () => {
  const d = duplicates([
    { rank: 1, sizes: { BTC: -3, 'xyz:SP500': 59.5, ETH: 1 } },
    { rank: 2, sizes: { BTC: -3, ETH: 2 } },
    { rank: 4, sizes: { BTC: -3, 'xyz:SP500': 59.5 } },
    { rank: 5, sizes: { 'xyz:SP500': 59.5, BTC: -3 } },
  ]);
  assert.deepEqual([...d], [[4, 1], [5, 1]]);
});

test('consensus counts sides and the most common top position; copies and unread accounts are set apart', () => {
  /** @param {number} rank @param {number} net @param {string|null} coin @param {boolean} long @param {number|null} [sameAs] */
  const m = (rank, net, coin, long, sameAs = null) => ({ rank, info: { ...insightOf({ ...base, positions: [] }), net, top: coin ? { coin, long, value: 1, entry: 1, hedgedPct: 0 } : null, sameAs } });
  const c = consensusOf([m(1, -5, 'BTC', false), m(2, -1, 'HYPE', false), m(3, 2, 'HYPE', true), m(4, -9, 'BTC', false, 1), m(5, 0, null, false), m(8, -3, 'BTC', false, 7), { rank: 9, info: null }]);
  assert.deepEqual(c, { size: 7, long: 1, short: 3, copies: 1, unread: 1, coin: 'BTC', coinLong: false, coinCount: 2 });
});

test('rank history keeps one entry per Taipei day and the last seven', () => {
  const day = (/** @type {number} */ d) => Date.UTC(2027, 0, d, 1);
  /** @type {Record<string, {d:string, r:number}[]>} */
  let h = {};
  for (let d = 1; d <= 9; d++) h = history(h, [{ address: 'a', rank: d }], day(d));
  h = history(h, [{ address: 'a', rank: 99 }], day(9) + H);
  assert.deepEqual(h.a.map((x) => x.r), [3, 4, 5, 6, 7, 8, 99]);
  assert.deepEqual(Object.keys(history(h, [{ address: 'b', rank: 1 }], day(10))), ['b'], 'accounts that left the list are dropped');
});
