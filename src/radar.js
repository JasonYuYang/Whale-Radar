// Refresh cycle: load data, re-rank once a day, record what changed.

import { info, post, settle } from './api.js';
import {
  DAY, computeRisk, computeStats, describeTrades, holdingsElsewhere,
  parsePortfolio, parsePositions, parseTransfers, rankPool, rotate, sizesOf,
} from './core.js';
import { FILLS_LIMIT, changesFrom } from './day.js';
import { FIXED, POOL_URL, parsePool } from './pool.js';

const HOUR = 36e5;
const FRESH = 3 * HOUR;
const RETRY = 10 * 60_000;
const MINE_EVERY = 55_000;  // and only once a minute, however often the page is refreshed
const MINE_AT_ONCE = 2;     // a busy account costs a fifth of a minute's requests: more at once would hold up the six on screen
const POOL_EVERY = 12 * HOUR;
export const KEY = 'whale-radar-v2';

/** @typedef {import('./core.js').Point} Point */
/** @typedef {import('./pool.js').Account} Account */
/** @typedef {import('./pool.js').PoolList} PoolList */
/** @typedef {import('./core.js').Position} Position */
/** @typedef {import('./core.js').Ranked} Ranked */
/** @typedef {import('./core.js').Event} Event */
/** @typedef {{t:number, week:Point[], month:Point[]}} History */
/** @typedef {{t:number, positions:Position[], base:Record<string, number>}} Snapshot */
/** @typedef {{t:number, elsewhere:Record<string, number>}} Extra */
/**
 * @typedef {object} State
 * @property {Account[]} pool accounts in use: the downloaded list, minus `removed`, plus `added`
 * @property {PoolList} list
 * @property {number} listAt when the list was last downloaded
 * @property {Account[]} added by the user
 * @property {string[]} removed by the user
 * @property {Record<string, History>} history
 * @property {Record<string, Snapshot>} snapshots
 * @property {Record<string, Extra>} extras
 * @property {string[]} board
 * @property {Ranked[]} ranked
 * @property {number} rankedAt when the daily ranking was settled, 0 forces a new one
 * @property {number} scoredAt when the scores on screen were computed
 * @property {number} tryingSince when the current ranking attempt began, 0 when settled
 * @property {boolean} provisional the board was built from an incomplete first load
 * @property {Record<string, import('./day.js').Day>} days what my own accounts did in the last 24 hours; one that had no turn yet is absent
 * @property {Event[]} events
 * @property {string[]} failed addresses whose positions did not load last time
 * @property {number} updatedAt
 * @property {boolean} [watching] the board comes from list.json: positions are read here, nothing is ranked here
 */

/** @returns {State} */
export function emptyState(pool = FIXED) {
  return { pool, list: { updatedAt: '', accounts: pool }, listAt: 0, added: [], removed: [], history: {}, snapshots: {}, extras: {}, days: {}, board: [], ranked: [], rankedAt: 0, scoredAt: 0, tryingSince: 0, provisional: false, events: [], failed: [], updatedAt: 0 };
}

/** @returns {State} */
export function load() {
  try {
    const saved = JSON.parse(localStorage.getItem(KEY) ?? 'null');
    return saved ? { ...emptyState(), ...saved } : emptyState();
  } catch {
    return emptyState();
  }
}

/** @param {State} s */
export function save(s) {
  try { localStorage.setItem(KEY, JSON.stringify(s)); } catch { /* private mode: keep running from memory */ }
}

/**
 * Recompute the pool after the list or the user's edits change.
 * @param {State} s @param {Partial<Pick<State, 'list'|'listAt'|'added'|'removed'>>} change @returns {State}
 */
