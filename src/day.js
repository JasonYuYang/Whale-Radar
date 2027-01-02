// Words for what happened in the last 24 hours, and for how many are on each side. Pure: no network, no DOM.
// Its own file, so a cached copy of an older module can never be missing something the page needs.

/** @typedef {{coin:string, was:number, now:number}} Change   dollars at the current price, long above zero; a move in the price alone is no change */
/** @typedef {{t:number, changes:Change[]|null, cut:boolean}} Day   cut: too many trades to know where the 24 hours began, so nothing is said about them; changes null: the read failed */

export const CHANGE_USD = 250_000;     // the same size as `eventUsd` in backtest/engine.js; a test holds them together
export const DUST_USD = 10_000;        // for counting sides only: a few hundred dollars left over is not a side; the page says so
export const FILLS_LIMIT = 2000;       // the most trades in one answer. A full one proves nothing: the exchange also drops all but an account's last 10,000

/** Every time on screen is Taiwan time, whatever the phone is set to. Read the result with the getUTC… methods. @param {number} t */
export const taipei = (t) => new Date(t + 8 * 36e5);
const two = (/** @type {number} */ n) => String(n).padStart(2, '0');
/** "14:05" today, "1/2 14:05" on any other day. @param {number} t @param {number} [now] */
export function clock(t, now = Date.now()) {
  const d = taipei(t), sameDay = d.toISOString().slice(0, 10) === taipei(now).toISOString().slice(0, 10);
  return `${sameDay ? '' : `${d.getUTCMonth() + 1}/${d.getUTCDate()} `}${two(d.getUTCHours())}:${two(d.getUTCMinutes())}`;
}

/** @param {number} v */
export const price = (v) => (Math.abs(v) >= 1000 ? Math.round(v).toLocaleString('en-US') : Math.abs(v) >= 1 ? v.toFixed(2) : String(Number(v.toPrecision(4))));

/** @param {number} x */
const side = (x) => (x > 0 ? '多單' : '空單');
/** @param {Change} c @param {(v:number)=>string} money */
export function changeText({ coin, was, now }, money) {
  const a = money(Math.abs(was)), b = money(Math.abs(now));
  if (!was) return `新開 ${coin} ${side(now)} ${b}`;
  if (!now) return `平掉 ${coin} ${side(was)} ${a}`;
  if (was * now < 0) return `${coin} 由${side(was)} ${a} 反手成${side(now)} ${b}`;
  const bigger = Math.abs(now) > Math.abs(was);
  if (a === b) return `${coin} ${side(now)} ${b}，${bigger ? '加' : '減'}了 ${money(Math.abs(now - was))}`;     // too close for the rounding to show
  return `${coin} ${side(now)}由 ${a} ${bigger ? '加' : '減'}到 ${b}`;
}

/**
 * One sentence about 24 hours. Not being able to read it is never written as nothing having happened.
 * @param {Change[]|null|undefined} changes @param {{money:(v:number)=>string, scope?:string, min?:number, max?:number, cut?:boolean}} o
 */
export function dayText(changes, { money, scope = '', min = CHANGE_USD, max = 2, cut = false }) {
  if (!changes) return '24 小時內的變動讀不到';
  if (cut) return '24 小時內成交太多，變動讀不完整';
  if (!changes.length) return `24 小時內${scope}沒有超過 ${money(min)} 的變動`;
  const more = changes.length - max;
  return `24 小時內：${changes.slice(0, max).map((c) => changeText(c, money)).join('、')}${more > 0 ? `，另有 ${more} 筆變動` : ''}`;
}

/**
 * What an account's own trades did to each coin of the main market, from its trades of the last 24 hours and what it holds now.
 * @param {any[]} fills @param {{coin:string, size:number, price:number}[]} positions @param {number} [min] @returns {Change[]}
 */
export function changesFrom(fills, positions, min = CHANGE_USD) {
  /** @type {Map<string, {time:number, start:number, last:number, px:number}>} */
  const seen = new Map();
  for (const f of fills) {
    const coin = String(f.coin), time = Number(f.time), start = Number(f.startPosition), px = Number(f.px);
    if (/[@/:]/.test(coin)) continue;     // spot and the other markets
    if (![time, start, px].every(Number.isFinite)) throw new Error('成交格式不符');
    const s = seen.get(coin);
    if (!s) { seen.set(coin, { time, start, last: time, px }); continue; }
    // One order can fill many times in the same millisecond, in any order: the holding before it is the far end of its direction.
    if (time < s.time) { s.time = time; s.start = start; } else if (time === s.time) s.start = f.side === 'B' ? Math.min(s.start, start) : Math.max(s.start, start);
    if (time >= s.last) { s.last = time; s.px = px; }
  }
  return [...seen].map(([coin, s]) => {
    const p = positions.find((x) => x.coin === coin), at = p ? p.price : s.px;
    return { coin, was: Math.round(s.start * at) + 0, now: Math.round((p?.size ?? 0) * at) + 0 };
  }).filter((c) => Math.abs(c.now - c.was) >= min).sort((a, b) => Math.abs(b.now - b.was) - Math.abs(a.now - a.was));
}

/**
 * How many accounts are long and short each coin, and with how much. Accounts that could not be read are counted apart, never as flat.
 * @param {{coins?:Record<string, number>|null}[]} rows
 */
export function tally(rows) {
  /** @type {Map<string, {coin:string, long:number, short:number, longUsd:number, shortUsd:number}>} */
  const by = new Map();
  let unread = 0;
  for (const r of rows) {
    if (!r.coins) { unread++; continue; }
    for (const [coin, v] of Object.entries(r.coins)) {
      if (Math.abs(v) < DUST_USD) continue;
      const c = by.get(coin) ?? { coin, long: 0, short: 0, longUsd: 0, shortUsd: 0 };
      if (v > 0) { c.long++; c.longUsd += v; } else { c.short++; c.shortUsd -= v; }
      by.set(coin, c);
    }
  }
  return { unread, coins: [...by.values()].sort((a, b) => b.longUsd + b.shortUsd - a.longUsd - a.shortUsd) };
}

/** The largest holding on the other side from `long`, so that one direction never hides the other. @param {Record<string, number>|null|undefined} coins @param {boolean} long */
export function against(coins, long) {
  const v = Object.entries(coins ?? {}).filter(([, x]) => Math.abs(x) >= DUST_USD && (long ? x < 0 : x > 0)).sort((a, b) => Math.abs(b[1]) - Math.abs(a[1]))[0];
  return v ? { coin: v[0], usd: v[1] } : null;
}

/** What one of my own accounts did, or null when it was not read within the last hour. @param {Record<string, Day>|undefined} days @param {string} address @param {number} now */
export function dayOf(days, address, now) {
  const d = days?.[address];
  return d && now - d.t < 36e5 ? d : null;
}
