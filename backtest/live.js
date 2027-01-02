// @ts-nocheck
// Hourly data after the fixed snapshot: reading it from the exchange, judging its health, and the daily public record.
// No file or network code here. scripts/update-live.js passes in the API and writes the results; the page reuses status().
export const HOUR = 3600e3, INCOMPLETE = '資料不完整，無法判斷風險', QUIET = '今天沒有新的風險警示';
const key = x => `${x.tid}|${x.oid}|${x.side}`, clean = v => +v.toFixed(10);
const near = (a, b) => Math.abs(a - b) <= 1e-9 + 1e-7 * Math.max(Math.abs(a), Math.abs(b)), same = (a, b) => !!a && !!b && a.every((x, k) => near(x, b[k]));
const iso = h => new Date(h * HOUR).toISOString().slice(0, 16) + 'Z', dayOf = h => new Date(h * HOUR).toISOString().slice(0, 10);
export { iso, dayOf };

/** One list of fills in [from, to]. Reads on until a page brings nothing new: "fewer than 2,000 means done" left most accounts incomplete before. */
async function allPages(read, user, from, to, maxPages) {
  const out = [], seen = new Set(); let t = from;
  for (let page = 0; page < maxPages; page++) {
    const f = (await read(user, t, to)).filter(x => !seen.has(key(x)));
    if (!f.length) return { fills: out, complete: true };
    for (const x of f) { seen.add(key(x)); out.push(x); t = Math.max(t, x.time); }
  }
  return { fills: out, complete: false };
}
const FULL_LIST = 9900;     // the exchange serves only the latest 10,000 fills of a list
/**
 * Every fill in [from, to]. The exchange keeps the slices of TWAP orders in a list of their own; no fill is in both, and both move the holdings.
 * until: when a list hit the page limit, the time it stopped at, else null. No fill after it is returned, since the other list alone does not tell the whole story.
 * reach: when a list is as long as the exchange keeps, the time of its first fill. Older ones may be missing.
 */
export async function allFills(api, user, from, to, maxPages = 12) {
  const lists = await Promise.all([api.fills, api.twaps].map(read => allPages(read, user, from, to, maxPages))), times = l => l.fills.map(x => x.time);
  const stops = lists.filter(l => !l.complete).map(l => Math.max(...times(l))), starts = lists.filter(l => l.fills.length >= FULL_LIST).map(l => Math.min(...times(l)));
  const until = stops.length ? Math.min(...stops) : null, fills = lists.flatMap(l => l.fills);
  return { fills: until === null ? fills : fills.filter(x => x.time <= until), until, reach: starts.length ? Math.max(...starts) : null };
}

/** Coins held at the end of each hour first..to: startPosition plus or minus sz, in time order, taking the value after the hour's last fill. */
export function replay(fills, coins, start, first, to) {
  const ix = new Map(coins.map((c, k) => [c, k])), cur = start.slice(), out = [], met = new Set(); let drift = 0, p = 0;
  const fs = fills.filter(x => ix.has(x.coin)).map((x, n) => [x.time, n, x]).sort((a, b) => a[0] - b[0] || a[1] - b[1]);
  for (let h = first; h <= to; h++) {
    for (; p < fs.length && fs[p][0] < (h + 1) * HOUR; p++) {
      const x = fs[p][2], k = ix.get(x.coin), s0 = +x.startPosition;
      if (!met.has(k)) { met.add(k); if (cur[k] !== null && !near(cur[k], s0)) drift++; }   // the exchange started from another size than ours: fills we never saw
      cur[k] = clean(s0 + (x.side === 'B' ? 1 : -1) * +x.sz);
    }
    out.push(cur.slice());
  }
  return { out, drift, end: cur };
}
const holding = (st, coins) => { const m = new Map(st.assetPositions.map(p => [p.position.coin, +p.position.szi])); return coins.map(c => m.get(c) || 0); };
/** The equity published by the end of hour h, never a later one. Values under 10,000 USD are not used, as in the study. */
export function equityAt(points, h) { let best = null; for (const [t, v] of points) if (t <= (h + 1) * HOUR && +v > 1e4 && (!best || t >= best[1])) best = [+v, t]; return best; }