export function withPool(s, change) {
  const next = { ...s, ...change };
  const added = new Set(next.added.map((a) => a.address));
  const pool = [...next.list.accounts.filter((a) => !next.removed.includes(a.address) && !added.has(a.address)), ...next.added];
  const inPool = new Set(pool.map((p) => p.address));
  const same = inPool.size === s.pool.length && s.pool.every((p) => inPool.has(p.address));
  // the six from list.json are not in the pool: editing my own accounts must not throw their positions away
  const has = new Set([...inPool, ...(next.watching ? next.board : [])]);
  if (same) return { ...next, pool };
  /** @template T @param {Record<string, T>} r */
  const keep = (r) => Object.fromEntries(Object.entries(r).filter(([a]) => has.has(a)));
  return {
    ...next, pool, history: keep(s.history), snapshots: keep(s.snapshots), extras: keep(s.extras), days: keep(s.days),
    board: s.board.filter((a) => has.has(a)), ranked: s.ranked.filter((r) => has.has(r.address)), rankedAt: 0, tryingSince: 0,
  };
}

/** A failed download keeps the list already on the phone. @param {State} s @param {number} now @returns {Promise<State>} */
async function syncList(s, now) {
  if (now - s.listAt < POOL_EVERY) return s;
  try {
    const res = await fetch(POOL_URL, { cache: 'no-cache', signal: AbortSignal.timeout(10_000) });
    if (!res.ok) throw new Error(`HTTP ${res.status}`);
    const next = withPool(s, { list: parsePool(await res.json()), listAt: now });
    // A board built from the six fallback accounts has earned no incumbency.
    return s.listAt === 0 ? { ...next, provisional: true, rankedAt: 0, tryingSince: 0 } : next;
  } catch {
    return s;
  }
}

/** Everything needed to describe this account is recent. @param {State} s @param {string} address @param {number} now */
export function isCurrent(s, address, now) {
  const read = s.watching ? s.snapshots[address]?.t ?? 0 : s.history[address]?.t ?? 0;
  return now - read < FRESH && !s.failed.includes(address) && address in s.snapshots;
}

/** Hedge data, or null when it is missing or old. @param {State} s @param {string} address @param {number} now */
export function elsewhereOf(s, address, now) {
  const e = s.extras[address];
  return e && now - e.t < HOUR ? e.elsewhere : null;
}

/**
 * `watch` is the list under test (six addresses, from list.json). With it nothing is ranked on the phone: only the positions of
 * those six and of the accounts the user added are read. Without it the page works as before the switch.
 * @param {State} prev @param {number} now @param {string[]|null} [watch] @returns {Promise<State>}
 */
