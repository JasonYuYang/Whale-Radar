// @ts-nocheck
// Backtest and suggestion engine. Runs in the browser and in Node (test.mjs checks it against study/robust.py).
// Every decision at hour i uses only data stamped at or before the end of hour i-1.
const FEE = 0.00065, ROUND_TRIP_BP = 13, CAP = 3, EVENT_USD = 2.5e5, MIN_ACTIVE = .25;
// The fixed rule lives in rule.json. These are the engine's own numbers; sameRule() refuses to run when the two disagree.
export const DEFAULTS = { n: 6, look: 14, every: 1, delay: 1, cost: 1, from: 337, keep: 10, feeBp: FEE * 1e4, leverageCap: CAP, eventUsd: EVENT_USD, minActive: MIN_ACTIVE };
export function sameRule(rule, d) {
  const bad = Object.keys(DEFAULTS).filter(k => rule[k] !== DEFAULTS[k]);
  if (rule.gate.bp !== ROUND_TRIP_BP) bad.push('gate.bp'); if (d.accounts.length !== rule.accounts) bad.push('accounts'); if (d.coins.join() !== rule.coins.join()) bad.push('coins');
  if (d.h0 !== rule.base.h0 || (d.fixedT ?? d.T) !== rule.base.T) bad.push('base'); if ((d.h0 + rule.from) % 24 !== rule.reselectHourUtc) bad.push('reselectHourUtc');
  if (bad.length) throw Error('rule.json does not match the engine: ' + bad.join(', ')); return rule;
}

export function load(d, bytes) {
  const A = d.keep.length, K = d.coins.length, T = d.T, kb = Math.ceil(T / 8);
  const known = new Uint8Array(A * T), W = new Float32Array(A * T * K);
  const q = new DataView(bytes.buffer, bytes.byteOffset + A * kb);
  for (let j = 0, p = 0; j < A; j++) {
    for (let i = 0; i < T; i++) known[j * T + i] = bytes[j * kb + (i >> 3)] >> (i & 7) & 1;
    for (let k = 0; k < K; k++) for (let i = 0, v = 0; i < T; i++, p += 2) { v = (v + q.getInt16(p, true)) << 16 >> 16; W[(j * T + i) * K + k] = v / 1000; }
  }
  return finish(d, A, known, W);
}
function finish(d, A, known, W) {
  const K = d.coins.length, T = d.T, R = new Float64Array(T * K), F = new Float64Array(T * K);
  // The fixed snapshot has no funding for its last hour, so that hour counts as zero. An hour read live comes with its closing price and funding,
  // and the selection made at its end must see its real return: otherwise the list published then could differ from the one the rule holds.
  const end = d.fixedT && T > d.fixedT ? T : T - 1;
  for (let k = 0; k < K; k++) for (let i = 0; i < T; i++) {
    const a = d.price[k][i], b = d.price[k][i + 1];
    R[i * K + k] = i < end && a && b ? b / a - 1 : 0; F[i * K + k] = i < end ? d.funding[k][i + 1] : 0;
  }
  const ar = new Float64Array(A * T), on = new Uint8Array(A * T);       // hourly return and "has a position" per account
  for (let j = 0; j < A; j++) for (let i = 0; i < T; i++) {
    let g = 0, s = 0;
    for (let k = 0; k < K; k++) { s += Math.abs(W[(j * T + i) * K + k]); if (i) g += W[(j * T + i - 1) * K + k] * R[i * K + k]; }
    ar[j * T + i] = g; on[j * T + i] = s > 0.1 ? 1 : 0;
  }
  return { d, A, K, T, known, W, R, F, ar, on, cache: new Map(), fixedT: d.fixedT ?? T };
}

