// Rebuild pool.json from the public leaderboard. Any failure leaves the file untouched.

import { readFile, writeFile } from 'node:fs/promises';
import { info, settle } from '../src/api.js';
import { DAY, KEEP_RANK, computeRisk, computeStats, parsePortfolio, parsePositions, rankPool } from '../src/core.js';
import { FIXED, parsePool } from '../src/pool.js';

const LEADERBOARD = 'https://stats-data.hyperliquid.xyz/Mainnet/leaderboard';
export const POOL_SIZE = 30;
const MIN_HELD = 60;
const MAX_AGE_DAYS = 7;

/** @typedef {{address:string, equity:number, pnl:number}} Candidate */

/** Large, active accounts that are not market makers. @param {any} raw @returns {Candidate[]} */
export function candidates(raw) {
  if (!Array.isArray(raw?.leaderboardRows)) throw new Error('leaderboard format changed');
  return raw.leaderboardRows.flatMap((/** @type {any} */ row) => {
    const { month, week } = Object.fromEntries(row.windowPerformances);
    const equity = Number(row.accountValue);
    const volume = Number(month.vlm);
    const ok = equity > 1e6 && volume > 2e7 && Number(week.vlm) > 1e6 && volume / equity < 150;
    return ok ? [{ address: String(row.ethAddress).toLowerCase(), equity, pnl: Number(month.pnl) }] : [];
  });
}

/** @template T @param {() => Promise<T>} fn @returns {Promise<T>} */
async function retry(fn) {
  for (let left = 3; ; left--) {
    try { return await fn(); } catch (e) { if (left === 1) throw e; }
    await new Promise((r) => setTimeout(r, 5000));
  }
}

/** @param {string} user */
export const inspect = (user) => retry(() => inspectOnce(user));

/** @param {string} user */
async function inspectOnce(user) {
  const month = parsePortfolio(await info({ type: 'portfolio', user }), 'month');
  const positions = parsePositions(await info({ type: 'clearinghouseState', user }));
  return { address: user, stats: computeStats(month), risk: computeRisk(positions, month[month.length - 1]?.equity ?? 0) };
}

/**
 * Keep the video's accounts and the current top 10. Fill up with accounts spread
 * evenly from best to worst monthly P&L, so the pool is not only past winners.
 * @param {import('../src/pool.js').Account[]} current @param {any} leaderboard
 */
export async function buildPool(current, leaderboard) {
  const inspected = await settle(current.map((a) => a.address), inspect);
  const loaded = inspected.flatMap((r) => (r.status === 'fulfilled' ? [r.value] : []));
  // A leader that failed to load would silently lose its place.
  if (loaded.length < current.length) throw new Error(`only ${loaded.length} of ${current.length} current accounts loaded`);
  const top = rankPool(loaded).filter((r) => r.rank <= KEEP_RANK).map((r) => r.address);
  const names = new Map(current.map((a) => [a.address, a.name]));
  const pool = [...FIXED, ...top.filter((a) => !FIXED.some((f) => f.address === a)).map((address) => ({ address, name: names.get(address) ?? address.slice(0, 6) }))];

  const used = new Set(pool.map((a) => a.address));
  const fresh = candidates(leaderboard).filter((c) => !used.has(c.address));
  const sizes = await settle(fresh, async (c) => retry(async () => parsePositions(await info({ type: 'clearinghouseState', user: c.address })).reduce((s, p) => s + p.value, 0)));
  const failed = sizes.filter((r) => r.status === 'rejected').length;
  if (failed > fresh.length / 20) throw new Error(`${failed} of ${fresh.length} candidates did not load`);
  const held = fresh.filter((c, i) => {
    const r = sizes[i];
    return r.status === 'fulfilled' && r.value >= c.equity / 2;
  }).sort((a, b) => b.pnl - a.pnl);
  if (held.length < MIN_HELD) throw new Error(`only ${held.length} accounts hold positions`);

  /** Add the first account that has positions and enough history. @param {Candidate[]} from */
  const addOne = async (from) => {
    for (const { address } of from) {
      if (used.has(address)) continue;
      used.add(address);
      const r = await inspect(address).catch(() => null);
      if (r?.stats && r.risk) { pool.push({ address, name: address.slice(0, 6) }); return; }
    }
  };
  const slots = POOL_SIZE - pool.length;
  for (let k = 0; k < slots; k++) {
    const start = Math.floor((k * held.length) / slots);
    const end = Math.floor(((k + 1) * held.length) / slots);
    const middle = Math.floor((start + end) / 2);
    await addOne([...held.slice(middle, end), ...held.slice(start, middle)]);
  }
  // A band can be empty of usable accounts. Fill what is missing from anywhere.
  while (pool.length < POOL_SIZE && held.some((c) => !used.has(c.address))) await addOne(held);
  if (pool.length < POOL_SIZE * 0.8) throw new Error(`only ${pool.length} accounts qualified`);
  return pool;
}

if (import.meta.main) {
  const file = new URL('../pool.json', import.meta.url);
  const { updatedAt: last, accounts: old } = parsePool(JSON.parse(await readFile(file, 'utf8')));
  // Runs daily and acts when a week has passed, so a failed run is retried the next day.
  if (!process.argv.includes('--force') && Date.now() - Date.parse(last) < MAX_AGE_DAYS * DAY) {
    console.log(`list from ${last} is still current`);
    process.exit(0);
  }
  const res = await fetch(LEADERBOARD, { signal: AbortSignal.timeout(120_000) });
  if (!res.ok) throw new Error(`leaderboard HTTP ${res.status}`);
  const accounts = await buildPool(old, await res.json());
  const updatedAt = new Date().toLocaleDateString('sv-SE', { timeZone: 'Asia/Taipei' });
  parsePool({ updatedAt, accounts });
  const rows = accounts.map((a) => `    ${JSON.stringify(a)}`).join(',\n');
  await writeFile(file, `{\n  "updatedAt": "${updatedAt}",\n  "accounts": [\n${rows}\n  ]\n}\n`);
  const kept = accounts.filter((a) => old.some((o) => o.address === a.address)).length;
  console.log(`${accounts.length} accounts: ${kept} kept, ${accounts.length - kept} new`);
}
