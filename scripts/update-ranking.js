// Compute today's board for the home screen widget. Any failure leaves the old file and its date.

import { readFile, writeFile } from 'node:fs/promises';
import { info, settle } from '../src/api.js';
import { DAY, parsePortfolio, parsePositions, rankPool, rotate, sizesOf } from '../src/core.js';
import { consensusOf, duplicates, history, insightOf } from '../src/insights.js';
import { parsePool } from '../src/pool.js';
import { inspect } from './update-pool.js';

/** @typedef {{address:string, name:string, rank:number, score:number}} Entry */
/**
 * One ranked account with the numbers behind its score, for the widget's detail page.
 * parts are percentiles within the pool (0-100). drawdown and winDays are percentages, leverage is a multiple.
 * `info` is what a follower should know (hedges, losing adds, style); null when it could not be read.
 * @typedef {Entry & {info:import('../src/insights.js').Insight|null, parts:{sharpe:number, drawdown:number, risk:number, consistency:number},
 *   days:number, sharpe:number, drawdown:number, winDays:number, leverage:number}} Detail
 */
/** @typedef {{rankedAt:string, listDate:string, ranked:number, total:number, board:Entry[], all:Detail[],
 *   consensus:ReturnType<typeof consensusOf>|null, history:Record<string, {d:string, r:number}[]>}} Ranking */

// The API keeps only an account's 10,000 most recent fills, so five pages reach the present.
const FILL_PAGES = 5;
const FILL_PAGE = 2000;

/** Optional reads: a failure gives null, it never stops the ranking. @template T @param {() => Promise<T>} f @returns {Promise<T|null>} */
const maybe = (f) => f().catch(() => null);

/** Everything insightOf needs for one account. @param {string} user @param {number} now @param {string[]} dexes the other perp markets */
export async function gather(user, now, dexes) {
  const main = await maybe(() => info({ type: 'clearinghouseState', user }));
  if (!main) return null;
  /** One unreadable market makes the whole set unreadable: a partial sum would look complete. @type {any[]|null} */
  let others = [];
  for (const dex of dexes) {
    const state = await maybe(() => info({ type: 'clearinghouseState', user, dex }));
    if (!state) { others = null; break; }
    others.push({ dex, state });
  }
  const spot = await maybe(() => info({ type: 'spotClearinghouseState', user }));
  // Orders are per market too; only markets with a position can hold a stop for one.
  /** @type {any[]|null} */
  let orders = await maybe(() => info({ type: 'frontendOpenOrders', user }));
  for (const o of others ?? []) {
    if (!orders || !o.state.assetPositions?.length) continue;
    const more = await maybe(() => info({ type: 'frontendOpenOrders', user, dex: o.dex }));
    orders = Array.isArray(orders) && Array.isArray(more) ? [...orders, ...more] : null;
  }
  if (!others || !Array.isArray(orders)) orders = null;
  const portfolio = await maybe(() => info({ type: 'portfolio', user }));
  /** @type {any[]|null} */
  let fills = [];
  let capped = false;
  const seen = new Set();
  let from = now - 30 * DAY;
  for (let page = 0; fills && page < FILL_PAGES; page++) {
    const start = from;
    const got = await maybe(() => info({ type: 'userFillsByTime', user, startTime: start, aggregateByTime: true }));
    if (!Array.isArray(got)) { fills = null; break; }
    for (const f of got) if (!seen.has(f.tid)) { seen.add(f.tid); fills.push(f); }
    // tripsOf needs oldest first; the API answers that way, but do not depend on it
    fills.sort((a, b) => Number(a.time) - Number(b.time));
    const last = got.reduce((m, f) => Math.max(m, Number(f.time)), from);
    if (got.length < FILL_PAGE || last === from) break;
    from = last;
    capped = page === FILL_PAGES - 1;
  }
  const positions = parsePositions(main);
  /** @type {Record<string, number>} */
  const entries = {};
  for (const raw of [main, ...(others ?? []).map((o) => o.state)]) for (const { position: p } of raw?.assetPositions ?? []) entries[String(p.coin)] = Number(p.entryPx);
  /** @param {'month'|'allTime'} k */
  const last = (k) => {
    try {
      const data = portfolio.find((/** @type {any} */ e) => e[0] === k)[1];
      return { equity: Number(data.accountValueHistory.at(-1)[1]), pnl: Number(data.pnlHistory.at(-1)[1]) };
    } catch { return null; }
  };
  return {
    address: user, positions, other: others ? others.flatMap((o) => parsePositions(o.state)) : null, entries, spot, orders,
    fills, fillsCapped: capped, equity: last('month')?.equity ?? null, allTimePnl: last('allTime')?.pnl ?? null,
  };
}