export async function refresh(prev, now = Date.now(), watch = null) {
  const s = watch ? structuredClone(prev) : await syncList(structuredClone(prev), now);
  if (!!s.watching !== !!watch) { s.events = []; s.rankedAt = 0; s.tryingSince = 0; if (!watch) { s.board = []; s.provisional = true; } }   // the six on screen changed all at once: that is not news about them
  s.watching = !!watch;
  const addresses = watch ? [...watch, ...s.added.map((a) => a.address).filter((a) => !watch.includes(a))] : s.pool.map((p) => p.address);

  const stale = watch ? [] : addresses.filter((a) => now - (s.history[a]?.t ?? 0) >= HOUR);
  const histories = await settle(stale, async (user) => {
    const raw = await info({ type: 'portfolio', user });
    return { t: now, week: parsePortfolio(raw, 'week'), month: parsePortfolio(raw, 'month') };
  });
  histories.forEach((r, i) => { if (r.status === 'fulfilled') s.history[stale[i]] = r.value; });

  const states = await settle(addresses, async (user) => parsePositions(await info({ type: 'clearinghouseState', user })));
  s.failed = [];
  /** @type {Event[]} */
  const events = [];
  states.forEach((r, i) => {
    const address = addresses[i];
    if (r.status === 'rejected') { s.failed.push(address); return; }
    const before = s.snapshots[address];
    let base = sizesOf(r.value);
    // After a day without a reading, nobody knows when the change happened.
    if (before && now - before.t < DAY) {
      const trades = describeTrades(before.base, r.value);
      base = trades.base;
      events.push(...trades.texts.map((text) => ({ t: now, address, text })));
    }
    s.snapshots[address] = { t: now, positions: r.value, base };
  });
  if (s.failed.length === addresses.length) throw new Error('連不上 Hyperliquid');

  if (watch) s.board = watch; else if (now - s.rankedAt >= DAY) rank(s, addresses, events, now);

  const due = s.board.filter((a) => now - (s.extras[a]?.t ?? 0) >= RETRY);
  await settle(due, async (user) => {
    const [ledger, spot, subs] = await Promise.allSettled([
      info({ type: 'userNonFundingLedgerUpdates', user, startTime: now - DAY }).then((raw) => parseTransfers(raw, user)),
      info({ type: 'spotClearinghouseState', user }),
      info({ type: 'subAccounts', user }),
    ]);
    if (ledger.status === 'fulfilled') events.push(...ledger.value);
    if (spot.status === 'fulfilled' && subs.status === 'fulfilled') {
      s.extras[user] = { t: now, elsewhere: holdingsElsewhere(spot.value, subs.value) };
    }
  });

  // list.json says what the listed accounts did; for the ones I added nobody else does, so their trades are read here
  s.days = Object.fromEntries(Object.entries(s.days).filter(([, d]) => d.t <= now));     // read while the clock was ahead: unknown age
  const rested = Object.values(s.days).every((d) => now - d.t >= MINE_EVERY);
  const mine = watch && rested ? s.added.map((a) => a.address).filter((a) => s.snapshots[a]?.t === now && now - (s.days[a]?.t ?? 0) >= RETRY)
    .sort((a, b) => (s.days[a]?.t ?? 0) - (s.days[b]?.t ?? 0)).slice(0, MINE_AT_ONCE) : [];
  await settle(mine, async (user) => {
    s.days[user] = { t: now, changes: null, cut: false };     // a failed read waits its turn again
    const parts = await Promise.all([
      info({ type: 'userFillsByTime', user, startTime: now - DAY }),
      post({ type: 'userTwapSliceFillsByTime', user, startTime: now - DAY }, 20, 20).then((l) => l.map((/** @type {any} */ x) => x.fill)),
    ]);
    const cut = parts.some((p) => p.length >= FILLS_LIMIT);
    s.days[user] = { t: now, changes: cut ? [] : changesFrom(parts.flat(), s.snapshots[user].positions), cut };
  });

  const seen = new Set();
  s.events = [...events, ...s.events]
    .filter((e) => now - e.t < DAY)
    .filter((e) => { const k = `${e.t}|${e.address}|${e.text}`; return !seen.has(k) && seen.add(k); })
    .sort((a, b) => b.t - a.t);
  s.updatedAt = now;
  return s;
}

/**
 * Rank at most once a day. When some accounts did not load, keep retrying for a
 * while before settling for what is there, and never settle on under half the pool.
 * @param {State} s @param {string[]} addresses @param {Event[]} events @param {number} now
 */
function rank(s, addresses, events, now) {
  // An attempt cut short by closing the app does not count as time spent retrying.
  if (s.tryingSince === 0 || now - s.updatedAt > FRESH) s.tryingSince = now;
  const ready = addresses.filter((a) => isCurrent(s, a, now));
  const settled = ready.length === addresses.length
    || (now - s.tryingSince >= RETRY && ready.length * 2 >= addresses.length);
  const incumbents = s.provisional ? [] : s.board;
  if (!settled && incumbents.length) return;

  s.ranked = rankPool(ready.map((address) => {
    const month = s.history[address].month;
    return {
      address, stats: computeStats(month),
      risk: computeRisk(s.snapshots[address].positions, month[month.length - 1]?.equity ?? 0),
    };
  }));
  s.scoredAt = now;
  const board = rotate(incumbents, s.ranked);
  if (incumbents.length) {
    for (const a of board) if (!incumbents.includes(a)) events.push({ t: now, address: a, text: '新進' });
    for (const a of incumbents) if (!board.includes(a)) events.push({ t: now, address: a, text: '換出' });
  }
  s.board = board;
  s.provisional = !settled;
  if (settled) { s.rankedAt = now; s.tryingSince = 0; }
}