export const emptyState = data => ({ v: 1, last: data.h0 + data.T - 1, px: null, pos: data.accounts.map(() => null), at: data.accounts.map(() => null), rec: data.accounts.map(() => null), eq: data.accounts.map(() => null), eqAt: data.accounts.map(() => null), res: {}, missing: [], files: [], record: { start: null, official: null, days: 0, missed: [], last: null } });

/**
 * Read the hours that ended since state.last. Returns the new hour records and the next state; nothing is written here.
 * api: { fills(user, from, to), twaps(user, from, to), state(user), portfolio(user), candles(coin, from, to), funding(coin, from) }, each already rate-limited and retried.
 */
export async function collect({ api, data, state, now, clock = () => now, maxHours = 48, maxPages = 12, each = async (items, fn) => { for (const x of items) await fn(x); }, slots = 12 }) {
  const { coins, accounts, h0, T } = data, K = coins.length, base = h0 + T, boot = !state, st = structuredClone(state || emptyState(data));
  st.eqAt ??= st.eq.map(e => e ? Math.floor(e[1] / HOUR) : st.last);       // written by a version that did not keep this
  const first = st.last + 1, done = Math.floor(now / HOUR) - 1; let to = Math.min(done, first + maxHours - 1), n = to - first + 1;
  const stats = { at: now, first, to, hours: Math.max(0, n), quick: 0, read: 0, failed: 0, capped: 0, lost: 0, off: 0, drift: 0, equityRead: 0, equityFailed: 0, more: false };
  if (n <= 0) return { hours: [], state: st, stats };
  // prices at the end of each hour (the next hour's open) and the funding stamped there; without these no hour can be written
  const open = [], fund = [];
  for (const c of coins) {
    const o = new Map((await api.candles(c, (first - 1) * HOUR, (to + 1) * HOUR)).map(x => [Math.floor(x.t / HOUR), +x.o])), f = new Map((await api.funding(c, (first - 1) * HOUR)).map(x => [Math.floor(x.time / HOUR), +x.fundingRate]));
    if (!o.size || !f.size) throw Error(`the exchange returned no prices or no funding for ${c}`);   // an empty answer is a failed read, not a quiet market
    open.push(o); fund.push(f);
  }
  // The newest hour needs the next hour's open and the funding paid at its end. Right after the hour turns these can be late:
  // wait for the next run rather than write a carried-forward price that could never be corrected. After 30 minutes, go on without.
  if (to === done && now - (to + 1) * HOUR < 30 * 60e3 && coins.some((_, k) => (open[k].size && !open[k].has(to + 1)) || (fund[k].size && !fund[k].has(to + 1)))) { to--; n--; stats.held = 1; }
  stats.to = to; stats.hours = Math.max(0, n); stats.more = done > to && !stats.held;
  if (n <= 0) return { hours: [], state: st, stats };
  const px = [], fd = []; let lastPx = st.px || coins.map((_, k) => data.price[k][T] ?? null);
  for (let h = first; h <= to; h++) { lastPx = coins.map((_, k) => open[k].get(h + 1) ?? lastPx[k]); px.push(lastPx.map(v => v === null ? null : +v.toPrecision(6))); fd.push(coins.map((_, k) => +(fund[k].get(h + 1) ?? 0).toPrecision(3))); }
  const hours = px.map((p, i) => ({ h: first + i, px: p, fd: fd[i], pos: {}, eq: {}, miss: [] }));
  const seam = boot ? { h: base - 1, seam: true, fd: coins.map((_, k) => +(fund[k].get(base) ?? 0).toPrecision(3)), pos: {}, eq: {} } : null;
  // positions
  const got = accounts.map(() => null);     // per row: the coins held at the end of each target hour, null where unknown
  await each(accounts.map((_, r) => r), async r => {
    const a = accounts[r], fresh = st.at[r] === null;
    try {
      // Holdings first, then every fill up to this moment. Asked in this order, a trade made between the two calls shows up as a fill.
      const asked = clock(), cur = holding(await api.state(a), coins);
      if (!fresh && st.at[r] === st.last && n <= 2 && same(cur, st.pos[r])) { got[r] = hours.map(() => st.pos[r]); delete st.res[r]; stats.quick++; return; }   // one or two hours behind and nothing moved: skip the fills
      // An account that hit the page limit last time carries on from its last fill, with the holdings as they were after it.
      const res = st.res[r], from = fresh ? first : st.at[r] + 1, f = await allFills(api, a, res ? res[0] : from * HOUR, clock(), maxPages); stats.read++;
      // The exchange serves only an account's latest 10,000 fills. With that many since we last knew it, older fills may be out of reach:
      // nothing is known up to the hour of the first fill we can see, and from there the account starts again like a new one (as in the study).
      const lost = !res && f.reach !== null ? Math.floor(f.reach / HOUR) : null, anew = fresh || lost !== null; if (lost !== null) { stats.lost++; f.fills = f.fills.filter(x => x.time >= f.reach); }     // before that only one of the two lists is there
      let start = anew ? null : res ? res[1] : st.pos[r];
      // A coin with any fill starts from that fill's startPosition; a coin with none is what the exchange reports now, since nothing moved it.
      if (anew) { const firstOf = new Map(); for (const x of [...f.fills].sort((x, y) => x.time - y.time)) if (!firstOf.has(x.coin)) firstOf.set(x.coin, +x.startPosition); start = coins.map((c, k) => firstOf.has(c) ? firstOf.get(c) : cur[k]); if (seam && lost === null) { seam.pos[r] = start; st.rec[r] = start; } }
      const rp = replay(f.fills, coins, start, from, to); stats.drift += rp.drift > 0;
      let upto = to; delete st.res[r]; if (f.until !== null) { const t = f.until; stats.capped++; upto = Math.min(to, Math.floor(t / HOUR) - 1); st.res[r] = [t, replay(f.fills, coins, start, from, Math.floor(t / HOUR)).end]; }   // past the page limit: unknown from the hour of the last fill we have
      got[r] = hours.map(x => x.h <= upto && !(lost !== null && x.h <= lost) ? rp.out[x.h - from] : null);
      // The fills must add up to what the exchange reports. A change that appears in neither list leaves them apart. As in the study, a coin more
      // than 1% off means the holdings are not known: these hours stay unknown, and the account starts again from what the exchange reports now.
      if (f.until === null) { const fin = replay(f.fills, coins, start, from, Math.floor(clock() / HOUR) + 1).end, moving = new Set(f.fills.filter(x => x.time >= asked - 5e3).map(x => x.coin));
        if (coins.some((c, k) => !moving.has(c) && Math.abs(fin[k] - cur[k]) > .01 * Math.max(Math.abs(fin[k]), Math.abs(cur[k])))) { stats.off++; got[r] = null; st.res[r] = [asked, cur]; st.at[r] = Math.floor(asked / HOUR) - 1; st.pos[r] = cur; } }
    } catch (e) { stats.failed++; stats.error = String(e).slice(0, 120); got[r] = null; }
  });
  for (let r = 0; r < accounts.length; r++) {
    hours.forEach((x, i) => {
      const p = got[r] && got[r][i]; if (!p) { x.miss.push(r); return; }
      if (!same(st.rec[r], p)) { x.pos[r] = st.rec[r] ? Object.fromEntries(p.map((v, k) => [k, v]).filter(([k, v]) => !near(v, st.rec[r][k]))) : p; st.rec[r] = p; }
      if (st.at[r] === null || st.at[r] < x.h) { st.at[r] = x.h; st.pos[r] = p; }
    });
  }
  // equity: each account is re-read on its own hour of the 12-hour cycle, and the value used is the last one published by the end of that hour.
  // The same rule gives the same numbers whether the hours are written one by one or caught up later.
  const due = accounts.map((_, r) => hours.filter(x => x.h % slots === r % slots || st.eq[r] === null).map(x => x.h));   // an account with no usable equity yet is tried every hour
  await each(accounts.map((_, r) => r).filter(r => due[r].length), async r => {
    try {
      const pf = new Map(await api.portfolio(accounts[r])).get('month').accountValueHistory; stats.equityRead++; st.eqAt[r] = to;
      for (const h of due[r]) { if (st.eq[r] !== null && h % slots !== r % slots) continue; const e = equityAt(pf, h); if (e && !(st.eq[r] && st.eq[r][0] === e[0] && st.eq[r][1] === e[1])) { st.eq[r] = e; hours[h - first].eq[r] = e; } }
    } catch (e) { stats.equityFailed++; }
  });
  st.last = to; st.px = px.at(-1);
  stats.unread = hours.at(-1).miss.length; stats.noEquity = st.eq.filter(e => e === null).length;
  return { hours, seam, state: st, stats };
}

