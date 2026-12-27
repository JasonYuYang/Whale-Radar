import assert from 'node:assert/strict';
import { afterEach, beforeEach, mock, test } from 'node:test';
import { DAY } from '../src/core.js';
import { FIXED } from '../src/pool.js';
import { POOL_SIZE, buildPool, candidates } from '../scripts/update-pool.js';
import { buildRanking } from '../scripts/update-ranking.js';

/** @param {number} i */
const addr = (i) => `0x${String(i).padStart(40, '0')}`;
/** @param {number} i @param {object} [more] */
const row = (i, more) => ({ ethAddress: addr(i), accountValue: '2000000', windowPerformances: [['week', { vlm: '5000000', pnl: '0' }], ['month', { vlm: '50000000', pnl: String(10_000 - i) }]], ...more });
const board = { leaderboardRows: Array.from({ length: 200 }, (_, i) => row(1000 + i)) };
const current = [...FIXED, ...Array.from({ length: 24 }, (_, i) => ({ address: addr(i + 1), name: `n${i + 1}` }))];

let down = false;
/** @type {Set<string>} */
let broken;
/** @type {Set<string>} */
let empty;
/** @type {Set<string>} */
let young;
let clock = Date.UTC(2027, 0, 1);

beforeEach(() => {
  down = false; broken = new Set(); empty = new Set(); young = new Set();
  // Virtual time, so waiting for the API budget is instant.
  mock.method(Date, 'now', () => clock);
  mock.method(globalThis, 'setTimeout', (/** @type {() => void} */ fn, /** @type {number} */ ms) => { clock += ms; queueMicrotask(fn); return 0; });
  clock += DAY;
  mock.method(globalThis, 'fetch', async (/** @type {string} */ _url, /** @type {{body:string}} */ req) => {
    if (down || broken.has(JSON.parse(req.body).user)) return new Response('', { status: 503 });
    const { type, user } = JSON.parse(req.body);
    const noise = (Number(BigInt(user) % 997n) + 1) * 100;
    const days = young.has(user) ? 5 : 31;
    const pnl = Array.from({ length: days }, (_, d) => [clock - (days - 1 - d) * DAY, String(d * 5000 + (d % 2) * noise)]);
    if (type === 'portfolio') return Response.json([['month', { pnlHistory: pnl, accountValueHistory: pnl.map(([t]) => [t, '2000000']) }]]);
    return Response.json({ assetPositions: empty.has(user) ? [] : [{ position: { coin: 'BTC', szi: '1', positionValue: '3000000', liquidationPx: null, unrealizedPnl: '0', leverage: { value: 2 } } }] });
  });
});
afterEach(() => mock.restoreAll());

test('keeps the video accounts and the leaders, and spreads the rest across results', async () => {
  const pool = await buildPool(current, board);
  assert.equal(pool.length, POOL_SIZE);
  assert.equal(new Set(pool.map((a) => a.address)).size, POOL_SIZE);
  assert.deepEqual(pool.slice(0, 6), FIXED);
  assert.ok(pool.some((a) => a.address === addr(1) && a.name === 'n1'), 'steadiest account stays, with its name');
  assert.ok(!pool.some((a) => a.address === addr(24)), 'weakest account is replaced');
  const fresh = pool.map((a) => Number(a.address.slice(2))).filter((n) => n >= 1000 && n < 1200);
  assert.ok(Math.min(...fresh) < 1020 && Math.max(...fresh) > 1180);
});

test('skips accounts without positions or without enough history', async () => {
  for (let i = 1000; i < 1100; i++) empty.add(addr(i));
  for (let i = 1100; i < 1150; i++) young.add(addr(i));
  const pool = await buildPool(current, board);
  assert.equal(pool.length, POOL_SIZE, String(pool));
  assert.ok(!pool.some((a) => empty.has(a.address) || young.has(a.address)));
});

test('an outage or a changed leaderboard stops the update', async () => {
  assert.throws(() => candidates({ rows: [] }));
  await assert.rejects(buildPool(current, { leaderboardRows: board.leaderboardRows.slice(0, 20) }));
  broken = new Set([addr(1)]);
  await assert.rejects(buildPool(current, board), /current accounts/);
  broken = new Set(Array.from({ length: 135 }, (_, i) => addr(1065 + i)));
  await assert.rejects(buildPool(current, board), /candidates did not load/);
  down = true;
  await assert.rejects(buildPool(current, board));
});

test('filters small, idle and market-making accounts', () => {
  const perf = (/** @type {string} */ month, /** @type {string} */ week) => ({ windowPerformances: [['week', { vlm: week, pnl: '0' }], ['month', { vlm: month, pnl: '0' }]] });
  const rows = [row(1), row(2, { accountValue: '500000' }), row(3, perf('900000000', '5000000')), row(4, perf('50000000', '0'))];
  assert.deepEqual(candidates({ leaderboardRows: rows }).map((c) => c.address), [addr(1)]);
});

test('the daily ranking keeps its board and refuses to guess about missing members', async () => {
  const list = { updatedAt: '2027-01-01', accounts: current };
  const first = await buildRanking(list, [], clock);
  assert.deepEqual(first.board.map((e) => e.name), ['n1', 'n2', 'n3', 'n4', 'n5', 'n6']);
  assert.deepEqual([first.ranked, first.total, first.listDate], [30, 30, '2027-01-01']);
  // everyone ranked is listed best first, with the numbers behind the score
  assert.deepEqual(first.all.map((e) => e.rank), Array.from({ length: 30 }, (_, i) => i + 1));
  assert.deepEqual(first.all.slice(0, 6).map((e) => e.name), first.board.map((e) => e.name));
  const top = first.all[0];
  assert.equal(top.score, first.board[0].score);
  for (const v of [top.parts.sharpe, top.parts.drawdown, top.parts.risk, top.parts.consistency, top.winDays]) assert.ok(v >= 0 && v <= 100);
  assert.ok(top.days >= 20 && Number.isFinite(top.sharpe) && top.drawdown >= 0 && top.leverage > 0);

  const kept = await buildRanking(list, [10, 11].map(addr), clock);
  assert.deepEqual(kept.board.map((e) => e.name), ['n1', 'n2', 'n3', 'n4', 'n5', 'n10']);

  broken = new Set([addr(24)]);
  assert.equal((await buildRanking(list, [addr(1)], clock)).ranked, 29);
  broken = new Set([addr(1)]);
  await assert.rejects(buildRanking(list, [addr(1)], clock));
});
