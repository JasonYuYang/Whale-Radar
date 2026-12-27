// Backtest and suggestion engine. Runs in the browser and in Node (test.mjs checks it against study/robust.py).
// Every decision at hour i uses only data stamped at or before the end of hour i-1.
const FEE = 0.00065, ROUND_TRIP_BP = 13;

export function load(d, bytes) {
  const A = d.keep.length, K = d.coins.length, T = d.T, kb = Math.ceil(T / 8);
  const known = new Uint8Array(A * T), W = new Float32Array(A * T * K);
  const q = new DataView(bytes.buffer, bytes.byteOffset + A * kb);
  for (let j = 0, p = 0; j < A; j++) {
    for (let i = 0; i < T; i++) known[j * T + i] = bytes[j * kb + (i >> 3)] >> (i & 7) & 1;
    for (let k = 0; k < K; k++) for (let i = 0, v = 0; i < T; i++, p += 2) { v = (v + q.getInt16(p, true)) << 16 >> 16; W[(j * T + i) * K + k] = v / 1000; }
  }
  const R = new Float64Array(T * K), F = new Float64Array(T * K);
  for (let k = 0; k < K; k++) for (let i = 0; i < T; i++) {
    const a = d.price[k][i], b = d.price[k][i + 1];
    R[i * K + k] = i < T - 1 && a && b ? b / a - 1 : 0; F[i * K + k] = i < T - 1 ? d.funding[k][i + 1] : 0;
  }
  const ar = new Float64Array(A * T), on = new Uint8Array(A * T);       // hourly return and "has a position" per account
  for (let j = 0; j < A; j++) for (let i = 0; i < T; i++) {
    let g = 0, s = 0;
    for (let k = 0; k < K; k++) { s += Math.abs(W[(j * T + i) * K + k]); if (i) g += W[(j * T + i - 1) * K + k] * R[i * K + k]; }
    ar[j * T + i] = g; on[j * T + i] = s > 0.1 ? 1 : 0;
  }
  return { d, A, K, T, known, W, R, F, ar, on, cache: new Map() };
}

// Sharpe-like score of each account from the `look` days before hour i; -Infinity when the history is incomplete or mostly flat
export function scores(M, i, look) {
  const key = i * 100 + look; if (M.cache.has(key)) return M.cache.get(key);
  const out = new Float64Array(M.A), n = look * 24;
  for (let j = 0; j < M.A; j++) {
    let ok = i - n >= 0, act = 0; const day = new Float64Array(look);
    for (let h = i - n; ok && h < i; h++) { if (!M.known[j * M.T + h]) ok = false; act += M.on[j * M.T + h]; day[(h - i + n) / 24 | 0] += M.ar[j * M.T + h]; }
    if (!ok || act / n <= 0.25) { out[j] = -Infinity; continue; }
    const m = day.reduce((a, b) => a + b, 0) / look, sd = Math.sqrt(day.reduce((a, b) => a + (b - m) ** 2, 0) / (look - 1));
    out[j] = m / (sd + 1e-9);
  }
  M.cache.set(key, out); return out;
}

export function rng(seed) { let a = seed >>> 0; return () => { a = a + 0x6D2B79F5 | 0; let t = Math.imul(a ^ a >>> 15, 1 | a); t = t + Math.imul(t ^ t >>> 7, 61 | t) ^ t; return ((t ^ t >>> 14) >>> 0) / 4294967296; }; }

