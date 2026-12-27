// What a follower should know about an account before copying it. Pure: no network.
// Every number here is a description of the past or of the present book, never advice.

import { DAY } from './core.js';

/** @typedef {import('./core.js').Position} Position */
/**
 * @typedef {{
 *   equity:number|null, allTimePnl:number|null,
 *   net:number, gross:number, upnlPct:number|null,
 *   top:{coin:string, long:boolean, value:number, entry:number, hedgedPct:number}|null,
 *   otherNotional:number, stops:number|null,
 *   trips:number, unpaired:number, winRate:number|null, profitFactor:number|null,
 *   holdHours:number|null, worstPct:number|null, adds:number, addsLosing:number,
 *   liquidations:number, coins:string[], longShare:number|null,
 *   fillsFrom:number|null, fillsCapped:boolean, sameAs:number|null, ranks:number[]
 * }} Insight
 */

const EPS = 1e-9;
const LIQUIDATION_WINDOW = 10 * 60_000;
export const MIN_TRIPS = 20; // fewer round trips than this: no win rate, it would look more solid than it is
const WRAPPED = /** @type {Record<string,string>} */ ({ UBTC: 'BTC', UETH: 'ETH', USOL: 'SOL' });

/** @param {unknown} v */
const n = (v) => {
  const x = Number(v);
  if (!Number.isFinite(x)) throw new Error(`not a number: ${v}`);
  return x;
};

/** @param {number[]} xs */
const median = (xs) => {
  const s = [...xs].sort((a, b) => a - b);
  return s.length % 2 ? s[(s.length - 1) / 2] : (s[s.length / 2 - 1] + s[s.length / 2]) / 2;
};

/**
 * Round trips from fills: a trip starts when a coin goes from flat to a position and ends when it is flat again.
 * A coin already held at the first fill cannot be paired and is counted in `unpaired`.
 * @param {any[]} fills oldest first @param {string} user
 */
export function tripsOf(fills, user) {
  /** @type {Map<string, {open:number, pnl:number, avg:number, size:number, known:boolean, orders:Set<unknown>}>} */
  const book = new Map();
  /** @type {{coin:string, hours:number, pnl:number}[]} */
  const trips = [];
  const seen = new Set();
  let unpaired = 0, adds = 0, addsLosing = 0, longNtl = 0, shortNtl = 0;
  /** One liquidation closes several coins in several fills: count the event, not the fills. @type {Set<number>} */
  const liquidated = new Set();
  /** @type {Map<string, number>} */
  const volume = new Map();
  for (const f of fills) {
    const coin = String(f.coin);
    const px = n(f.px), sz = n(f.sz), start = n(f.startPosition), t = n(f.time);
    const signed = f.side === 'B' ? sz : -sz;
    const after = start + signed;
    const dir = String(f.dir ?? '');
    if (!/Long|Short/.test(dir)) continue; // spot buys and sells are not trades to copy
    volume.set(coin, (volume.get(coin) ?? 0) + px * sz);
    if (String(f.liquidation?.liquidatedUser ?? '').toLowerCase() === user.toLowerCase()) liquidated.add(Math.floor(t / LIQUIDATION_WINDOW));
    let cur = book.get(coin);
    if (!seen.has(coin)) {
      seen.add(coin);
      if (Math.abs(start) > EPS) { unpaired++; cur = { open: t, pnl: 0, avg: 0, size: start, known: false, orders: new Set() }; book.set(coin, cur); }
    }
    if (!cur || Math.abs(start) <= EPS) { cur = { open: t, pnl: 0, avg: px, size: 0, known: true, orders: new Set([f.oid ?? f.tid]) }; book.set(coin, cur); }
    const opening = Math.abs(after) > Math.abs(start) + EPS && Math.sign(after) === Math.sign(start || after);
    if (opening) {
      if (after > 0) longNtl += px * sz; else shortNtl += px * sz;
      // One order fills in many pieces. An add is a new order that makes the position bigger,
      // judged by the price of its first fill against the average entry before it.
      if (cur.known && Math.abs(start) > EPS && !cur.orders.has(f.oid ?? f.tid)) {
        adds++;
        // adding at a worse price than the average entry: buying lower on a long, selling higher on a short
        if ((start > 0 && px < cur.avg) || (start < 0 && px > cur.avg)) addsLosing++;
      }
      cur.orders.add(f.oid ?? f.tid);
      if (cur.known) cur.avg = (cur.avg * Math.abs(start) + px * sz) / Math.abs(after);
    }
    cur.pnl += n(f.closedPnl ?? 0) - n(f.fee ?? 0);
    cur.size = after;
    if (Math.abs(after) <= EPS || Math.sign(after) !== Math.sign(start || after)) {
      if (cur.known) trips.push({ coin, hours: (t - cur.open) / 36e5, pnl: cur.pnl });
      book.delete(coin);
      // a flip opens the next trip with what is left
      if (Math.abs(after) > EPS) book.set(coin, { open: t, pnl: 0, avg: px, size: after, known: true, orders: new Set([f.oid ?? f.tid]) });
    }
  }
  const coins = [...volume.entries()].sort((a, b) => b[1] - a[1]).slice(0, 3).map(([c]) => c);
  return { trips, unpaired, adds, addsLosing, liquidations: liquidated.size, coins, longShare: longNtl + shortNtl > 0 ? longNtl / (longNtl + shortNtl) : null };
}

/**
 * @param {{address:string, positions:Position[], other:Position[]|null, entries:Record<string, number>,
 *   spot:any|null, orders:any[]|null, fills:any[]|null, fillsCapped:boolean, equity:number|null, allTimePnl:number|null}} a
 * @returns {Insight}
 */