// ---------- hours recorded after the fixed snapshot ----------
// `hours` are the records of the live-data day files, oldest first:
//   { h, px: end price per coin, fd: funding stamped at the end, pos: { row: coins held or { coin: size } }, eq: { row: [value, ms] }, miss: [rows not read] }
// Only what changed is listed, so the records are replayed in order. One record with `seam` carries the state at the end of the last fixed hour.
// Weights are coins x end price / equity, scaled down when they add up to more than 3x, like study/simulate.py.
// Whale events, herd and crowd counts use only the rows whose data was known at the end of the fixed snapshot (`base`).
const sig4 = x => +x.toPrecision(4), cents = x => Math.round(x * 100) / 100;
export function extend(M, hours, base = M.base) {
  const d0 = M.d, K = M.K, T0 = M.T, rows = d0.accounts.length, start = d0.h0 + T0;
  const seam = hours.find(x => x.seam && x.h === start - 1), add = [];
  for (const x of hours) if (!x.seam && x.h === start + add.length) add.push(x);        // contiguous from the snapshot; anything after a gap waits
  const T = T0 + add.length, keep = d0.keep.concat(d0.accounts.map((_, r) => r).filter(r => !d0.keep.includes(r))), A = keep.length, at = new Map(keep.map((r, j) => [r, j]));
  if (!base) { base = new Set(); for (let j = 0; j < M.A; j++) if (M.known[j * T0 + T0 - 1]) base.add(d0.keep[j]); }
  const known = new Uint8Array(A * T), W = new Float32Array(A * T * K);
  for (let j = 0; j < M.A; j++) { known.set(M.known.subarray(j * T0, (j + 1) * T0), j * T); W.set(M.W.subarray(j * T0 * K, (j + 1) * T0 * K), j * T * K); }
  const d = { ...d0, T, keep, fixedT: M.fixedT, price: d0.price.map(p => p.slice()), funding: d0.funding.map(f => f.slice()), events: d0.events.slice(), long: d0.long.map(v => v.slice()), short: d0.short.map(v => v.slice()), flow: d0.flow.map(v => v.slice()) };
  const pos = new Array(rows).fill(null), eq = new Float64Array(rows); let was = new Array(rows).fill(null);
  // holdings come whole (an array) the first time an account is read, afterwards only the coins that changed ({ coin index: size })
  const take = x => { for (const r in x.pos || {}) { const v = x.pos[r]; if (Array.isArray(v)) pos[r] = v; else if (pos[r]) { pos[r] = pos[r].slice(); for (const k in v) pos[r][k] = v[k]; } } for (const r in x.eq || {}) eq[r] = x.eq[r][0]; };
  if (seam) { take(seam); for (let k = 0; k < K; k++) if (seam.fd) d.funding[k][T0] = seam.fd[k]; was = pos.slice(); }
  const held = [was];     // coins held per account at the end of hour heldFrom + n; null = not read, which is not the same as flat
  add.forEach((x, n) => {
    const i = T0 + n, miss = new Set(x.miss || []), now = new Array(rows).fill(null); take(x);
    for (let k = 0; k < K; k++) { d.price[k][i + 1] = x.px[k]; d.funding[k][i + 1] = x.fd[k]; d.long[k][i] = 0; d.short[k][i] = 0; }
    const flow = new Float64Array(K);
    for (let r = 0; r < rows; r++) {
      const p = miss.has(r) ? null : pos[r]; now[r] = p; if (!p) continue;
      if (eq[r] > 0) {
        const j = at.get(r), w = new Float64Array(K); let lev = 0; for (let k = 0; k < K; k++) { w[k] = x.px[k] ? p[k] * x.px[k] / eq[r] : 0; lev += Math.abs(w[k]); }
        const s = Math.min(1, CAP / Math.max(lev, 1e-9)); known[j * T + i] = 1; for (let k = 0; k < K; k++) W[(j * T + i) * K + k] = Math.max(-32768, Math.min(32767, Math.round(w[k] * s * 1000))) / 1000;
      }
      if (!base.has(r)) continue;
      for (let k = 0; k < K; k++) {
        const o = d.price[k][i], b = p[k]; if (b > 0) d.long[k][i]++; else if (b < 0) d.short[k][i]++;
        if (!was[r] || !o) continue; const a = was[r][k]; if (a === b) continue; flow[k] += (b - a) * o;
        if (Math.abs(b - a) * o >= EVENT_USD) d.events.push([i, k, r, cents(a * o / 1e3), cents(b * o / 1e3)]);
      }
    }
    for (let k = 0; k < K; k++) d.flow[k][i] = sig4(flow[k] / 1e3);
    was = now; held.push(now);
  });
  d.events.sort((a, b) => a[0] - b[0] || a[1] - b[1] || a[2] - b[2]);
  return Object.assign(finish(d, A, known, W), { base, held, heldFrom: T0 - 1, liveHours: add.length, waiting: hours.filter(x => !x.seam && x.h >= start + add.length).length });
}