/** Spot check: do the holdings we rebuilt from fills match what the exchange reports now, once the fills since the last hour are applied? */
export async function verify({ api, data, state, clock, rows }) {
  const out = [];
  for (const r of rows) {
    try {
      const a = data.accounts[r], asked = clock(), real = holding(await api.state(a), data.coins), f = await allFills(api, a, (state.last + 1) * HOUR, clock());
      const moving = new Set(f.fills.filter(x => x.time >= asked - 5e3).map(x => x.coin));     // traded while we were asking: the two answers are not of the same moment
      const ours = replay(f.fills, data.coins, state.pos[r], state.last + 1, Math.floor(clock() / HOUR)).end, bad = data.coins.filter((c, k) => !moving.has(c) && !near(ours[k], real[k]));
      out.push({ a, held: data.coins.filter((_, k) => real[k]).length, fillsSince: f.fills.length, match: !bad.length, differs: bad.map(c => ({ coin: c, ours: ours[data.coins.indexOf(c)], exchange: real[data.coins.indexOf(c)] })) });
    } catch (e) { out.push({ a: data.accounts[r], error: String(e).slice(0, 80) }); }
  }
  return out;
}
/** Five accounts to check this hour: ones that hold something, a different handful each hour. */
export function sample(state, n = 5) { const held = state.pos.map((p, r) => p && state.at[r] === state.last && p.some(Boolean) ? r : -1).filter(r => r >= 0), out = []; for (let i = 0; i < held.length && out.length < n; i++) { const r = held[(state.last * 7 + i * 53) % held.length]; if (!out.includes(r)) out.push(r); } return out; }

