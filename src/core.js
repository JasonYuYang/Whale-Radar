// Pure scoring logic. No network, storage or DOM.

export const DAY = 864e5;
export const MIN_DAYS = 20;
export const MIN_POOL = 15;
export const BOARD_SIZE = 6;
export const KEEP_RANK = 10;
export const WEIGHTS = { sharpe: 0.35, drawdown: 0.25, risk: 0.25, consistency: 0.15 };

const MIN_EQUITY = 10_000;
const SAMPLE_TOLERANCE = 13 * 36e5;
const DUST_SHARE = 0.05;
const MIN_LEVERAGE = 0.1;
const SIZE_CHANGE = 0.05;
const HEDGE_SHARE = 0.5;
const MAX_LEVERAGE = 1000; // finite, so it survives JSON storage

/** @typedef {{t:number, equity:number, pnl:number}} Point */
/** @typedef {{coin:string, size:number, value:number, price:number, leverage:number, upnl:number, liqPct:number|null, entry?:number|null}} Position */
/** @typedef {{days:number, sharpe:number, drawdown:number, consistency:number}} Stats */
/** @typedef {{leverage:number, liqPct:number}} Risk */
/** @typedef {{address:string, stats:Stats|null, risk:Risk|null}} Candidate */
/** @typedef {{sharpe:number, drawdown:number, risk:number, consistency:number}} Parts */
/** @typedef {{address:string, rank:number, score:number, parts:Parts, stats:Stats, risk:Risk}} Ranked */
/** @typedef {{t:number, address:string, text:string}} Event */

/** @param {unknown} v */
function num(v) {
  const n = typeof v === 'string' && v.trim() !== '' ? Number(v) : v;
  if (typeof n !== 'number' || !Number.isFinite(n)) throw new Error(`不是數字：${v}`);
  return n;
}

/**
 * `month` covers perps and spot. `perpMonth` misses collateral held in spot.
 * @param {any} raw @param {'week'|'month'} period @returns {Point[]}
 */
export function parsePortfolio(raw, period) {
  const data = Array.isArray(raw) ? raw.find((e) => e[0] === period)?.[1] : null;
  const { pnlHistory: pnl, accountValueHistory: equity } = data ?? {};
  if (!Array.isArray(pnl) || pnl.length !== equity?.length) throw new Error('portfolio 格式不符');
  return pnl.map((p, i) => ({ t: num(p[0]), pnl: num(p[1]), equity: num(equity[i][1]) }));
}

/** @param {any} raw @returns {Position[]} */
export function parsePositions(raw) {
  if (!Array.isArray(raw?.assetPositions)) throw new Error('clearinghouseState 格式不符');
  return raw.assetPositions
    .map((/** @type {any} */ { position: p }) => {
      const size = num(p.szi);
      const value = num(p.positionValue);
      const price = value / Math.abs(size);
      const liq = p.liquidationPx == null ? null : num(p.liquidationPx);
      return {
        coin: String(p.coin), size, value, price,
        leverage: num(p.leverage.value), upnl: num(p.unrealizedPnl), entry: p.entryPx == null ? null : num(p.entryPx),
        liqPct: liq === null ? null : (Math.abs(price - liq) / price) * 100,
      };
    })
    .sort((/** @type {Position} */ a, /** @type {Position} */ b) => b.value - a.value);
}

/**
 * The API samples unevenly (2 hours to 10 days apart), so cut the history into
 * 24-hour days. A day without a sample near both ends is dropped, not guessed.
 * @param {Point[]} points
 */
export function dailyPnl(points) {
  if (points.length < 2) return [];
  /** @param {number} t */
  const at = (t) => {
    const p = points.reduce((a, b) => (Math.abs(b.t - t) < Math.abs(a.t - t) ? b : a));
    return Math.abs(p.t - t) <= SAMPLE_TOLERANCE ? p : null;
  };
  const days = [];
  const end = points[points.length - 1].t;
  for (let hi = end; hi - DAY >= points[0].t - SAMPLE_TOLERANCE; hi -= DAY) {
    const a = at(hi - DAY);
    const b = at(hi);
    if (a && b && a !== b && a.equity >= MIN_EQUITY) days.unshift({ start: a.t, pnl: b.pnl - a.pnl });
  }
  return days;
}

