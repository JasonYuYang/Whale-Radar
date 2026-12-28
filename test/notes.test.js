import { test } from 'node:test';
import assert from 'node:assert/strict';
import { sideOf, warnings } from '../src/notes.js';
import { INCOMPLETE, heldRows, parseAlerts, parseList, riskLine } from '../src/live.js';

/** @param {object} [more] @returns {any} */
const info = (more) => ({
  equity: 1e6, allTimePnl: 5e5, net: 3e6, gross: 3e6, upnlPct: 2, top: { coin: 'BTC', long: true, value: 3e6, entry: 1, hedgedPct: 0 },
  otherNotional: 0, stops: 0, trips: 30, unpaired: 0, gaps: 0, winRate: 50, profitFactor: 1, holdHours: 5, worstPct: -1, adds: 0, addsLosing: 0,
  liquidations: 0, coins: ['BTC'], longShare: 50, fillsFrom: Date.UTC(2026, 11, 1), fillsCapped: false, unread: [], sameAs: null, ranks: [], ...more,
});

test('side: the net side after longs, shorts and spot are set against each other', () => {
  assert.deepEqual(sideOf(info()), { dir: 'long', label: '偏多' });
  assert.deepEqual(sideOf(info({ net: -2e6, top: { coin: 'BTC', long: false, value: 3e6, entry: 1, hedgedPct: 0 } })), { dir: 'short', label: '偏空' });
  // the biggest position is long but the book as a whole is short: say so, do not count it as a long
  assert.deepEqual(sideOf(info({ net: -1e6 })), { dir: 'short', label: '淨空' });
  assert.deepEqual(sideOf(info({ net: 1e6, top: { coin: 'ETH', long: false, value: 2e6, entry: 1, hedgedPct: 0 } })), { dir: 'long', label: '淨多' });
  // half or more of the top position offset by spot is a hedge; under half is still a bet (the widget's 50% line)
  assert.equal(sideOf(info({ top: { coin: 'BTC', long: false, value: 3e6, entry: 1, hedgedPct: 50 } })).label, '已對沖');
  assert.equal(sideOf(info({ net: -3e6, top: { coin: 'BTC', long: false, value: 3e6, entry: 1, hedgedPct: 49 } })).label, '偏空');
  assert.equal(sideOf(info({ net: 100, gross: 4e6 })).label, '已對沖');
  assert.equal(sideOf(info({ net: 0, gross: 0, top: null })).label, '空倉');
  assert.deepEqual(sideOf(null), { dir: 'unknown', label: '方向不明' });
});

test('warnings: the same six the widget shows, most important first, none when nothing was read', () => {
  assert.deepEqual(warnings(null), []);
  assert.deepEqual(warnings(info()), []);
  const all = warnings(info({ sameAs: 2, top: { coin: 'ETH', long: false, value: 1, entry: 1, hedgedPct: 80 }, upnlPct: -12.4, liquidations: 2, adds: 10, addsLosing: 6, allTimePnl: -2.5e6 }));
  assert.deepEqual(all.map((n) => n.tag), ['同 #2', '對沖 80%', '浮虧 12%', '強平 2 次', '逆勢加倉', '歷史總虧']);
  assert.match(all[1].line, /做空 ETH/);
  assert.match(all[5].line, /−\$2\.5M/);
  assert.equal(warnings(info({ upnlPct: -9.9, adds: 9, addsLosing: 9 })).length, 0);
  assert.match(warnings(info({ liquidations: 1, fillsCapped: true }))[0].line, /^12\/1 起/);
});

const alerts = (/** @type {object} */ more) => ({ status: 'ok', goodUntil: new Date(Date.now() + 36e5).toISOString(), dataTime: '', line: { code: 'none', text: '今天沒有新的風險警示' }, ...more });

test('risk line: incomplete data comes before anything else', () => {
  const now = Date.now();
  assert.equal(riskLine(alerts({}), now).text, '今天沒有新的風險警示');
  assert.equal(riskLine(alerts({ line: { code: 'risk', text: '急跌：ETH、SOL，預期波動變大，方向不明' } }), now).code, 'risk');
  for (const a of [null, alerts({ status: 'incomplete' }), alerts({ goodUntil: new Date(now - 1).toISOString() }),
    alerts({ goodUntil: new Date(now - 1).toISOString(), line: { code: 'risk', text: '急跌：ETH，預期波動變大，方向不明' } })]) {
    assert.deepEqual(riskLine(/** @type {any} */ (a), now), { code: 'incomplete', text: INCOMPLETE });
  }
});

test('files that are not what the page expects are not used', () => {
  assert.equal(parseAlerts({ status: 'ok', line: { text: 'x' }, goodUntil: 'soon' }), null);
  assert.equal(parseList({ v: 1, rows: [] }), null);
  const row = { a: `0x${'a'.repeat(40)}`, name: 'x', place: 1, held: true, side: { dir: 'long', label: '偏多' } };
  const list = { v: 2, ready: false, pool: 59, total: 288, rows: [row] };
  assert.equal(parseList(list), list);
  assert.equal(parseList({ ...list, rows: [{ ...row, a: 'javascript:1' }] }), null);
  // before the switch the page keeps its own six
  assert.equal(heldRows(/** @type {any} */ (list)), null);
  assert.equal(heldRows(/** @type {any} */ ({ ...list, ready: true }))?.length, 1);
});