export const EQUITY_HOURS = 48;     // an equity last read longer ago than this says nothing about the account now
/** Accounts whose holdings or equity cannot be read. An account that answers but has no usable equity (under 10,000 USD) has been read. */
export const unread = (state, miss) => { const out = new Set(miss); state.eqAt.forEach((h, r) => { if (h === null || state.last - h > EQUITY_HOURS) out.add(r); }); return out.size; };

/** Is the data good enough to say anything about risk? Readers call this with their own clock, so a stopped job shows up without a new file. */
export function status(health, rule, now) {
  const why = []; if (!health) return { ok: false, why: ['沒有每小時資料'] };
  const behind = (now - (health.last + 1) * HOUR) / HOUR;
  if (behind > rule.health.staleHours) why.push(`已經 ${Math.floor(behind)} 小時沒有更新`);
  if (health.unread / health.total > rule.health.unreadShare) why.push(`${health.unread} 個帳戶讀不到，超過 ${rule.health.unreadShare * 100}%`);
  return { ok: !why.length, why, behind };
}

/** How an account trades, from the hours on record: leverage now, as a share of equity and capped at 3x like the rule. */
export function habits(M, j, look) {
  const { T, K, W, known } = M, i = T - 1; if (!known[j * T + i]) return { lev: null };
  let g = 0; for (let k = 0; k < K; k++) g += Math.abs(W[(j * T + i) * K + k]);   // the side is not taken from here: it comes from the full book, spot included (src/notes.js)
  return { lev: +g.toFixed(2) };
}
/**
 * How much of its equity an account trades in a day, over the last `look` days of hourly records: coins bought or sold, at the hour's price.
 * Taken from the recorded holdings, not from the weights, which also move when prices or equity do. A change across hours that could not
 * be read is not counted, since nobody knows when it happened. Null until there is a full day of records.
 */