/**
 * Sharpe uses dollar P&L, so deposits and withdrawals do not distort it.
 * @param {Point[]} points @returns {Stats|null} null when there is too little data to rank
 */
export function computeStats(points) {
  const days = dailyPnl(points);
  if (days.length < MIN_DAYS) return null;
  const mean = days.reduce((s, d) => s + d.pnl, 0) / days.length;
  const sd = Math.sqrt(days.reduce((s, d) => s + (d.pnl - mean) ** 2, 0) / (days.length - 1));
  if (sd === 0) return null;

  const active = points.filter((p) => p.t >= days[0].start);
  let peak = -Infinity;
  let drop = 0;
  for (const p of active) {
    peak = Math.max(peak, p.pnl);
    drop = Math.max(drop, peak - p.pnl);
  }
  const equities = active.map((p) => p.equity).filter((e) => e >= MIN_EQUITY).sort((a, b) => a - b);
  return {
    days: days.length,
    sharpe: (mean / sd) * Math.sqrt(365),
    drawdown: (drop / equities[Math.floor(equities.length / 2)]) * 100,
    consistency: (days.filter((d) => d.pnl > 0).length / days.length) * 100,
  };
}

/** Nearest liquidation, ignoring positions tiny next to the largest. @param {Position[]} positions */
export function nearestLiq(positions) {
  const largest = Math.max(0, ...positions.map((p) => p.value));
  const real = positions.filter((p) => p.liqPct !== null && p.value >= largest * DUST_SHARE);
  return real.length ? Math.min(...real.map((p) => /** @type {number} */ (p.liqPct))) : null;
}

/**
 * Null when the account holds next to nothing. An empty account is not "safe",
 * there is just nothing to follow, so it is left out of the ranking.
 * @param {Position[]} positions @param {number} equity @returns {Risk|null}
 */
export function computeRisk(positions, equity) {
  const total = positions.reduce((s, p) => s + p.value, 0);
  const leverage = equity > 0 ? Math.min(MAX_LEVERAGE, total / equity) : MAX_LEVERAGE;
  if (total === 0 || leverage < MIN_LEVERAGE) return null;
  return {
    leverage,
    liqPct: Math.min(100, nearestLiq(positions) ?? 100),
  };
}

/** Percentile 0–100, higher value is better, ties share the middle. @param {number[]} all @param {number} v */
function percentile(all, v) {
  if (all.length < 2) return 50;
  const below = all.filter((x) => x < v).length;
  const equal = all.filter((x) => x === v).length;
  return ((below + (equal - 1) / 2) / (all.length - 1)) * 100;
}

/** @param {Candidate[]} pool @returns {Ranked[]} */
export function rankPool(pool) {
  const ok = pool.flatMap((c) => (c.stats && c.risk ? [{ ...c, stats: c.stats, risk: c.risk }] : []));
  /** @param {(c: typeof ok[number]) => number} f */
  const scorer = (f) => {
    const all = ok.map(f);
    return (/** @type {typeof ok[number]} */ c) => percentile(all, f(c));
  };
  const sharpe = scorer((c) => c.stats.sharpe);
  const drawdown = scorer((c) => -c.stats.drawdown);
  const consistency = scorer((c) => c.stats.consistency);
  const leverage = scorer((c) => -c.risk.leverage);
  const liq = scorer((c) => c.risk.liqPct);
  return ok
    .map((c) => {
      const parts = {
        sharpe: sharpe(c), drawdown: drawdown(c),
        risk: (leverage(c) + liq(c)) / 2, consistency: consistency(c),
      };
      const score = WEIGHTS.sharpe * parts.sharpe + WEIGHTS.drawdown * parts.drawdown
        + WEIGHTS.risk * parts.risk + WEIGHTS.consistency * parts.consistency;
      return { ...c, parts, score, rank: 0 };
    })
    .sort((a, b) => b.score - a.score || a.address.localeCompare(b.address))
    .map((c, i) => ({ ...c, rank: i + 1 }));
}

/**
 * Incumbents stay until they fall past KEEP_RANK, which limits churn.
 * @param {string[]} board @param {Ranked[]} ranked @returns {string[]}
 */
