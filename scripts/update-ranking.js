// Compute today's board for the home screen widget. Any failure leaves the old file and its date.

import { readFile, writeFile } from 'node:fs/promises';
import { settle } from '../src/api.js';
import { rankPool, rotate } from '../src/core.js';
import { parsePool } from '../src/pool.js';
import { inspect } from './update-pool.js';

/** @typedef {{address:string, name:string, rank:number, score:number}} Entry */
/**
 * One ranked account with the numbers behind its score, for the widget's detail page.
 * parts are percentiles within the pool (0-100). drawdown and winDays are percentages, leverage is a multiple.
 * @typedef {Entry & {parts:{sharpe:number, drawdown:number, risk:number, consistency:number},
 *   days:number, sharpe:number, drawdown:number, winDays:number, leverage:number}} Detail
 */
/** @typedef {{rankedAt:string, listDate:string, ranked:number, total:number, board:Entry[], all:Detail[]}} Ranking */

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
  return { rankedAt: new Date(now).toISOString(), listDate: list.updatedAt, ranked: ranked.length, total: list.accounts.length, board, all };
}

if (import.meta.main) {
  /** @param {string} name */
  const file = (name) => new URL(`../${name}`, import.meta.url);
  const list = parsePool(JSON.parse(await readFile(file('pool.json'), 'utf8')));
  const old = JSON.parse(await readFile(file('ranking.json'), 'utf8').catch(() => '{"board":[]}'));
  const before = old.board.map((/** @type {Entry} */ e) => e.address);
  const ranking = await buildRanking(list, before, Date.now());
  await writeFile(file('ranking.json'), `${JSON.stringify(ranking, null, 2)}\n`);
  console.log(`board: ${ranking.board.map((e) => `${e.rank} ${e.name} ${e.score}`).join(', ')}`);
}