export function turnover(hours, r, equity, look) {
  const real = hours.filter(x => !x.seam); if (!real.length || !(equity > 0)) return { turn: null, turnDays: null };
  const from = real.at(-1).h - look * 24; let pos = null, was = false, usd = 0, n = 0;
  for (const x of hours) {
    const v = x.pos && x.pos[r]; let next = pos; if (Array.isArray(v)) next = v; else if (v && pos) { next = pos.slice(); for (const k in v) next[k] = v[k]; }
    const known = !!next && !(x.miss || []).includes(r);
    if (!x.seam && x.h > from && known) { n++; if (was && pos) for (let k = 0; k < next.length; k++) usd += Math.abs(next[k] - pos[k]) * (x.px[k] || 0); }
    pos = next; was = known;
  }
  return n >= 24 ? { turn: +(usd / equity / n * 24).toFixed(2), turnDays: Math.max(1, Math.round(n / 24)) } : { turn: null, turnDays: null };
}
export const PLACES = 14;     // how many daily places back a listed account shows
/** The accounts that can be scored at hour i, best first. */
export const ranked = (M, E, rule, i) => { const s = E.scores(M, i, rule.look); return [...s.keys()].filter(j => s[j] > -Infinity).sort((a, b) => s[b] - s[a]); };
/** The list the fixed rule holds right now: the run's last selection, plus any selection hour the run itself has not reached yet. */
export function listNow(M, E, rule) {
  const r = E.run(M, { from: rule.from, to: M.T }), picks = r.log.map(x => ({ i: x.i, held: x.held }));
  for (let i = picks.at(-1).i + 24; i <= M.T; i += 24) picks.push({ i, held: E.pick(M, i, picks.at(-1).held, { n: rule.n, look: rule.look }).next });
  const { i: sel, held } = picks.at(-1);
  const back = picks.slice(-PLACES).map(x => ranked(M, E, rule, x.i)), order = back.at(-1), who = j => M.d.accounts[M.d.keep[j]];
  // days: selections in a row that kept the account on the list. places: its place at each of the last daily selections, oldest first, back to the last day it had none.
  const days = j => { let n = 0; while (n < picks.length && picks.at(-1 - n).held.includes(j)) n++; return n; };
  const places = j => { const v = back.map(o => o.indexOf(j) + 1); return v.slice(v.lastIndexOf(0) + 1); };
  const row = (j, held) => ({ a: who(j), place: order.indexOf(j) + 1, held, days: days(j), places: places(j), ...habits(M, j, rule.look) });
  const rows = held.map(j => row(j, true)).sort((a, b) => a.place - b.place).concat(order.filter(j => !held.includes(j)).map(j => row(j, false))).slice(0, 30);
  return { rule: rule.id, asof: M.d.h0 + M.T, selectedAt: M.d.h0 + sel, at: iso(M.d.h0 + sel), pool: order.length, total: M.d.accounts.length, rows, run: r };
}

const FULL = ['act', 'why', 'facts', 'steps', 'against', 'drop', 'until'];
/** alerts.json: the one line for the top of a screen and the full reasoning behind it. A card missing any required part is not shown. */
/**
 * What one account holds in the 12 coins at the last hour, and what it did over the 24 hours before, in dollars at the last price, so a move in
 * the price alone is no change. null means it could not be read at one of the two ends; that is not the same as flat, or as no change.
 */
