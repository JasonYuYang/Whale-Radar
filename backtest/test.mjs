// node backtest/test.mjs : the browser engine must match study/robust.py and study/analyse.py on the same snapshot
import fs from 'fs'; import zlib from 'zlib'; import assert from 'assert';
import * as E from './engine.js'; import * as S from './suggest.js';
const dir = new URL('.', import.meta.url).pathname, d = JSON.parse(fs.readFileSync(dir + 'data.json'));
const raw = () => new Uint8Array(zlib.gunzipSync(Buffer.from(JSON.parse(fs.readFileSync(dir + 'weights.json')).gz, 'base64')));
const M = E.load(d, raw());
const base = { from: 337, to: M.T }, near = (got, want, tol, what) => { console.log(what, got.toFixed(1), 'expected', want); assert(Math.abs(got - want) <= tol, what); };
let t = Date.now(); const r = E.study(M, base); console.log('ms', Date.now() - t);
near(r.ret * 100, 18.3, .5, 'return'); near(r.h1 * 100, 25.8, .5, 'first half'); near(r.h2 * 100, -6, .5, 'second half'); near(r.worst5 * 100, -9.7, .5, 'without best 5 days');
near(r.pct * 100, 94, 4, 'share of random beaten'); near(r.rmed * 100, -4, 3, 'random median'); near(Math.min(...r.starts) * 100, 8.5, .7, 'worst start hour'); near(Math.max(...r.starts) * 100, 50.7, 1, 'best start hour');
near(E.total(E.run(M, { ...base, delay: 24 }).rets) * 100, 14.9, .7, 'delay 24'); near(E.total(E.run(M, { ...base, cost: 3 }).rets) * 100, 11.5, .5, 'cost x3'); near(E.total(E.run(M, { ...base, n: 20 }).rets) * 100, 24.5, 1.2, 'top 20'); near(E.total(E.run(M, { ...base, every: 7 }).rets) * 100, 20, .7, 'weekly');
console.log('ci bp', r.ci.map(x => (x * 1e4).toFixed(0)), 'excess', (r.excess * 1e4).toFixed(1));
const want = { open: [830, 2.3], add: [533, 10.9], cut: [1067, 23.1], herd: [78, 14.4], crowd: [296, -15.7], panic: [180, 56.9], panicbuy: [61, 126.9] };
for (const k of E.KINDS) { const x = E.record(M, k, 24, 0, M.T); console.log(k, x.n, x.bp.toFixed(1), x.ci && x.ci.map(v => v.toFixed(0)).join('..'), 'expected', ...want[k]); assert(Math.abs(x.n - want[k][0]) <= Math.max(3, want[k][0] * .02), k + ' n'); assert(Math.abs(x.bp - want[k][1]) < 6, k + ' bp'); }
// no look-ahead: scrambling every price and position after hour 800 must not change decisions or track records at hour 800
const C = 800, d2 = structuredClone(d); for (const p of d2.price) for (let i = C + 1; i < p.length; i++) p[i] *= 1 + Math.sin(i * 7) * .3; for (const f of [...d2.long, ...d2.short]) for (let i = C; i < f.length; i++) f[i] = i * 7 % 9;
d2.events = d2.events.filter(e => e[0] < C); const M2 = E.load(d2, raw()); for (let j = 0; j < M2.A; j++) for (let i = C; i < M2.T; i++) for (let k = 0; k < M2.K; k++) M2.W[(j * M2.T + i) * M2.K + k] = 1;
const L = m => E.run(m, { from: 337, to: C }).log.map(x => x.held.join()).join('|'); assert.equal(L(M), L(M2)); assert.deepEqual(E.run(M, { from: 337, to: C }).rets, E.run(M2, { from: 337, to: C }).rets);
for (const k of E.KINDS) assert.deepEqual(E.record(M, k, 24, 0, C), E.record(M2, k, 24, 0, C)), assert.deepEqual(E.signals(M).filter(s => s.kind === k && s.i < C).length, E.signals(M2).filter(s => s.kind === k && s.i < C).length);
const strip = a => ({ ...a, cards: a.cards.map(({ after, ...c }) => c) }); assert.deepEqual(strip(S.advise(M, C)), strip(S.advise(M2, C)));
console.log('no look-ahead: ok');
