import assert from 'node:assert/strict';
import { afterEach, beforeEach, mock, test } from 'node:test';
import { DAY } from '../src/core.js';
import { POOL_URL, parsePool } from '../src/pool.js';
import { elsewhereOf, emptyState, isCurrent, refresh } from '../src/radar.js';

// Each test starts a month later, so the API budget of the previous one has expired.
let T0 = Date.UTC(2026, 11, 1);
const pool = Array.from({ length: 30 }, (_, i) => ({ address: `0x${String(i + 1).padStart(40, '0')}`, name: String(i + 1) }));
/** @param {string} a */
const n = (a) => Number(a.slice(2));

/** Lower number is the steadier account. `fail` picks requests that return 500. */
const world = {
  fail: /** @type {(type:string, id:number) => boolean} */ (() => false),
  size: /** @type {Record<number, number>} */ ({}),
  order: /** @type {(id:number) => number} */ ((id) => id),
  spot: /** @type {Record<number, object[]>} */ ({}),
  list: /** @type {object|null} */ (null),
};

beforeEach(() => {
  T0 += 30 * DAY;
  mock.timers.enable({ apis: ['Date'], now: T0 });
  Object.assign(world, { fail: () => false, size: {}, order: (/** @type {number} */ id) => id, spot: {}, list: null });
  mock.method(globalThis, 'fetch', async (/** @type {string} */ url, /** @type {{body:string}} */ req) => {
    if (url === POOL_URL) return world.list ? Response.json(world.list) : new Response('', { status: 404 });
    const { type, user } = JSON.parse(req.body);
    const id = n(user);
    if (world.fail(type, id)) return new Response('', { status: 500 });
    const noise = world.order(id) * 900;
    const pnl = Array.from({ length: 31 }, (_, d) => [Date.now() - (30 - d) * DAY, String(d * 5000 + (d % 2) * noise)]);
    const period = { pnlHistory: pnl, accountValueHistory: pnl.map(([t]) => [t, '1000000']) };
    const size = world.size[id] ?? 1000;
    const bodies = {
      portfolio: [['week', period], ['month', period]],
      clearinghouseState: { assetPositions: size ? [{ position: { coin: 'BTC', szi: String(size), positionValue: '1000000', liquidationPx: null, unrealizedPnl: '0', leverage: { value: 1 } } }] : [] },
      userNonFundingLedgerUpdates: [{ time: Date.now() - 1000, delta: { type: 'deposit', usdc: '20000' } }],
      spotClearinghouseState: { balances: world.spot[id] ?? [] },
      subAccounts: null,
    };
    return Response.json(bodies[/** @type {keyof typeof bodies} */ (type)]);
  });
});
afterEach(() => { mock.timers.reset(); mock.restoreAll(); });

/** @param {import('../src/radar.js').State} s @param {number} minutes */
async function later(s, minutes) {
  mock.timers.tick(minutes * 60_000);
  return refresh(s);
}
/** @param {import('../src/radar.js').State} s */
const board = (s) => s.board.map(n);
/** @param {import('../src/radar.js').State} s @param {number} id */
const actions = (s, id) => s.events.filter((e) => n(e.address) === id && !e.text.startsWith('轉')).map((e) => e.text);

test('a partial first load is provisional and gives way to the full ranking', async () => {
  world.fail = (type, id) => type === 'portfolio' && id <= 4;
  let s = await refresh(emptyState(pool));
  assert.equal(s.provisional, true);
  world.fail = () => false;
  s = await later(s, 1);
  assert.deepEqual([board(s), s.provisional], [[1, 2, 3, 4, 5, 6], false]);
});

test('one account that never loads does not cause a rotation every minute', async () => {
  world.fail = (_type, id) => id === 30;
  let s = await refresh(emptyState(pool));
  s = await later(s, 11);
  assert.equal(s.rankedAt, Date.now());
  const settled = board(s);
  world.order = (id) => 31 - id;
  for (let i = 0; i < 5; i++) s = await later(s, 61);
  assert.deepEqual(board(s), settled);
});

test('without fresh history the old ranking stays, dated and marked as not current', async () => {
  let s = await refresh(emptyState(pool));
  world.fail = (type) => type === 'portfolio';
  world.order = (id) => 31 - id;
  s = await later(s, 5 * 24 * 60);
  s = await later(s, 11);
  assert.equal(s.rankedAt, T0);
  assert.equal(isCurrent(s, s.board[0], Date.now()), false);
  world.fail = () => false;
  s = await later(s, 1);
  assert.deepEqual(board(s), [30, 29, 28, 27, 26, 25]);
});