export function run(M, { from, to, n = 6, look = 14, every = 1, delay = 1, cost = 1, seed = null, ban = null }) {
  const { K, T, W, R, F } = M, keep = Math.round(n * 1.67), rand = seed === null ? null : rng(seed);
  let w = new Float64Array(K), held = [], fee = 0, fund = 0, swaps = 0, e = 1; const rets = [], q = [], who = new Map(), log = [];
  const end = Math.min(to, T - 1);
  for (let i = from; i < end; i++) {
    if ((i - from) % (24 * every) === 0) {
      const s = scores(M, i, look), order = [];
      for (let j = 0; j < M.A; j++) if (s[j] > -Infinity && !(ban && ban.has(j))) order.push(j);
      if (rand) for (let a = order.length - 1; a > 0; a--) { const b = rand() * (a + 1) | 0; [order[a], order[b]] = [order[b], order[a]]; }
      else order.sort((a, b) => s[b] - s[a]);
      const top = new Set(rand ? order : order.slice(0, keep)); let stay = held.filter(j => top.has(j)); if (rand) stay = stay.slice(0, n - 1);
      const had = new Set(stay), next = stay.concat(order.filter(j => !had.has(j))).slice(0, n);
      swaps += next.filter(j => !held.includes(j)).length;
      if (!rand) log.push({ i, held: next, added: next.filter(j => !held.includes(j)), dropped: held.filter(j => !next.includes(j)), pool: order.length });
      held = next;
    }
    const t = new Float64Array(K);
    for (const j of held) for (let k = 0, o = (j * T + i - 1) * K; k < K; k++) t[k] += W[o + k] / held.length;
    q.push(t); const g = q.length > delay ? q[q.length - 1 - delay] : new Float64Array(K);
    let c = 0, r = 0, f = 0;
    for (let k = 0; k < K; k++) { const dlt = g[k] - w[k]; if (Math.abs(dlt) > 0.01) { w[k] = w[k] + dlt; c += Math.abs(dlt); } }
    c *= FEE * cost;
    for (let k = 0; k < K; k++) { const x = R[i * K + k]; r += w[k] * x; f += w[k] * (1 + x) * F[i * K + k]; }
    if (!rand) for (const j of held) who.set(j, (who.get(j) || 0) + M.ar[j * T + i] / n);
    const x = r - f - c; fee += c * e; fund += f * e; e *= 1 + x;
    for (let k = 0; k < K; k++) w[k] = w[k] * (1 + R[i * K + k]) / (1 + x);
    rets.push(x);
  }
  return { rets, held, who, log, fee, fund, swaps, weights: w };
}
export const total = r => r.reduce((a, x) => a * (1 + x), 1) - 1;
export const daily = r => { const o = []; for (let i = 0; i + 24 <= r.length; i += 24) o.push(total(r.slice(i, i + 24))); return o; };
export const curve = r => { let e = 1; return daily(r).map(x => e *= 1 + x); };
export const drawdown = r => { let e = 1, p = 1, d = 0; for (const x of r) { e *= 1 + x; p = Math.max(p, e); d = Math.min(d, e / p - 1); } return d; };
export const quantile = (v, p) => { const s = Float64Array.from(v).sort(), x = (s.length - 1) * p, a = Math.floor(x); return s[a] + (s[Math.min(a + 1, s.length - 1)] - s[a]) * (x - a); };
export const mean = v => v.reduce((a, b) => a + b, 0) / v.length;

export function hold(M, coin, from, to) { const k = M.d.coins.indexOf(coin), o = []; for (let i = from; i < Math.min(to, M.T - 1); i++) o.push(M.R[i * M.K + k]); return o; }
export function market(M, from, to) { // buy and hold the coins equally
  const end = Math.min(to, M.T - 1), ks = M.d.coins.map((_, k) => k).filter(k => M.d.price[k][from]); let last = 1; const o = [];
  for (let i = from; i < end; i++) { const v = mean(ks.map(k => M.d.price[k][i + 1] / M.d.price[k][from])); o.push(v / last - 1); last = v; } return o;
}