/** @param {import('../src/pool.js').PoolList} list @param {string[]} incumbents @param {number} now @param {Record<string, {d:string, r:number}[]>} [past] @returns {Promise<Ranking>} */
export async function buildRankingWithInsights(list, incumbents, now, past = {}) {
  const ranking = await buildRanking(list, incumbents, now);
  // The ranking itself must be written even if this extra part breaks.
  try {
  const listed = await maybe(() => info({ type: 'perpDexs', user: '' }));
  if (!Array.isArray(listed)) throw new Error('the list of perp markets could not be read');
  const dexes = listed.flatMap((d) => (d?.name ? [String(d.name)] : []));
  const gathered = await settle(ranking.all.map((e) => e.address), (a) => gather(a, now, dexes));
  const hist = history(past, ranking.all, now);
  /** @type {{rank:number, sizes:Record<string, number>}[]} */
  const books = [];
  ranking.all.forEach((e, i) => {
    const g = gathered[i].status === 'fulfilled' ? gathered[i].value : null;
    try { e.info = g ? insightOf(g) : null; } catch { e.info = null; }
    if (e.info) e.info.ranks = hist[e.address].map((x) => x.r);
    if (g) books.push({ rank: e.rank, sizes: sizesOf([...g.positions, ...(g.other ?? [])]) });
  });
  const dup = duplicates(books);
  for (const e of ranking.all) if (e.info) e.info.sameAs = dup.get(e.rank) ?? null;
  ranking.consensus = consensusOf(ranking.board.map((b) => ({ rank: b.rank, info: ranking.all.find((e) => e.address === b.address)?.info ?? null })));
  ranking.history = hist;
  } catch (e) {
    console.error('insights failed, ranking kept without them:', e);
  }
  return ranking;
}

/** @param {import('../src/pool.js').PoolList} list @param {string[]} incumbents @param {number} now @returns {Promise<Ranking>} */
export async function buildRanking(list, incumbents, now) {
  const results = await settle(list.accounts.map((a) => a.address), inspect);
  const loaded = results.flatMap((r) => (r.status === 'fulfilled' ? [r.value] : []));
  const missing = list.accounts.filter((a) => !loaded.some((l) => l.address === a.address)).map((a) => a.address);
  if (missing.length > list.accounts.length / 10 || missing.some((a) => incumbents.includes(a))) {
    throw new Error(`could not load ${missing.join(', ')}`);
  }
  const ranked = rankPool(loaded);
  const board = rotate(incumbents, ranked).map((address) => {
    const r = /** @type {typeof ranked[number]} */ (ranked.find((x) => x.address === address));
    const name = /** @type {import('../src/pool.js').Account} */ (list.accounts.find((a) => a.address === address)).name;
    return { address, name, rank: r.rank, score: Math.round(r.score) };
  });
  if (board.length === 0) throw new Error('nobody could be ranked');
  /** @param {number} v @param {number} digits */
  const round = (v, digits) => Number(v.toFixed(digits));
  // Everyone who could be ranked, best first. `board` stays as it was so older widgets keep working.
  const all = ranked.map((r) => ({
    address: r.address,
    name: /** @type {import('../src/pool.js').Account} */ (list.accounts.find((a) => a.address === r.address)).name,
    rank: r.rank,
    score: Math.round(r.score),
    info: /** @type {import('../src/insights.js').Insight|null} */ (null),
    parts: {
      sharpe: Math.round(r.parts.sharpe), drawdown: Math.round(r.parts.drawdown),
      risk: Math.round(r.parts.risk), consistency: Math.round(r.parts.consistency),
    },
    days: r.stats.days,
    sharpe: round(r.stats.sharpe, 2),
    drawdown: round(r.stats.drawdown, 2),
    winDays: round(r.stats.consistency, 1),
    leverage: round(r.risk.leverage, 2),
  }));
  return { rankedAt: new Date(now).toISOString(), listDate: list.updatedAt, ranked: ranked.length, total: list.accounts.length, board, all, consensus: null, history: {} };
}

if (import.meta.main) {
  /** @param {string} name */
  const file = (name) => new URL(`../${name}`, import.meta.url);
  const list = parsePool(JSON.parse(await readFile(file('pool.json'), 'utf8')));
  const old = JSON.parse(await readFile(file('ranking.json'), 'utf8').catch(() => '{"board":[]}'));
  const before = old.board.map((/** @type {Entry} */ e) => e.address);
  const ranking = await buildRankingWithInsights(list, before, Date.now(), old.history ?? {});
  await writeFile(file('ranking.json'), `${JSON.stringify(ranking, null, 2)}\n`);
  console.log(`board: ${ranking.board.map((e) => `${e.rank} ${e.name} ${e.score}`).join(', ')}`);
}