export function insightOf(a) {
  const all = [...a.positions, ...(a.other ?? [])];
  const signed = (/** @type {Position} */ p) => Math.sign(p.size) * p.value;
  const top = all.length ? all.reduce((m, p) => (p.value > m.value ? p : m)) : null;
  /** @type {Record<string, number>} */
  const held = {};
  for (const b of a.spot?.balances ?? []) {
    const coin = WRAPPED[b.coin] ?? String(b.coin);
    held[coin] = (held[coin] ?? 0) + n(b.total);
  }
  /** Share of a position offset by spot of the same coin held in this address. Only shorts can be. */
  const offset = (/** @type {Position} */ p) => Math.max(0, Math.min(1, ((held[p.coin] ?? 0) * -Math.sign(p.size)) / Math.abs(p.size)));
  const hedged = top ? offset(top) : 0;
  const t = a.fills ? tripsOf(a.fills, a.address) : null;
  const wins = t ? t.trips.filter((x) => x.pnl > 0) : [];
  const losses = t ? t.trips.filter((x) => x.pnl < 0) : [];
  const enough = t !== null && t.trips.length >= MIN_TRIPS;
  const lost = losses.reduce((s, x) => s - x.pnl, 0);
  const upnl = all.reduce((s, p) => s + p.upnl, 0);
  const round = (/** @type {number} */ v, /** @type {number} */ d) => Number(v.toFixed(d));
  return {
    equity: a.equity === null ? null : Math.round(a.equity),
    allTimePnl: a.allTimePnl === null ? null : Math.round(a.allTimePnl),
    net: Math.round(all.reduce((s, p) => s + signed(p) * (1 - offset(p)), 0)),
    gross: Math.round(all.reduce((s, p) => s + p.value, 0)),
    upnlPct: a.equity && a.equity > 0 ? round((upnl / a.equity) * 100, 1) : null,
    top: top && { coin: top.coin, long: top.size > 0, value: Math.round(top.value), entry: a.entries[top.coin] ?? 0, hedgedPct: Math.round(hedged * 100) },
    otherNotional: Math.round((a.other ?? []).reduce((s, p) => s + p.value, 0)),
    stops: a.orders === null ? null : a.orders.filter((o) => o.isTrigger && /Stop/i.test(String(o.orderType))).length,
    trips: t ? t.trips.length : 0,
    unpaired: t ? t.unpaired : 0,
    winRate: enough ? round((wins.length / /** @type {NonNullable<typeof t>} */ (t).trips.length) * 100, 0) : null,
    profitFactor: enough && lost > 0 ? round(wins.reduce((s, x) => s + x.pnl, 0) / lost, 2) : null,
    holdHours: t && t.trips.length ? round(median(t.trips.map((x) => x.hours)), 1) : null,
    worstPct: t && losses.length && a.equity && a.equity > 0 ? round((Math.min(...losses.map((x) => x.pnl)) / a.equity) * 100, 1) : null,
    adds: t ? t.adds : 0,
    addsLosing: t ? t.addsLosing : 0,
    liquidations: t ? t.liquidations : 0,
    coins: t ? t.coins : [],
    longShare: t && t.longShare !== null ? round(t.longShare * 100, 0) : null,
    fillsFrom: a.fills && a.fills.length ? n(a.fills[0].time) : null,
    fillsCapped: a.fillsCapped,
    sameAs: null,
    ranks: [],
  };
}

/**
 * Two accounts holding the same sizes in two or more coins are almost certainly one operator.
 * @param {{rank:number, sizes:Record<string, number>}[]} accounts best first
 * @returns {Map<number, number>} rank -> the better rank it duplicates
 */
export function duplicates(accounts) {
  const out = new Map();
  for (let i = 0; i < accounts.length; i++) {
    for (let j = 0; j < i; j++) {
      const a = accounts[i].sizes, b = accounts[j].sizes;
      const same = Object.keys(a).filter((c) => b[c] !== undefined && Math.abs(a[c] - b[c]) <= Math.abs(a[c]) * 1e-6);
      if (same.length >= 2 && !out.has(accounts[i].rank)) out.set(accounts[i].rank, out.get(accounts[j].rank) ?? accounts[j].rank);
    }
  }
  return out;
}

/**
 * How much the board is one bet.
 * @param {{net:number, top:{coin:string, long:boolean}|null}[]} board
 */
export function consensusOf(board) {
  const long = board.filter((b) => b.net > 0).length;
  const short = board.filter((b) => b.net < 0).length;
  /** @type {Map<string, number>} */
  const count = new Map();
  for (const b of board) if (b.top) count.set(`${b.top.long ? 'L' : 'S'} ${b.top.coin}`, (count.get(`${b.top.long ? 'L' : 'S'} ${b.top.coin}`) ?? 0) + 1);
  const best = [...count.entries()].sort((a, b) => b[1] - a[1] || a[0].localeCompare(b[0]))[0];
  return { size: board.length, long, short, coin: best ? best[0].slice(2) : null, coinLong: best ? best[0][0] === 'L' : null, coinCount: best ? best[1] : 0 };
}

/**
 * Keep the last 7 daily ranks per address, one per Taipei day, oldest first.
 * @param {Record<string, {d:string, r:number}[]>} old @param {{address:string, rank:number}[]} ranked @param {number} now
 */
export function history(old, ranked, now) {
  const d = new Date(now + 8 * 36e5).toISOString().slice(0, 10);
  /** @type {Record<string, {d:string, r:number}[]>} */
  const out = {};
  for (const r of ranked) out[r.address] = [...(old[r.address] ?? []).filter((x) => x.d !== d), { d, r: r.rank }].slice(-7);
  return out;
}

export { DAY };