export function study(M, p, randoms = 300) {
  const a = run(M, p), rr = []; for (let s = 0; s < randoms; s++) rr.push(run(M, { ...p, seed: 1000 + s }).rets);
  const ret = total(a.rets), all = rr.map(total), days = a.rets.length / 24, h = a.rets.length >> 1;
  const beat = (x, v) => v.filter(y => y < x).length / v.length;
  const h1 = total(a.rets.slice(0, h)), h2 = total(a.rets.slice(h));
  const dA = daily(a.rets), dR = rr.map(daily), ex = dA.map((x, i) => x - mean(dR.map(r => r[i])));
  let ci = null;
  if (ex.length >= 10) { // moving blocks of five days
    const g = rng(7), L = 5, bs = [];
    for (let b = 0; b < 3000; b++) { let s = 0, c = 0; while (c < ex.length) { const st = g() * ex.length | 0; for (let z = 0; z < L && c < ex.length; z++, c++) s += ex[(st + z) % ex.length]; } bs.push(s / c); }
    ci = [quantile(bs, .025), quantile(bs, .975)];
  }
  const starts = []; if (p.to - p.from > 24 * 4) for (let o = 0; o < 24; o++) starts.push(total(run(M, { ...p, from: p.from + o }).rets));
  const cr = rr.map(curve), nD = dA.length, band = [];
  for (let i = 0; i < nD; i++) { const v = cr.map(c => c[i]); band.push([quantile(v, .05), quantile(v, .5), quantile(v, .95)]); }
  return { ...a, ret, days, dd: drawdown(a.rets), pct: beat(ret, all), rmed: quantile(all, .5), r95: quantile(all, .95), h1, h2,
    p1: beat(h1, rr.map(r => total(r.slice(0, h)))), p2: beat(h2, rr.map(r => total(r.slice(h)))), excess: mean(ex), ci,
    worst5: dA.length > 5 ? [...dA].sort((x, y) => x - y).slice(0, -5).reduce((s, x) => s * (1 + x), 1) - 1 : null, starts, curve: curve(a.rets), band,
    btc: hold(M, 'BTC', p.from, p.to), mkt: market(M, p.from, p.to) };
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
export function record(M, kind, h, from, asof) {
  const x = signals(M).filter(s => s.kind === kind && s.i >= from && s.i < asof).map(s => [Math.floor((M.d.h0 + s.i) / 24), outcome(M, s, h, asof)]).filter(y => y[1] !== null);
  const v = x.map(y => y[1]); if (!v.length) return { n: 0, days: 0 };
  const r = { n: v.length, days: new Set(x.map(y => y[0])).size, bp: mean(v), hit: v.filter(y => y > 0).length / v.length, ci: null };
  if (v.length >= 10 && r.days >= 5) { // whole days in circular blocks, widened by a t quantile
    const d0 = Math.floor((M.d.h0 + from) / 24), nd = Math.floor((M.d.h0 + asof - 1) / 24) - d0 + 1, L = Math.min(nd, Math.floor(h / 24) + 2), S = new Float64Array(nd), N = new Float64Array(nd);
    for (const [day, y] of x) { S[day - d0] += y; N[day - d0]++; }
    const g = rng(11), m = Math.ceil(nd / L), bs = [], bl = []; for (let i = 0; i < nd; i += L) bl.push(N.slice(i, i + L).reduce((a, b) => a + b, 0));
    for (let b = 0; b < 1500; b++) { let s = 0, c = 0; for (let z = 0; z < m; z++) { const st = g() * nd | 0; for (let l = 0; l < L; l++) { s += S[(st + l) % nd]; c += N[(st + l) % nd]; } } if (c) bs.push(s / c); }
    const eff = bl.reduce((a, b) => a + b, 0) ** 2 / bl.reduce((a, b) => a + b * b, 0);
    if (eff >= 2) { const f = eff - 1, z = 1.96, t = z + (z ** 3 + z) / (4 * f) + (5 * z ** 5 + 16 * z ** 3 + 3 * z) / (96 * f * f), mu = mean(bs), half = t * Math.sqrt(mean(bs.map(y => (y - mu) ** 2))) * Math.sqrt(eff / (eff - 1)); r.ci = [r.bp - half, r.bp + half]; }
  }
  return r;
}
// yearly volatility from the 14 days of hourly prices before asof
export function vol(M, k, asof) { const v = []; for (let i = Math.max(1, asof - 336); i < asof; i++) { const a = M.d.price[k][i - 1], b = M.d.price[k][i]; if (a && b) v.push(Math.log(b / a)); } const m = mean(v); return Math.sqrt(mean(v.map(x => (x - m) ** 2)) * 8760); }
export { ROUND_TRIP_BP };