// Sharpe-like score of each account from the `look` days before hour i; -Infinity when the history is incomplete or mostly flat
export function scores(M, i, look) {
  const key = i * 100 + look; if (M.cache.has(key)) return M.cache.get(key);
  const out = new Float64Array(M.A), n = look * 24;
  for (let j = 0; j < M.A; j++) {
    let ok = i - n >= 0, act = 0; const day = new Float64Array(look);
    for (let h = i - n; ok && h < i; h++) { if (!M.known[j * M.T + h]) ok = false; act += M.on[j * M.T + h]; day[(h - i + n) / 24 | 0] += M.ar[j * M.T + h]; }
    if (!ok || act / n <= MIN_ACTIVE) { out[j] = -Infinity; continue; }
    const m = day.reduce((a, b) => a + b, 0) / look, sd = Math.sqrt(day.reduce((a, b) => a + (b - m) ** 2, 0) / (look - 1));
    out[j] = m / (sd + 1e-9);
  }
  M.cache.set(key, out); return out;
}

export function rng(seed) { let a = seed >>> 0; return () => { a = a + 0x6D2B79F5 | 0; let t = Math.imul(a ^ a >>> 15, 1 | a); t = t + Math.imul(t ^ t >>> 7, 61 | t) ^ t; return ((t ^ t >>> 14) >>> 0) / 4294967296; }; }

