import { test } from 'node:test';
import fs from 'node:fs';
import assert from 'node:assert/strict';
import { sideOf, unread, warnings } from '../src/notes.js';
import { emptyState, withPool } from '../src/radar.js';
import { fetchLive } from '../src/live.js';
import { INCOMPLETE, STALE_HOURS, heldRows, parseAlerts, parseList, riskLine } from '../src/live.js';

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
  // hedged means the net is small beside everything held (under a tenth); a clear net keeps its side even when the top position is offset by spot
  assert.equal(sideOf(info({ net: 100, gross: 4e6 })).label, '已對沖');
  assert.equal(sideOf(info({ net: -3.9e5, gross: 4e6, top: { coin: 'BTC', long: false, value: 3e6, entry: 1, hedgedPct: 0 } })).label, '已對沖');
  assert.equal(sideOf(info({ net: -4.1e5, gross: 4e6, top: { coin: 'BTC', long: false, value: 3e6, entry: 1, hedgedPct: 0 } })).label, '偏空');
  assert.deepEqual(sideOf(info({ net: -6.26e6, gross: 7.7e6, top: { coin: 'BTC', long: false, value: 2.7e6, entry: 1, hedgedPct: 53 } })), { dir: 'short', label: '偏空' });
  assert.deepEqual(sideOf(info({ net: 1.24e6, gross: 5.2e6, top: { coin: 'BTC', long: false, value: 2.7e6, entry: 1, hedgedPct: 53 } })), { dir: 'long', label: '淨多' });
  assert.equal(warnings(info({ net: -6.26e6, gross: 7.7e6, top: { coin: 'BTC', long: false, value: 2.7e6, entry: 1, hedgedPct: 53 } }))[0].tag, '對沖 53%');
  assert.equal(sideOf(info({ net: 0, gross: 0, top: null })).label, '空倉');
  assert.deepEqual(sideOf(null), { dir: 'unknown', label: '方向不明' });
  // spot or the other markets unread: a hedged short would look like a plain short, so no side is given
  assert.equal(sideOf(info({ net: -3e6, unread: ['spot'] })).label, '方向不明');
  assert.equal(sideOf(info({ unread: ['other'] })).dir, 'unknown');
  assert.equal(sideOf(info({ unread: ['fills'] })).label, '偏多');
  assert.equal(unread(info({ unread: ['fills', 'spot'] })), '這次沒讀到：成交紀錄（強平、加倉、持倉時間沒有檢查）、現貨（對沖、浮虧沒有檢查）。');
  assert.equal(unread(info()), '');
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
  assert.match(riskLine(alerts({}), now).text, /^今天沒有新的風險警示/);
  assert.equal(STALE_HOURS, JSON.parse(fs.readFileSync(new URL('../backtest/rule.json', import.meta.url), 'utf8')).health.staleHours);
  assert.equal(riskLine(alerts({ line: { code: 'risk', text: '急跌：ETH、SOL，預期波動變大，方向不明' } }), now).code, 'risk');
  for (const a of [null, alerts({ status: 'incomplete' }), alerts({ goodUntil: new Date(now - 1).toISOString() }),
    alerts({ goodUntil: new Date(now - 1).toISOString(), line: { code: 'risk', text: '急跌：ETH，預期波動變大，方向不明' } })]) {
    assert.deepEqual(riskLine(/** @type {any} */ (a), now), { code: 'incomplete', text: INCOMPLETE });
  }
});

test('files that are not what the page expects are not used', () => {
  assert.equal(parseAlerts({ status: 'ok', line: { text: 'x' }, goodUntil: 'soon' }), null);
  assert.equal(parseList({ v: 1, rows: [] }), null);
  const row = { a: `0x${'a'.repeat(40)}`, name: 'x', place: 1, held: true, lev: 1.2, turn: null, side: { dir: 'long', label: '偏多' }, info: null };
  const list = { v: 2, ready: false, at: '2026-12-27T14:00Z', dataTime: '2026-12-28T00:00Z', pool: 59, total: 288, rows: [row] };
  // a row without its numbers would break the page every time it draws, so the whole file is refused
  assert.equal(parseList({ ...list, rows: [{ ...row, lev: 'x' }] }), null);
  assert.equal(parseList({ ...list, dataTime: 'yesterday' }), null);
  assert.equal(parseList({ ...list, ready: 'false' }), null);
  assert.equal(parseList({ ...list, rows: [{ ...row, place: 0 }] }), null);
  assert.equal(parseList({ ...list, rows: [{ ...row, lev: -5 }] }), null);
  assert.equal(parseList({ ...list, rows: [{ ...row, infoAt: 'soon' }] }), null);
  assert.equal(parseList({ ...list, rows: [{ ...row, info: { unread: 'spot' } }] }), null);
  assert.equal(parseList({ ...list, rows: Array.from({ length: 7 }, () => row) }), null);
  assert.equal(parseList(list), list);
  assert.equal(parseList({ ...list, rows: [{ ...row, a: 'javascript:1' }] }), null);
  // before the switch the page keeps its own six
  assert.equal(heldRows(/** @type {any} */ (list)), null);
  assert.equal(heldRows(/** @type {any} */ ({ ...list, ready: true }))?.length, 1);
});

test('after the switch, editing my own accounts keeps what is known about the six', () => {
  const six = Array.from({ length: 6 }, (_, i) => `0x${String(i + 1).repeat(40)}`), mine = { address: `0x${'9'.repeat(40)}`, name: '我的' };
  const snap = { t: 1, positions: [], base: {} };
  const s = { ...emptyState(), watching: true, board: six, snapshots: Object.fromEntries(six.map((a) => [a, snap])), extras: Object.fromEntries(six.map((a) => [a, { t: 1, elsewhere: {} }])) };
  const added = withPool(s, { added: [mine] });
  assert.deepEqual(added.board, six);
  assert.deepEqual(Object.keys(added.snapshots).sort(), [...six].sort());
  assert.equal(Object.keys(added.extras).length, 6);
  const removed = withPool({ ...added, snapshots: { ...added.snapshots, [mine.address]: snap } }, { added: [], removed: [mine.address] });
  assert.deepEqual(Object.keys(removed.snapshots).sort(), [...six].sort());
});

test('alerts.json: no network keeps the copy already here; an answer that cannot be used leaves no line to trust', async (t) => {
  const good = { status: 'ok', goodUntil: '2026-12-28T06:00Z', dataTime: '2026-12-28T03:00Z', line: { code: 'none', text: '今天沒有新的風險警示' } };
  const had = { list: null, alerts: good, tried: false }, real = globalThis.fetch;
  t.after(() => { globalThis.fetch = real; });
  globalThis.fetch = async () => { throw new TypeError('offline'); };
  assert.equal((await fetchLive(had)).alerts, good);
  for (const res of [new Response('gone', { status: 404 }), new Response('<html>'), new Response('{}'), new Response(JSON.stringify({ ...good, goodUntil: undefined }))]) {
    globalThis.fetch = async () => res.clone();
    assert.equal((await fetchLive(had)).alerts, null);
  }
});