test('hedge status is unknown when a lookup fails, and transfers still arrive', async () => {
  world.fail = (type) => type === 'subAccounts';
  let s = await refresh(emptyState(pool));
  assert.equal(elsewhereOf(s, s.board[0], Date.now()), null);
  assert.ok(s.events.some((e) => e.text === '轉入 $2萬'));
  world.fail = () => false;
  s = await later(s, 1);
  assert.deepEqual(elsewhereOf(s, s.board[0], Date.now()), {});
  world.fail = (type) => type === 'subAccounts';
  s = await later(s, 61);
  assert.equal(elsewhereOf(s, s.board[0], Date.now()), null);
});

test('a change found after days away is not listed as a recent action', async () => {
  let s = await refresh(emptyState(pool));
  world.size[1] = -1000;
  s = await later(s, 5 * 24 * 60);
  assert.deepEqual(actions(s, 1), []);
  world.size[1] = 1000;
  s = await later(s, 1);
  assert.deepEqual(actions(s, 1), ['反手 BTC']);
});

test('a broken account list is rejected', () => {
  const good = { updatedAt: '2027-01-04', accounts: pool };
  assert.equal(parsePool(good).accounts.length, 30);
  assert.throws(() => parsePool({ ...good, accounts: [] }));
  assert.throws(() => parsePool({ ...good, accounts: [{ address: '0x1', name: 'x' }] }));
  assert.throws(() => parsePool('<html>'));
});

test('six fallback accounts are not incumbents once the real list arrives', async () => {
  let s = await refresh(emptyState(pool.slice(4, 10)));
  assert.deepEqual(board(s), [5, 6, 7, 8, 9, 10]);
  world.list = { updatedAt: '2027-01-04', accounts: pool };
  s = await later(s, 1);
  assert.deepEqual([board(s), s.provisional], [[1, 2, 3, 4, 5, 6], false]);
});

test('an unfinished attempt yesterday does not shorten the retry today', async () => {
  let s = await refresh(emptyState(pool));
  world.fail = (_type, id) => id === 30;
  s = await later(s, 24 * 60);
  world.fail = (_type, id) => id <= 6;
  s = await later(s, 24 * 60);
  assert.deepEqual(board(s), [1, 2, 3, 4, 5, 6]);
  world.fail = () => false;
  s = await later(s, 1);
  assert.deepEqual([board(s), s.rankedAt === Date.now()], [[1, 2, 3, 4, 5, 6], true]);
});

test('my own accounts are read a few at a time, oldest first, and one that fails does not hold up the others', async () => {
  const list = [`0x${'a'.repeat(40)}`], mine = ['1', '2', '3', '4'].map((c) => `0x${c.repeat(40)}`);
  /** @type {string[]} */
  const asked = [];
  const real = globalThis.fetch;
  globalThis.fetch = /** @type {any} */ (async (/** @type {any} */ _, /** @type {any} */ o) => {
    const { type, user } = JSON.parse(o.body);
    if (type === 'userFillsByTime') { asked.push(user[2]); if (user === mine[0]) throw new Error('down'); }
    return { ok: true, json: async () => type === 'clearinghouseState' ? { assetPositions: [] } : type === 'spotClearinghouseState' ? { balances: [] } : type === 'subAccounts' ? null : [] };
  });
  try {
    let s = { ...emptyState([]), added: mine.map((address) => ({ address, name: 'x' })) }; const t = 1e12;
    s = await refresh(s, t, list); assert.deepEqual(asked.splice(0).sort(), ['1', '2']); assert.equal(s.days[mine[0]].changes, null); assert.deepEqual(s.days[mine[1]].changes, []);
    s = await refresh(s, t + 1e4, list); assert.deepEqual(asked.splice(0), []);     // refreshed again at once: the minute's requests are spent
    s = await refresh(s, t + 6e4, list); assert.deepEqual(asked.splice(0).sort(), ['3', '4']);
    s = await refresh(s, t + 12e4, list); assert.deepEqual(asked.splice(0), []);
    s = await refresh(s, t + 6e5, list); assert.deepEqual(asked.splice(0).sort(), ['1', '2']);
    s = await refresh(s, t - 864e5, list); assert.deepEqual(asked.splice(0).sort(), ['1', '2']); assert.equal(s.days[mine[3]], undefined);     // the clock was a day ahead and is set back
  } finally { globalThis.fetch = real; }
});