export function bookOf(M, r, minUsd) {
  const at = i => i >= M.heldFrom && M.held[i - M.heldFrom]?.[r] || null, now = at(M.T - 1), was = at(M.T - 25), px = M.d.price.map(p => p[M.T]);
  const ok = v => !!v && v.every((x, k) => !x || px[k] > 0), usd = (v, k) => Math.round(v[k] * (px[k] || 0)) + 0;
  const coins = ok(now) ? Object.fromEntries(M.d.coins.map((c, k) => [c, usd(now, k)]).filter(x => x[1])) : null;
  const changes = coins && ok(was) ? M.d.coins.map((coin, k) => ({ coin, was: usd(was, k), now: usd(now, k) })).filter(x => Math.abs(x.now - x.was) >= minUsd).sort((a, b) => Math.abs(b.now - b.was) - Math.abs(a.now - a.was)) : null;
  return { coins, changes };
}
export function alertsNow(M, S, rule, health, now) {
  const a = S.advise(M, M.T), ok = c => FULL.every(k => Array.isArray(c[k]) ? c[k].length : c[k]), cards = a.cards.filter(ok), st = status(health, rule, now);
  const risk = cards.filter(c => c.level === 'risk').map(c => c.coin);
  const line = !st.ok ? { code: 'incomplete', text: INCOMPLETE } : risk.length ? { code: 'risk', coins: risk, text: `急跌：${risk.slice(0, 2).join('、')}${risk.length > 2 ? ` 等 ${risk.length} 檔` : ''}，預期波動變大，方向不明` } : { code: 'none', text: QUIET };
  return { v: 1, rule: rule.id, asof: M.d.h0 + M.T, cardTimes: 'Asia/Taipei', dataTime: iso(M.d.h0 + M.T), goodUntil: iso(M.d.h0 + M.T + rule.health.staleHours), ifStale: INCOMPLETE, status: st.ok ? 'ok' : 'incomplete', why: st.why, line,
    cards: st.ok ? cards.map(c => ({ ...c, dataTime: iso(M.d.h0 + M.T) })) : [], hidden: a.cards.length - cards.length, quiet: st.ok ? a.quiet : [], ended: st.ok ? a.ended : [] };
}

const sd = v => { const m = v.reduce((a, b) => a + b, 0) / v.length; return Math.sqrt(v.reduce((a, x) => a + (x - m) ** 2, 0) / Math.max(1, v.length - 1)); };
const logs = (P, a, b) => { const v = []; for (let i = Math.max(1, a + 1); i <= b; i++) if (P[i - 1] && P[i]) v.push(Math.log(P[i] / P[i - 1])); return v; };
const pct3 = (E, v) => ({ p5: E.quantile(v, .05), p50: E.quantile(v, .5), p95: E.quantile(v, .95) });
/** The cards that appeared at each hour of (a, b]: a coin and level that the hour before did not have. */
function issued(M, S, a, b) {
  const out = []; let prev = new Set(S.brief(M, a).map(c => c.coin + c.level));
  for (let i = a + 1; i <= b; i++) { const cards = S.brief(M, i); for (const c of cards) if (!prev.has(c.coin + c.level)) out.push({ h: M.d.h0 + i, i, coin: c.coin, k: c.k, level: c.level, act: c.act, why: c.why, price: M.d.price[c.k][i] }); prev = new Set(cards.map(c => c.coin + c.level)); }
  return out;
}
/** Day N of the public record: the 24 hours from index F + 24(N-1). It can be written once the hour after it is recorded (T >= end + 1). */
export function recordDay(M, E, S, rule, F, N, ruleHash, missing = []) {
  const a = F + 24 * (N - 1), b = a + 24, h0 = M.d.h0; if (M.T < b + 1) return null;
  const r = E.run(M, { from: rule.from, to: b }), cut = (v, from, x) => v.slice(x - from), day = v => E.total(v.slice(-24));
  const mine = cut(r.rets, rule.from, F), rnd = []; for (let s = 0; s < 1000; s++) rnd.push(cut(E.run(M, { from: rule.from, to: b, seed: 1000 + s }).rets, rule.from, F));   // like the rule's own book: already invested when the record starts
  const starts = []; for (let o = 0; o < 24; o++) starts.push(E.total(cut(o ? E.run(M, { from: rule.from + o, to: b }).rets : r.rets, rule.from + o, F)));
  const btc = E.hold(M, 'BTC', F, b), L = r.log.filter(x => x.i <= a).at(-1), who = j => M.d.accounts[M.d.keep[j]], book = S.book(M, r, b);
  const out = issued(M, S, a, b).map(({ i, k, ...x }) => ({ ...x, at: iso(x.h), late: missing.includes(x.h - 1) || undefined }));
  const before = N > 1 ? issued(M, S, a - 24, a) : [], P = k => M.d.price[k];
  const outcomes = before.map(x => { const p = P(x.k), v0 = sd(logs(p, x.i - 336, x.i)), o = { h: x.h, at: iso(x.h), coin: x.coin, level: x.level, ret24: p[x.i + 24] / p[x.i] - 1, low24: Math.min(...p.slice(x.i, x.i + 25)) / p[x.i] - 1 };
    if (x.level === 'risk') o.volRatio = v0 ? sd(logs(p, x.i, x.i + 24)) / v0 : null; return o; });
  return { v: 1, rule: rule.id, ruleHash, day: N, date: dayOf(h0 + a), from: iso(h0 + a), to: iso(h0 + b), simulated: '模擬績效，不是實際交易',
    list: L.held.map(who), changed: L.i === a ? { added: L.added.map(who), dropped: L.dropped.map(who) } : null, pool: L.pool, total: M.d.accounts.length, flat: r.held.filter(j => M.known[j * M.T + b - 1] && !M.on[j * M.T + b - 1]).length, unread: r.held.filter(j => !M.known[j * M.T + b - 1]).length,
    book: { net: book.net, gross: book.gross, rows: book.rows.map(x => ({ coin: x.coin, w: x.w })) },
    ret: { day: day(mine), cum: E.total(mine) }, random: { day: pct3(E, rnd.map(day)), cum: pct3(E, rnd.map(E.total)) }, btc: { day: day(btc), cum: E.total(btc) },
    starts: { min: Math.min(...starts), max: Math.max(...starts) }, alerts: out, outcomes,
    missingHours: missing.filter(h => h >= h0 + a && h < h0 + b).map(iso) };
}
/**
 * The public record may start only after the hourly job has kept going for RECORD_AFTER hours in a row on main, with no more than
 * `staleHours` between runs and no hour written as missing. Otherwise its first days would mostly say "missed" because of the scheduler.
 * Once the start is set it is never moved: days lost after that stay in the record as missed.
 */
