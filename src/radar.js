// Refresh cycle: load data, re-rank once a day, record what changed.

import { info, settle } from './api.js';
import {
  DAY, computeRisk, computeStats, describeTrades, findHedges,
  parsePortfolio, parsePositions, parseTransfers, rankPool, rotate,
} from './core.js';
import { DEFAULT_POOL } from './pool.js';

const HOUR = 36e5;
const KEY = 'whale-radar-v1';

/** @typedef {import('./core.js').Point} Point */
/** @typedef {import('./core.js').Position} Position */
/** @typedef {import('./core.js').Ranked} Ranked */
/** @typedef {import('./core.js').Event} Event */
/** @typedef {{t:number, week:Point[], month:Point[]}} History */
/** @typedef {{t:number, positions:Position[]}} Snapshot */
/** @typedef {{t:number, hedges:string[]}} Extra */
/**
 * @typedef {object} State
 * @property {{address:string, name:string}[]} pool
 * @property {Record<string, History>} history
 * @property {Record<string, Snapshot>} snapshots
 * @property {Record<string, Extra>} extras
 * @property {string[]} board
 * @property {Ranked[]} ranked
 * @property {number} rankedAt 0 forces a new ranking
 * @property {Event[]} events
 * @property {string[]} failed addresses whose positions did not load last time
 * @property {number} updatedAt
 */

/** @returns {State} */
export function emptyState(pool = DEFAULT_POOL) {
  return { pool, history: {}, snapshots: {}, extras: {}, board: [], ranked: [], rankedAt: 0, events: [], failed: [], updatedAt: 0 };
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

/** @param {State} s @param {{address:string, name:string}[]} pool @returns {State} */
export function withPool(s, pool) {
  const has = new Set(pool.map((p) => p.address));
  return { ...s, pool, board: s.board.filter((a) => has.has(a)), ranked: s.ranked.filter((r) => has.has(r.address)), rankedAt: 0 };
}

/** @param {State} prev @param {number} now @returns {Promise<State>} */
export async function refresh(prev, now = Date.now()) {
  const s = structuredClone(prev);
  const addresses = s.pool.map((p) => p.address);

  const stale = addresses.filter((a) => now - (s.history[a]?.t ?? 0) >= HOUR);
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
    if (before) events.push(...describeTrades(before.positions, r.value).map((text) => ({ t: now, address, text })));
    s.snapshots[address] = { t: now, positions: r.value };
  });
  if (s.failed.length === addresses.length) throw new Error('連不上 Hyperliquid');

  if (now - s.rankedAt >= DAY) {
    const ready = addresses.filter((a) => s.history[a] && s.snapshots[a]);
    s.ranked = rankPool(ready.map((address) => {
      const month = s.history[address].month;
      return {
        address, stats: computeStats(month),
        risk: computeRisk(s.snapshots[address].positions, month[month.length - 1]?.equity ?? 0),
      };
    }));
    const board = rotate(s.board, s.ranked);
    if (s.board.length) {
      for (const a of board) if (!s.board.includes(a)) events.push({ t: now, address: a, text: '新進' });
      for (const a of s.board) if (!board.includes(a)) events.push({ t: now, address: a, text: '換出' });
    }
    s.board = board;
    // An incomplete load must not lock in a ranking for a whole day.
    s.rankedAt = ready.length === addresses.length ? now : 0;
  }

  const due = s.board.filter((a) => now - (s.extras[a]?.t ?? 0) >= HOUR / 6);
  const extras = await settle(due, async (user) => {
    const [ledger, spot, subs] = await Promise.all([
      info({ type: 'userNonFundingLedgerUpdates', user, startTime: now - DAY }),
      info({ type: 'spotClearinghouseState', user }),
      info({ type: 'subAccounts', user }),
    ]);
    return { transfers: parseTransfers(ledger, user), hedges: findHedges(s.snapshots[user].positions, spot, subs) };
  });
  extras.forEach((r, i) => {
    if (r.status === 'rejected') return;
    s.extras[due[i]] = { t: now, hedges: r.value.hedges };
    events.push(...r.value.transfers);
  });

  const seen = new Set();
  s.events = [...events, ...s.events]
    .filter((e) => now - e.t < DAY)
    .filter((e) => { const k = `${e.t}|${e.address}|${e.text}`; return !seen.has(k) && seen.add(k); })
    .sort((a, b) => b.t - a.t);
  s.updatedAt = now;
  return s;
}
