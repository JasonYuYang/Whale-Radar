// node backtest/test.mjs : the browser engine must match study/robust.py and study/analyse.py on the same snapshot
import fs from 'fs'; import zlib from 'zlib'; import assert from 'assert';
import * as E from './engine.js'; import * as S from './suggest.js';
const dir = new URL('.', import.meta.url).pathname, d = JSON.parse(fs.readFileSync(dir + 'data.json'));
const raw = () => new Uint8Array(zlib.gunzipSync(Buffer.from(JSON.parse(fs.readFileSync(dir + 'weights.json')).gz, 'base64')));
const M = E.load(d, raw());
const base = { from: 337, to: M.T }, near = (got, want, tol, what) => { console.log(what, got.toFixed(1), 'expected', want); assert(Math.abs(got - want) <= tol, what); };
let t = Date.now(); const r = E.study(M, base); console.log('ms', Date.now() - t);
near(r.ret * 100, 18.3, .5, 'return'); near(r.h1 * 100, 25.8, .5, 'first half'); near(r.h2 * 100, -6, .5, 'second half'); near(r.worst5 * 100, -9.7, .5, 'without best 5 days');
near(r.pct * 100, 94, 4, 'share of random beaten'); near(r.rmed * 100, -4, 3, 'random median'); near(Math.min(...r.starts.map(x => x.ret)) * 100, 8.5, .7, 'worst start hour'); near(Math.max(...r.starts.map(x => x.ret)) * 100, 50.7, 1, 'best start hour');
near(E.total(E.run(M, { ...base, delay: 24 }).rets) * 100, 14.9, .7, 'delay 24'); near(E.total(E.run(M, { ...base, cost: 3 }).rets) * 100, 11.5, .5, 'cost x3'); near(E.total(E.run(M, { ...base, n: 20 }).rets) * 100, 24.5, 1.2, 'top 20'); near(E.total(E.run(M, { ...base, every: 7 }).rets) * 100, 20, .7, 'weekly');
near((r.long + r.short - r.fee - r.fund) * 100, r.ret * 100, .01, 'parts add up to the return'); near(r.coin.reduce((a, b) => a + b) * 100, (r.long + r.short) * 100, .01, 'coins add up'); near((r.curve.at(-1) - 1) * 100, r.ret * 100, 1e-6, 'chart ends at the headline');
near(r.no1 * 100, 3.8, .3, 'without the best account');
console.log('beta', r.beta.toFixed(2), 'hedged', (r.hedged * 100).toFixed(1), 't', r.t.toFixed(2), 'stops', JSON.stringify(r.stops), 'mix', JSON.stringify(r.mix));
console.log('ci bp', r.ci.map(x => (x * 1e4).toFixed(0)), 'excess', (r.excess * 1e4).toFixed(1));
const want = { open: [830, 2.3], add: [533, 10.9], cut: [1067, 23.1], herd: [78, 14.4], crowd: [296, -15.7], panic: [180, 56.9], panicbuy: [61, 126.9] };
for (const k of E.KINDS) { const x = E.record(M, k, 24, 0, M.T); console.log(k, x.n, x.bp.toFixed(1), x.ci && x.ci.map(v => v.toFixed(0)).join('..'), 'expected', ...want[k]); assert(Math.abs(x.n - want[k][0]) <= Math.max(3, want[k][0] * .02), k + ' n'); assert(Math.abs(x.bp - want[k][1]) < 6, k + ' bp'); }
// no look-ahead: scrambling every price and position after hour 800 must not change decisions or track records at hour 800
const C = 800, d2 = structuredClone(d); for (const p of d2.price) for (let i = C + 1; i < p.length; i++) p[i] *= 1 + Math.sin(i * 7) * .3; for (const f of [...d2.long, ...d2.short]) for (let i = C; i < f.length; i++) f[i] = i * 7 % 9;
d2.events = d2.events.filter(e => e[0] < C); const M2 = E.load(d2, raw()); for (let j = 0; j < M2.A; j++) for (let i = C; i < M2.T; i++) for (let k = 0; k < M2.K; k++) M2.W[(j * M2.T + i) * M2.K + k] = 1;
const L = m => E.run(m, { from: 337, to: C }).log.map(x => x.held.join()).join('|'); assert.equal(L(M), L(M2)); assert.deepEqual(E.run(M, { from: 337, to: C }).rets, E.run(M2, { from: 337, to: C }).rets);
for (const k of E.KINDS) assert.deepEqual(E.record(M, k, 24, 0, C), E.record(M2, k, 24, 0, C)), assert.deepEqual(E.signals(M).filter(s => s.kind === k && s.i < C).length, E.signals(M2).filter(s => s.kind === k && s.i < C).length);
// every card at every sixth hour: no empty reasoning, titles agree with facts, expiry within the signal's life
let cards = 0; for (let i = 360; i <= M.T; i += 6) for (const c of S.advise(M, i).cards) { cards++; const at = `${c.coin} ${i}`; for (const s of c.steps) assert(s.list?.length || s.a.length > 6, at + s.q);
  const m = c.act.match(/手上有(.)單的人，檢查是否和多數人/), f = c.facts.map(x => x.text).join().match(/持倉帳戶 (\d+) 多、(\d+) 空/); if (m) assert(m[1] === '多' ? +f[1] > +f[2] : +f[2] > +f[1], at + ' majority');
  if (c.level === 'risk') { assert(c.why.includes('跌'), at); assert.equal(c.act, '預期波動變大，方向不明；檢查保證金', at); } assert(!/暫停加碼|最強|高手|建議跟單/.test(JSON.stringify(c)), at + ' wording');
  assert(['risk', 'trade-long', 'trade-short', 'conflict', 'cut', 'cut-long', 'cut-short', 'unchanged', 'research', 'crowd-shift', 'crowd-long', 'crowd-short', 'recovered'].includes(c.code), at + ' code ' + c.code); assert.equal(c.code === 'risk', c.level === 'risk', at); assert(!/undefined|NaN|null/.test(JSON.stringify({ ...c, was: 0, after: 0 })), at + JSON.stringify(c)); assert(!/這些大戶/.test(c.drop) || c.facts.some(x => x.who || /開倉或加倉/.test(x.text)), at + ' drop'); }
console.log('cards checked', cards);
const strip = a => ({ ...a, cards: a.cards.map(({ after, ...c }) => c) }); assert.deepEqual(strip(S.advise(M, C)), strip(S.advise(M2, C)));
console.log('no look-ahead: ok');