export const RECORD_AFTER = 24;
export function openRecord(rec, { rule, h0, before, last, at, ok, begun = false }) {
  const kept = ok && at - (before + 1) * HOUR <= rule.health.staleHours * HOUR;
  if (!kept) rec.cleanSince = last + 1; else rec.cleanSince ??= last;          // a break: start counting again from the next hour
  rec.clean = last + 1 - rec.cleanSince; rec.needs = RECORD_AFTER;
  if (begun || rec.opened) return rec;
  rec.start = null;
  if (kept && rec.clean >= RECORD_AFTER) { rec.start = recordStart(rule, h0, last + 1); rec.opened = iso(last + 1); }
  return rec;
}
/** The first selection hour at or after the given hour. */
export const recordStart = (rule, h0, firstLiveHour) => { let i = firstLiveHour - h0; while ((i - rule.from) % 24) i++; return i; };
/**
 * The record files that are due. One file a day, written once: a day whose file exists is left alone, and a day that could not be
 * written within the allowed delay after it ended is written as missed, without numbers, so the gap stays visible.
 */
export function recordFiles({ M, E, S, rule, ruleHash, rec, missing, now, exists }) {
  const files = [];
  for (let N = rec.days + 1; rec.start !== null; N++) {
    const day = recordDay(M, E, S, rule, rec.start, N, ruleHash, missing); if (!day) break;
    const name = `record/${day.date}.json`, due = (M.d.h0 + rec.start + 24 * N + 1) * HOUR, onTime = now - due <= rule.health.staleHours * HOUR; rec.days = N;
    if (exists(name)) continue;
    const body = onTime ? { ...day, written: new Date(now).toISOString() } : { v: 1, rule: rule.id, ruleHash, day: N, date: day.date, from: day.from, to: day.to, missed: true, why: `更新中斷，這一天沒有在期限內寫下（結束後下一個小時的資料到齊，再加 ${rule.health.staleHours} 小時）`, written: new Date(now).toISOString() };
    if (rec.test) body.test = '測試用，不是公開紀錄';
    files.push({ name, body });
    if (onTime) rec.last = { day: N, date: day.date, rule: day.ret.cum, random: day.random.cum.p50, btc: day.btc.cum, starts: day.starts }; else rec.missed.push(day.date);
  }
  return files;
}