export function rotate(board, ranked) {
  const kept = ranked.filter((r) => r.rank <= KEEP_RANK && board.includes(r.address)).slice(0, BOARD_SIZE);
  const fresh = ranked.filter((r) => !kept.includes(r)).slice(0, BOARD_SIZE - kept.length);
  return [...kept, ...fresh].sort((a, b) => a.rank - b.rank).map((r) => r.address);
}

/** @param {Position[]} positions @returns {Record<string, number>} */
export const sizesOf = (positions) => Object.fromEntries(positions.map((p) => [p.coin, p.size]));

/**
 * Compare with the sizes last reported, not last read, so slow changes add up.
 * @param {Record<string, number>} base @param {Position[]} after
 * @returns {{texts:string[], base:Record<string, number>}}
 */
export function describeTrades(base, after) {
  const now = sizesOf(after);
  const next = { ...now };
  const texts = [...new Set([...Object.keys(now), ...Object.keys(base)])].flatMap((coin) => {
    const a = base[coin] ?? 0;
    const b = now[coin] ?? 0;
    if (a === 0) return [`開倉 ${coin}`];
    if (b === 0) return [`清倉 ${coin}`];
    if (Math.sign(a) !== Math.sign(b)) return [`反手 ${coin}`];
    const change = Math.abs(b) / Math.abs(a) - 1;
    if (Math.abs(change) < SIZE_CHANGE) { next[coin] = a; return []; }
    return [`${change > 0 ? '加倉' : '減倉'} ${coin}`];
  });
  return { texts, base: next };
}

/** Money entering or leaving the address. Moves within it are ignored. @param {any} raw @param {string} address @returns {Event[]} */
export function parseTransfers(raw, address) {
  if (!Array.isArray(raw)) throw new Error('轉帳紀錄格式不符');
  const me = address.toLowerCase();
  return raw.flatMap(({ time, delta: d }) => {
    /** @type {number} */
    let signed;
    if (d.type === 'deposit') signed = num(d.usdc);
    else if (d.type === 'withdraw') signed = -num(d.usdc);
    else if (['send', 'spotTransfer', 'internalTransfer', 'subAccountTransfer'].includes(d.type)) {
      const from = String(d.user).toLowerCase() === me;
      const to = String(d.destination).toLowerCase() === me;
      if (from === to) return [];
      signed = num(d.usdcValue ?? d.usdc) * (to ? 1 : -1);
    } else return [];
    if (Math.abs(signed) < 1000) return [];
    return [{ t: num(time), address, text: `${signed > 0 ? '轉入' : '轉出'} ${money(Math.abs(signed))}` }];
  });
}

/** What the owner holds outside the main perp account. @param {any} spot @param {any} subs @returns {Record<string, number>} */
export function holdingsElsewhere(spot, subs) {
  if (!Array.isArray(spot?.balances)) throw new Error('現貨格式不符');
  /** @type {Record<string, number>} */
  const other = {};
  /** @param {string} coin @param {number} size */
  const add = (coin, size) => { other[coin] = (other[coin] ?? 0) + size; };
  /** @type {Record<string,string>} */
  const wrapped = { UBTC: 'BTC', UETH: 'ETH', USOL: 'SOL' };
  for (const b of spot.balances) add(wrapped[b.coin] ?? b.coin, num(b.total));
  for (const s of subs ?? []) for (const p of parsePositions(s.clearinghouseState)) add(p.coin, p.size);
  return other;
}

/** Coins held the opposite way elsewhere. @param {Position[]} positions @param {Record<string, number>} elsewhere */
export function findHedges(positions, elsewhere) {
  return positions
    .filter((p) => (elsewhere[p.coin] ?? 0) * -Math.sign(p.size) >= Math.abs(p.size) * HEDGE_SHARE)
    .map((p) => p.coin);
}

/** @param {number} v */
export function money(v) {
  const a = Math.abs(v);
  const s = a >= 1e8 ? `${(a / 1e8).toFixed(2)}億` : a >= 1e4 ? `${Math.round(a / 1e4)}萬` : String(Math.round(a));
  return `${v < 0 ? '-' : ''}$${s}`;
}