// One selection at hour i: the top n by score, except that whoever is already held stays until they fall out of the top `keep`.
export function pick(M, i, held, { n = 6, look = 14, ban = null, rand = null } = {}) {
  const keep = Math.round(n * 1.67), s = scores(M, i, look), order = [];
  for (let j = 0; j < M.A; j++) if (s[j] > -Infinity && !(ban && ban.has(j))) order.push(j);
  if (rand) for (let a = order.length - 1; a > 0; a--) { const b = rand() * (a + 1) | 0; [order[a], order[b]] = [order[b], order[a]]; }
  else order.sort((a, b) => s[b] - s[a]);
  const top = new Set(rand ? order : order.slice(0, keep)); let stay = held.filter(j => top.has(j)); if (rand) stay = stay.slice(0, n - 1);
  const had = new Set(stay); return { next: stay.concat(order.filter(j => !had.has(j))).slice(0, n), order };
}
// `fixed`: follow these accounts from start to end instead of selecting
export function run(M, { from, to, n = 6, look = 14, every = 1, delay = 1, cost = 1, seed = null, ban = null, fixed = null }) {
  const { K, T, W, R, F } = M, rand = seed === null ? null : rng(seed);
  let w = new Float64Array(K), held = [], fee = 0, fund = 0, swaps = 0, e = 1; const rets = [], q = [], who = new Map(), log = [], net = [], gross = [], coin = new Float64Array(K); let long = 0, short = 0;
  const end = Math.min(to, T - 1);
  for (let i = from; i < end; i++) {
    if ((i - from) % (24 * every) === 0) {
      const { next, order } = fixed ? { next: fixed, order: fixed } : pick(M, i, held, { n, look, ban, rand });
      if (held.length) swaps += next.filter(j => !held.includes(j)).length;
      if (!rand) log.push({ i, held: next, added: next.filter(j => !held.includes(j)), dropped: held.filter(j => !next.includes(j)), pool: order.length });
      held = next;
    }
    const t = new Float64Array(K);
    for (const j of held) for (let k = 0, o = (j * T + i - 1) * K; k < K; k++) t[k] += W[o + k] / held.length;
    q.push(t); const g = q.length > delay ? q[q.length - 1 - delay] : new Float64Array(K);
    let c = 0, r = 0, f = 0;
    for (let k = 0; k < K; k++) { const dlt = g[k] - w[k]; if (Math.abs(dlt) > 0.01) { w[k] = w[k] + dlt; c += Math.abs(dlt); } }
    c *= FEE * cost;
    let nt = 0, gr = 0;
    for (let k = 0; k < K; k++) { const x = R[i * K + k], g1 = w[k] * x; r += g1; f += w[k] * (1 + x) * F[i * K + k]; coin[k] += g1 * e; if (w[k] > 0) long += g1 * e; else short += g1 * e; nt += w[k]; gr += Math.abs(w[k]); }
    net.push(nt); gross.push(gr);
    if (!rand) for (const j of held) who.set(j, (who.get(j) || 0) + M.ar[j * T + i] / n);
    const x = r - f - c; fee += c * e; fund += f * e; e *= 1 + x;
    for (let k = 0; k < K; k++) w[k] = w[k] * (1 + R[i * K + k]) / (1 + x);
    rets.push(x);
  }
  return { rets, held, who, log, fee, fund, swaps, weights: w, net, gross, coin: [...coin], long, short };
}
export const total = r => r.reduce((a, x) => a * (1 + x), 1) - 1;
export const daily = r => { const o = []; for (let i = 0; i < r.length; i += 24) o.push(total(r.slice(i, i + 24))); return o; };
export const curve = r => { let e = 1; return daily(r).map(x => e *= 1 + x); };
export const drawdown = r => { let e = 1, p = 1, d = 0; for (const x of r) { e *= 1 + x; p = Math.max(p, e); d = Math.min(d, e / p - 1); } return d; };
export const quantile = (v, p) => { const s = Float64Array.from(v).sort(), x = (s.length - 1) * p, a = Math.floor(x); return s[a] + (s[Math.min(a + 1, s.length - 1)] - s[a]) * (x - a); };
export const mean = v => v.reduce((a, b) => a + b, 0) / v.length;

export function hold(M, coin, from, to) { const k = M.d.coins.indexOf(coin), o = []; for (let i = from; i < Math.min(to, M.T - 1); i++) o.push(M.R[i * M.K + k]); return o; }
export function market(M, from, to) { // buy and hold the coins equally
  const end = Math.min(to, M.T - 1), ks = M.d.coins.map((_, k) => k).filter(k => M.d.price[k][from]); let last = 1; const o = [];
  for (let i = from; i < end; i++) { const v = mean(ks.map(k => M.d.price[k][i + 1] / M.d.price[k][from])); o.push(v / last - 1); last = v; } return o;
}

const tq = f => { const z = 1.96; return z + (z ** 3 + z) / (4 * f) + (5 * z ** 5 + 16 * z ** 3 + 3 * z) / (96 * f * f) + (3 * z ** 7 + 19 * z ** 5 + 17 * z ** 3 - 15 * z) / (384 * f ** 3); }; // 97.5% t quantile
const sd = v => { const m = mean(v); return Math.sqrt(v.reduce((a, x) => a + (x - m) ** 2, 0) / (v.length - 1)); };
// worst fall from a peak: hours of peak, trough and recovery, plus the fall still open at the end
export function fall(r) { let e = 1, p = 1, pi = 0, o = { dd: 0, from: 0, to: 0 }; r.forEach((x, i) => { e *= 1 + x; if (e > p) { p = e; pi = i + 1; } if (e / p - 1 < o.dd) o = { dd: e / p - 1, from: pi, to: i + 1 }; }); return { ...o, now: e / p - 1, since: pi }; }
// leave the book for 7 days each time it falls `x` from its peak, then start again with a new peak
export function stopRule(a, x, cost = 1) { let e = 1, p = 1, off = 0, n = 0; const o = []; a.rets.forEach((r, i) => { if (off > 0) { off--; let y = 0; if (off === 0) { p = e; y = -a.gross[i] * FEE * cost; e *= 1 + y; } o.push(y); return; } e *= 1 + r; let y = r; if (e / p - 1 <= -x) { const c = a.gross[i] * FEE * cost; e *= 1 - c; y = (1 + r) * (1 - c) - 1; off = 168; n++; } p = Math.max(p, e); o.push(y); }); return { ret: total(o), dd: drawdown(o), n }; }
export function study(M, p, randoms = 300) {
  const a = run(M, p), rr = []; for (let s = 0; s < randoms; s++) rr.push(run(M, { ...p, seed: 1000 + s }).rets);
  const ret = total(a.rets), all = rr.map(total), days = a.rets.length / 24, h = a.rets.length >> 1;
  const beat = (x, v) => v.filter(y => y < x).length / v.length;
  const h1 = total(a.rets.slice(0, h)), h2 = total(a.rets.slice(h));
  const dA = daily(a.rets), dR = rr.map(daily), dM = dA.map((_, i) => mean(dR.map(r => r[i]))), ex = dA.map((x, i) => x - dM[i]);
  let ci = null;
  if (ex.length >= 14) { // moving blocks of five days, widened by a t quantile because there are few blocks
    const g = rng(7), L = 5, bs = [], nb = ex.length / L;
    for (let b = 0; b < 2000; b++) { let s = 0, c = 0; while (c < ex.length) { const st = g() * ex.length | 0; for (let z = 0; z < L && c < ex.length; z++, c++) s += ex[(st + z) % ex.length]; } bs.push(s / c); }
    const half = tq(nb - 1) * sd(bs) * Math.sqrt(nb / (nb - 1)); ci = [mean(ex) - half, mean(ex) + half];
  }
  // other start hours; the random books are judged over the same shorter window
  const books = [a]; if (p.to - p.from > 24 * 4) for (let o = 1; o < 24; o++) books.push(run(M, { ...p, from: p.from + o }));
  const starts = books.map((b, o) => ({ ret: total(b.rets), pct: beat(total(b.rets), rr.map(r => total(r.slice(o)))) }));
  const cr = rr.map(curve), band = dA.map((_, i) => { const v = cr.map(c => c[i]); return [quantile(v, .05), quantile(v, .5), quantile(v, .95)]; });
  const btc = hold(M, 'BTC', p.from, p.to), dB = daily(btc), mA = mean(dA), mB = mean(dB);
  const beta = dA.reduce((s, x, i) => s + (x - mA) * (dB[i] - mB), 0) / dB.reduce((s, x) => s + (x - mB) ** 2, 0), rest = dA.map((x, i) => x - beta * dB[i]);
  const pick = f => dB.map((x, i) => i).filter(i => f(dB[i])), grp = ix => ix.length ? { n: ix.length, a: mean(ix.map(i => dA[i])), r: mean(ix.map(i => dM[i])) } : null;
  const best = [...a.who].sort((x, y) => y[1] - x[1]).map(x => x[0]), f = fall(a.rets), cA = curve(a.rets), cB = curve(btc);
  const mix = [1, .75, .5].map(w => { let pk = 1, dd = 0; cA.forEach((x, i) => { const v = w * cB[i] + (1 - w) * x; pk = Math.max(pk, v); dd = Math.min(dd, v / pk - 1); }); return { w, ret: w * cB.at(-1) + (1 - w) * cA.at(-1) - 1, dd }; });
  const med = v => quantile(v, .5), stops = [null, .05, .08, .1].map(x => { const v = books.map(b => x ? stopRule(b, x, p.cost) : { ret: total(b.rets), dd: drawdown(b.rets), n: 0 }); return { x, ret: med(v.map(y => y.ret)), lo: Math.min(...v.map(y => y.ret)), hi: Math.max(...v.map(y => y.ret)), dd: med(v.map(y => y.dd)), n: med(v.map(y => y.n)) }; });
  let wk = 0, e = 1; const c = [1, ...a.rets.map(x => e *= 1 + x)]; for (let i = 168; i < c.length; i++) wk = Math.min(wk, c[i] / c[i - 168] - 1);
  return { ...a, ret, days, fall: f, fallBtc: total(btc.slice(f.from, f.to)), pct: beat(ret, all), rmed: med(all), h1, h2,
    p1: beat(h1, rr.map(r => total(r.slice(0, h)))), p2: beat(h2, rr.map(r => total(r.slice(h)))), excess: mean(ex), ci,
    worst5: dA.length > 5 ? [...dA].sort((x, y) => x - y).slice(0, -5).reduce((s, x) => s * (1 + x), 1) - 1 : null, starts, curve: cA, band, btc, mkt: market(M, p.from, p.to),
    beta, hedged: rest.reduce((s, x) => s * (1 + x), 1) - 1, t: mean(rest) / (sd(rest) / Math.sqrt(rest.length)), up: grp(pick(x => x > 0)), down: grp(pick(x => x <= 0)),
    best: best[0], bestGot: a.who.get(best[0]), no1: total(run(M, { ...p, ban: new Set(best.slice(0, 1)) }).rets),
    netAvg: mean(a.net), shortShare: a.net.filter(x => x < 0).length / a.net.length, grossAvg: mean(a.gross), grossMax: Math.max(...a.gross), week: a.rets.length >= 168 ? wk : null, day: Math.min(...dA), mix, stops };
}

// ---------- signals ----------
export const KINDS = ['open', 'add', 'cut', 'herd', 'crowd', 'panic', 'panicbuy'];
export function signals(M) {
  if (M.sig) return M.sig;
  const { d, T, K } = M, out = [], flow = d.coins.map(() => []);
  for (const [i, k, j, a, b] of d.events) {
    const s = Math.sign(b - a), size = Math.abs(b - a);
    if (b !== 0 && (a === 0 || a * b < 0)) { if (Math.abs(b) >= 1000) out.push({ kind: 'open', i, k, dir: Math.sign(b), j, a, b }); }
    else if (a !== 0 && Math.abs(b) > Math.abs(a)) { if (size >= 1000 && Math.abs(b) >= 1.2 * Math.abs(a)) out.push({ kind: 'add', i, k, dir: Math.sign(b), j, a, b }); }
    else if (size >= 1000 && Math.abs(b) <= .5 * Math.abs(a)) out.push({ kind: 'cut', i, k, dir: s, j, a, b });
    if (Math.abs(b) > Math.abs(a) || a * b < 0) flow[k].push([i, j, s]);
  }
  for (let k = 0; k < K; k++) {
    const P = d.price[k]; let last = -99;
    for (let i = 24; i < T; i++) {
      if (i - last < 24) continue; const w = new Map(); for (const [h, j, s] of flow[k]) if (h >= i - 23 && h <= i) w.set(j, s);
      const v = [...w.values()], up = v.filter(x => x > 0).length, dn = v.length - up;
      if (Math.max(up, dn) >= 5 && Math.abs(up - dn) / v.length >= .6) { out.push({ kind: 'herd', i, k, dir: Math.sign(up - dn), up, dn }); last = i; }
    }
    const net = d.long[k].map((l, i) => (l - d.short[k][i]) / Math.max(1, l + d.short[k][i])); last = -99;
    for (let i = 336; i < T; i++) {
      if (i - last < 24) continue; const past = net.slice(0, i), m = quantile(past, .5);
      const x = { i, k, net: net[i], long: d.long[k][i], short: d.short[k][i], rank: past.filter(v => v < net[i]).length / i };
      if (net[i] >= quantile(past, .9) && net[i] > m) { out.push({ kind: 'crowd', dir: 1, ...x }); last = i; }
      else if (net[i] <= quantile(past, .1) && net[i] < m) { out.push({ kind: 'crowd', dir: -1, ...x }); last = i; }
    }
    last = -99;
    for (let i = 24; i < T; i++) {
      if (i - last < 24 || !P[i - 23]) continue; const h1 = P[i + 1] / P[i] - 1, h24 = P[i + 1] / P[i - 23] - 1;
      if (h1 <= -.03 || h24 <= -.08) { const e = { i, k, dir: 1, h1, h24, flow: d.flow[k][i] }; out.push({ kind: 'panic', ...e }); last = i; if (e.flow > 0) out.push({ kind: 'panicbuy', ...e }); }
    }
  }
  return M.sig = out.sort((a, b) => a.i - b.i);
}
// direction-adjusted return in bp over h hours, entering one hour after the signal hour ends; null when not finished by `asof`
export function outcome(M, s, h, asof = M.T) {
  const P = M.d.price[s.k]; if (s.i + 1 + h > Math.min(asof, M.T) || !P[s.i + 1]) return null;
  return s.dir * (P[s.i + 1 + h] / P[s.i + 1] - 1) * 1e4;
}
// track record of one signal, from events in [from, asof] whose outcome was already known at `asof`
export function record(M, kind, h, from, asof, quick = false) { // quick: no interval when the sample already fails the size gate
  const x = signals(M).filter(s => s.kind === kind && s.i >= from && s.i < asof).map(s => [Math.floor((M.d.h0 + s.i) / 24), outcome(M, s, h, asof)]).filter(y => y[1] !== null);
  const v = x.map(y => y[1]); if (!v.length) return { n: 0, days: 0 };
  const r = { n: v.length, days: new Set(x.map(y => y[0])).size, bp: mean(v), hit: v.filter(y => y > 0).length / v.length, ci: null };
  if (quick ? v.length >= 200 && r.days >= 60 : v.length >= 10 && r.days >= 5) { // whole days in circular blocks, widened by a t quantile
    const d0 = Math.floor((M.d.h0 + from) / 24), nd = Math.floor((M.d.h0 + asof - 1) / 24) - d0 + 1, L = Math.min(nd, Math.floor(h / 24) + 2), S = new Float64Array(nd), N = new Float64Array(nd);
    for (const [day, y] of x) { S[day - d0] += y; N[day - d0]++; }
    const g = rng(11), m = Math.ceil(nd / L), bs = [], bl = []; for (let i = 0; i < nd; i += L) bl.push(N.slice(i, i + L).reduce((a, b) => a + b, 0));
    for (let b = 0; b < 1500; b++) { let s = 0, c = 0; for (let z = 0; z < m; z++) { const st = g() * nd | 0; for (let l = 0; l < L; l++) { s += S[(st + l) % nd]; c += N[(st + l) % nd]; } } if (c) bs.push(s / c); }
    const eff = bl.reduce((a, b) => a + b, 0) ** 2 / bl.reduce((a, b) => a + b * b, 0);
    if (eff >= 2) { const t = tq(eff - 1), mu = mean(bs), half = t * Math.sqrt(mean(bs.map(y => (y - mu) ** 2))) * Math.sqrt(eff / (eff - 1)); r.ci = [r.bp - half, r.bp + half]; }
  }
  return r;
}
// yearly volatility from the 14 days of hourly prices before asof
export function vol(M, k, asof) { const v = []; for (let i = Math.max(1, asof - 336); i < asof; i++) { const a = M.d.price[k][i - 1], b = M.d.price[k][i]; if (a && b) v.push(Math.log(b / a)); } const m = mean(v); return Math.sqrt(mean(v.map(x => (x - m) ** 2)) * 8760); }
export { ROUND_TRIP_BP };
