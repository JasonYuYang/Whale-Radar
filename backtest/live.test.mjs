// node backtest/live.test.mjs : hours recorded after the fixed snapshot must join it without changing anything, however they were collected
import fs from 'fs'; import zlib from 'zlib'; import assert from 'assert'; import crypto from 'crypto';
import * as E from './engine.js'; import * as S from './suggest.js'; import * as L from './live.js'; import { followNow } from './follow.js';
const dir = new URL('.', import.meta.url).pathname, d = JSON.parse(fs.readFileSync(dir + 'data.json')), rule = JSON.parse(fs.readFileSync(dir + 'rule.json'));
const raw = () => new Uint8Array(zlib.gunzipSync(Buffer.from(JSON.parse(fs.readFileSync(dir + 'weights.json')).gz, 'base64')));
const M = E.load(d, raw()), { K, T } = M, H = L.HOUR;

// 1. the rule file is fixed: the engine's own numbers must agree with it, and any edit changes this hash on purpose
E.sameRule(rule, d);
const hash = crypto.createHash('sha256').update(fs.readFileSync(dir + 'rule.json')).digest('hex');
assert.equal(hash, 'df03a02a7fbafe940f0973c93235499c31007b5a5ec2a767fba5de87df0c71e3', 'backtest/rule.json changed. That is a new rule: give it a new id, restart the public record from day 1, then update this hash.');
assert.throws(() => E.sameRule({ ...rule, n: 7 }, d)); assert.throws(() => E.sameRule({ ...rule, gate: { ...rule.gate, bp: 10 } }, d));
assert.deepEqual([S.GATE.n, S.GATE.days, S.GATE.bp], [rule.gate.n, rule.gate.days, rule.gate.bp], 'the gate in suggest.js must stay as the rule file says');
console.log('rule: ok');

// 2. cut the last 100 hours off the snapshot, put them back in the live format: weights, returns and picks must not move
const CUT = T - 100, cutData = n => ({ ...d, T: n, price: d.price.map(p => p.slice(0, n + 1)), funding: d.funding.map(f => f.slice(0, n + 1)), events: d.events.filter(e => e[0] < n), long: d.long.map(v => v.slice(0, n)), short: d.short.map(v => v.slice(0, n)), flow: d.flow.map(v => v.slice(0, n)) });
// re-pack the snapshot's first n hours the way study/export.py does, so the cut model goes through load() like the real one
function pack(n) { const kb = Math.ceil(n / 8), out = new Uint8Array(M.A * kb + M.A * K * n * 2), q = new DataView(out.buffer, M.A * kb); let p = 0;
  for (let j = 0; j < M.A; j++) { for (let i = 0; i < n; i++) if (M.known[j * T + i]) out[j * kb + (i >> 3)] |= 1 << (i & 7); for (let k = 0; k < K; k++) for (let i = 0, was = 0; i < n; i++, p += 2) { const v = Math.round(M.W[(j * T + i) * K + k] * 1000); q.setInt16(p, v - was, true); was = v; } } return out; }
const cutModel = n => E.load(cutData(n), pack(n));
// the fixed hours from CUT on, written as live records: coins = weight x equity / end price, with one made-up equity per account.
// The snapshot stores weights after the 3x cap, rounded to 0.001, so a row can add up to 3.003. Such a row is nudged back under 3
// by less than the rounding step, which is what the unrounded weights must have been.
const under = w => { const sum = w.reduce((a, x) => a + Math.abs(x), 0), n = w.filter(Boolean).length, e = sum - 3; if (e <= 0) return w; assert(e / n < .00049, 'cannot undo the rounding'); return w.map(x => x - Math.sign(x) * (e / n + 1e-9)); };
function asLive(from) { const out = [], EQ = 5e6, last = d.keep.map(() => null), paid = new Set();
  for (let i = from; i < T; i++) { const x = { h: d.h0 + i, px: d.price.map(p => p[i + 1]), fd: d.funding.map(f => f[i + 1]), pos: {}, eq: {}, miss: [] };
    d.keep.forEach((r, j) => { if (!M.known[j * T + i]) { x.miss.push(r); return; } const w = under(d.coins.map((_, k) => M.W[(j * T + i) * K + k])), p = d.coins.map((_, k) => x.px[k] ? w[k] * EQ / x.px[k] : 0); if (!last[j] || p.some((v, k) => v !== last[j][k])) { x.pos[r] = p; last[j] = p; } if (!paid.has(r)) { paid.add(r); x.eq[r] = [EQ, 0]; } });
    out.push(x); } return out; }
const Mc = cutModel(CUT); assert.equal(Mc.T, CUT); const back = E.extend(Mc, asLive(CUT));
assert.equal(back.T, T); assert.equal(back.liveHours, 100); assert.equal(back.fixedT, CUT);
let worst = 0; for (let j = 0; j < M.A; j++) for (let i = 0; i < T; i++) { assert.equal(back.known[j * T + i], M.known[j * T + i], `known ${j} ${i}`); for (let k = 0; k < K; k++) worst = Math.max(worst, Math.abs(back.W[(j * T + i) * K + k] - M.W[(j * T + i) * K + k])); }
assert(worst < 1e-6, 'weights differ by ' + worst); assert.deepEqual([...back.R.subarray(0, (T - 1) * K)], [...M.R.subarray(0, (T - 1) * K)]); assert.deepEqual([...back.F.subarray(0, (T - 1) * K)], [...M.F.subarray(0, (T - 1) * K)]);
for (let j = 0; j < M.A; j++) for (let i = 0; i < T - 1; i++) assert(Math.abs(back.ar[j * T + i] - M.ar[j * T + i]) < 1e-9);
// The snapshot counts its own last hour as zero. An hour read live has its closing price, so its return is real and the selection at its end sees it.
for (let k = 0; k < K; k++) { assert.equal(M.R[(T - 1) * K + k], 0); if (d.price[k][T - 1] && d.price[k][T]) assert.equal(back.R[(T - 1) * K + k], d.price[k][T] / d.price[k][T - 1] - 1); }
for (let j = M.A; j < back.A; j++) for (let i = 0; i < T; i++) assert.equal(back.known[j * T + i], 0);          // the 14 accounts never known in the snapshot stay unknown
const p0 = { from: rule.from, to: T }, a = E.run(M, p0), b = E.run(back, p0);
assert.deepEqual(b.log, a.log); assert.equal(b.rets.length, a.rets.length); a.rets.forEach((x, i) => assert(Math.abs(x - b.rets[i]) < 1e-12, 'return at ' + i));
assert.deepEqual(E.run(back, { ...p0, seed: 1003 }).log, E.run(M, { ...p0, seed: 1003 }).log); assert.deepEqual([...E.scores(back, T - 1, 14)].slice(0, M.A), [...E.scores(M, T - 1, 14)]);
console.log('cut 100 hours and rejoin: weights within', worst.toExponential(1), ', returns and', a.log.length, 'selections identical');

// 3. a made-up exchange: prices, funding, fills and equity for 40 accounts over 60 hours after the snapshot
const N = 40, small = { h0: d.h0, T, coins: d.coins, accounts: d.accounts.slice(0, N), price: d.price }, g = E.rng(5), base = d.h0 + T, SPAN = 60;
const world = { candles: d.coins.map((_, k) => Array.from({ length: SPAN + 3 }, (_, i) => ({ t: (base - 1 + i) * H, o: String(+(d.price[k][T] * (1 + .01 * Math.sin(i * (k + 1)))).toPrecision(6)) }))),
  funding: d.coins.map((_, k) => Array.from({ length: SPAN + 3 }, (_, i) => ({ time: (base - 1 + i) * H + 37, fundingRate: String((k + 1) * 1e-6 + i * 1e-8) }))), fills: [], start: [], equity: [] };
let tid = 1;
for (let r = 0; r < N; r++) { const pos = d.coins.map((_, k) => (r + k) % 4 === 0 ? Math.round(g() * 200 - 100) / 10 : 0); world.start.push(pos.slice()); const list = [];
  const busy = r % 5 === 0 ? 30 : r % 3 === 0 ? 0 : 2;                      // some trade every hour, some never
  for (let n = 0; n < busy * SPAN / 10; n++) { const time = base * H + Math.floor(g() * SPAN * H), k = Math.floor(g() * 4); list.push({ time, k }); }
  if (r === 7) for (let n = 0; n < 4500; n++) list.push({ time: (base + 20) * H + n * 700, k: 0 });      // 4,500 fills in under an hour: more than two pages
  if (r === 13) for (let n = 0; n < 12000; n++) list.push({ time: (base + 30) * H + n * 900, k: 1 });    // 12,000 fills in three hours: more than the exchange keeps
  list.sort((x, y) => x.time - y.time); const out = [];
  for (const { time, k } of list) { const sz = Math.round(g() * 50) / 100 + .01, side = g() < .5 ? 'B' : 'A'; out.push({ coin: d.coins[k], time, side, sz: String(sz), startPosition: String(pos[k]), tid: tid++, oid: tid, twap: r % 5 === 0 && tid % 3 === 0 }); pos[k] = +(pos[k] + (side === 'B' ? sz : -sz)).toFixed(10); }
  out.push({ coin: 'xyz:GOLD', time: base * H + 5, side: 'B', sz: '1', startPosition: '0', tid: tid++, oid: tid });          // another market: ignored
  world.fills.push(out); world.equity.push(Array.from({ length: 12 }, (_, i) => [(base - 30 + i * 9) * H + 1234, String(r === 3 ? 5000 : 2e6 + r * 1e4 + i * 777)]));
}
const posAt = (r, t) => { const p = world.start[r].slice(); for (const x of world.fills[r]) if (x.time <= t && d.coins.includes(x.coin)) p[d.coins.indexOf(x.coin)] = +(+x.startPosition + (x.side === 'B' ? 1 : -1) * +x.sz).toFixed(10); return p; };
function exchange(clock, fail = () => false, moved = null) { const calls = { fills: 0, state: 0, portfolio: 0 }, row = u => small.accounts.indexOf(u), check = (what, u) => { if (fail(what, row(u))) throw Error('HTTP 503'); };
  const page = twap => async (u, from, to) => { calls.fills++; check('fills', u); return world.fills[row(u)].filter(x => !!x.twap === twap && x.time <= clock.now).slice(-10000).filter(x => x.time >= from && x.time <= to).slice(0, 2000); };   // only the latest 10,000 fills, 2,000 a page
  return { calls, fills: page(false), twaps: page(true),     // TWAP slices are in a list of their own
    state: async u => { calls.state++; check('state', u); return { assetPositions: posAt(row(u), clock.now).map((v, k) => moved && moved.r === row(u) && moved.k === k && clock.now >= moved.at ? v + moved.by : v).map((szi, k) => ({ position: { coin: d.coins[k], szi: String(szi) } })).filter(p => +p.position.szi) }; },
    portfolio: async u => { calls.portfolio++; check('portfolio', u); return [['day', {}], ['month', { accountValueHistory: world.equity[row(u)].filter(x => x[0] <= clock.now).concat([[clock.now, '1']]) }]]; },
    candles: async (c, from, to) => world.candles[d.coins.indexOf(c)].filter(x => x.t >= from && x.t <= Math.min(to, clock.now)), funding: async (c, from) => world.funding[d.coins.indexOf(c)].filter(x => x.time >= from && x.time <= clock.now) }; }
// run the job at seven minutes past each listed hour
async function play(times, fail, moved) { const clock = { now: 0 }, api = exchange(clock, fail, moved), hours = []; let state = null, seam = null, stats = [];
  for (const h of times) { clock.now = (base + h) * H + 7 * 60e3; let more = true; while (more) { const out = await L.collect({ api, data: small, state, now: clock.now, maxHours: 4, maxPages: 2 }); state = out.state; seam ||= out.seam; hours.push(...out.hours); stats.push(out.stats); more = out.stats.more; } }
  return { hours, seam, state, stats, api }; }
const every = Array.from({ length: SPAN }, (_, i) => i + 1), one = await play(every);
assert.equal(one.hours.length, SPAN); assert.deepEqual(one.hours.map(x => x.h), every.map(i => base + i - 1));
// the holdings rebuilt hour by hour are the true ones at every hour end
const whole = (p, v) => !v ? p : Array.isArray(v) ? v : p.map((x, k) => k in v ? v[k] : x);
const replayed = (run, r) => { let p = run.seam.pos[r] || null; return run.hours.map(x => { p = whole(p, x.pos[r]); return x.miss.includes(r) ? null : p; }); };
for (let r = 0; r < N; r++) replayed(one, r).forEach((p, i) => { if ((r === 7 || r === 13) && !p) return; assert.deepEqual(p, posAt(r, (base + i + 1) * H - 1), `row ${r} hour ${i}`); });   // those two pass this test's two-page limit and have gaps, checked below
for (let r = 0; r < N; r++) assert.deepEqual(one.seam.pos[r], world.start[r], 'seam ' + r);
// an account past the page limit is unknown for that stretch, not carried forward, and is known again afterwards
const seven = replayed(one, 7); assert(seven[19] && !seven[20] && seven.at(-1), 'the capped account must show a gap and then return'); assert.deepEqual(seven.at(-1), posAt(7, (base + SPAN) * H - 1));
assert(one.stats.some(s => s.capped === 1)); assert(one.stats.slice(2).every(s => s.quick > 0), 'unchanged accounts skip the fills when one hour behind');
// equity: never a value stamped after the hour it is used for, never under 10,000 USD
for (const x of one.hours) for (const r in x.eq) { assert(x.eq[r][1] <= (x.h + 1) * H, 'equity from the future'); assert(x.eq[r][0] > 1e4); }
assert(!one.hours.some(x => x.eq[3]), 'an account worth 5,000 USD has no usable equity');
// 4. five missed hours caught up in one go give the same records as running every hour; so does one big catch-up
const strip = run => JSON.stringify([run.seam, run.hours]);
const gap = await play(every.filter(i => i < 22 || i > 26)); assert.equal(strip(gap), strip(one), 'five missed hours');
const late = await play([1, 2, SPAN]); assert.equal(late.hours.length, SPAN);
const noGap = h => h.map(x => ({ ...x, pos: Object.fromEntries(Object.entries(x.pos).filter(([r]) => r !== '7' && r !== '13')), miss: x.miss.filter(r => r !== 7 && r !== 13) }));   // the two accounts with more fills than can be read in one go are unknown for longer
assert.equal(JSON.stringify(noGap(late.hours)), JSON.stringify(noGap(one.hours)), 'one long catch-up');
console.log('hourly, five missed hours, and one long catch-up: same', SPAN, 'records');
// more fills than the exchange keeps: after a 38-hour gap the hours up to the first fill still in reach are unknown, not carried forward
{ const clock = { now: (base + 1) * H + 7 * 60e3 }, api = exchange(clock), a1 = await L.collect({ api, data: small, state: null, now: clock.now }); clock.now = (base + 40) * H + 7 * 60e3;
  const a2 = await L.collect({ api, data: small, state: a1.state, now: clock.now, clock: () => clock.now }), known = a2.hours.map(x => !x.miss.includes(13)); assert.equal(a2.stats.lost, 1);
  assert.deepEqual(known, a2.hours.map(x => x.h > base + 30), 'unknown through the hour of the first fill in reach'); let p = a1.seam.pos[13]; for (const x of a1.hours.concat(a2.hours)) { p = whole(p, x.pos[13]); if (x.h > base + 30) assert.deepEqual(p, posAt(13, (x.h + 1) * H - 1)); } }
// a TWAP slice older than the ordinary fills still in reach says nothing about what came after it: the account is still known again from there on
{ const keep = world.fills[13], at = (base + 10) * H, extra = (n, twap, side, from) => ({ coin: d.coins[5], time: at + n * 60e3, side, sz: '3', startPosition: String(from), tid: tid++, oid: tid, twap }), p5 = world.start[13][5];
  world.fills[13] = [...keep, extra(1, true, 'B', p5), extra(2, false, 'B', p5 + 3)].sort((x, y) => x.time - y.time);
  const clock = { now: (base + 1) * H + 7 * 60e3 }, api = exchange(clock), a1 = await L.collect({ api, data: small, state: null, now: clock.now }); clock.now = (base + 40) * H + 7 * 60e3;
  const a2 = await L.collect({ api, data: small, state: a1.state, now: clock.now, clock: () => clock.now }); assert.equal(a2.stats.off, 0); assert(!a2.hours.at(-1).miss.includes(13)); assert.equal(a2.state.pos[13][5], p5 + 6); world.fills[13] = keep; }
console.log('more fills than the exchange keeps: unknown instead of guessed');
// 5. running again for the same hour writes nothing
const clock = { now: (base + SPAN) * H + 20 * 60e3 }, again = await L.collect({ api: exchange(clock), data: small, state: one.state, now: clock.now });
assert.equal(again.hours.length, 0); assert.deepEqual(again.state, one.state); console.log('same hour again: nothing written');
assert(world.fills.flat().filter(x => x.twap).length > 100);
// holdings that change with no fill in either list: the fills no longer add up to what the exchange reports, so the hour is unknown, not the old size
{ const r = 6, k = 2, by = 4, tw = await play(every.slice(0, 14), undefined, { r, k, by, at: (base + 10) * H + 30 * 60e3 }); assert.equal(world.fills[r].filter(x => d.coins.includes(x.coin)).length, 0);
  assert.deepEqual(tw.hours.map(x => x.miss.includes(r)), tw.hours.map(x => x.h === base + 10), 'unknown for the hour it moved in, known before and after');
  assert.equal(tw.stats.reduce((a, x) => a + x.off, 0), 1); const p = replayed(tw, r); assert.equal(p[9][k], world.start[r][k]); assert.equal(p[13][k], world.start[r][k] + by); assert.equal(tw.state.pos[r][k], world.start[r][k] + by); }
console.log('holdings changed without a fill: that hour is unknown, then read again from the exchange');
// 6. failed reads are unknown for that hour, then pick up again
const clock2 = { now: 0 }, api2 = exchange(clock2, (what, r) => r === 11 && what !== 'portfolio' && clock2.fail); let st2 = null, seam2 = null; const h2 = [];
for (const i of every.slice(0, 12)) { clock2.now = (base + i) * H + 7 * 60e3; clock2.fail = i >= 5 && i <= 7; const o = await L.collect({ api: api2, data: small, state: st2, now: clock2.now }); st2 = o.state; seam2 ||= o.seam; h2.push(...o.hours); }
assert.deepEqual(h2.map(x => x.miss.includes(11)), every.slice(0, 12).map(i => i >= 5 && i <= 7), 'unread exactly while the reads fail');
{ let p = seam2.pos[11]; h2.forEach((x, i) => { p = whole(p, x.pos[11]); if (!x.miss.includes(11) && i > 7) assert.deepEqual(p, posAt(11, (base + i + 1) * H - 1)); }); }
console.log('failed reads: unknown for those hours only');

// 7. health and the one line
const hl = (unread, last) => ({ last, unread, total: 288 }), now0 = (base + 10) * H + 7 * 60e3;
assert.equal(L.status(hl(0, base + 9), rule, now0).ok, true); assert.equal(L.status(hl(57, base + 9), rule, now0).ok, true);          // 57 of 288 is 19.8%
assert.equal(L.status(hl(61, base + 9), rule, now0).ok, false);                                                                    // 21%
assert.equal(L.status(hl(0, base + 9), rule, (base + 13) * H).ok, true); assert.equal(L.status(hl(0, base + 9), rule, (base + 13) * H + 60e3).ok, false);   // more than 3 hours after the last recorded hour ended
assert.equal(L.status(null, rule, now0).ok, false);
// equity that cannot be read for more than 48 hours counts as an account that cannot be read; one that answers with too little equity has been read
{ const clock = { now: 0, fail: false }, api = exchange(clock, (what, r) => clock.fail && what === 'portfolio' && r < 10); let st = null; const seen = [];
  for (const i of every) { clock.now = (base + i) * H + 7 * 60e3; clock.fail = i > 5; const o = await L.collect({ api, data: small, state: st, now: clock.now }); st = o.state; seen.push(L.unread(st, o.hours.at(-1).miss.filter(r => r !== 7 && r !== 13))); }
  assert.equal(seen[47], 0); assert.equal(seen.at(-1), 10); assert.equal(L.unread({ ...st, eqAt: st.eqAt.map((h, r) => r === 3 ? null : st.last) }, [3, 4]), 2, 'an account missing both counts once');
  const old = structuredClone(one.state); delete old.eqAt; const up = await L.collect({ api: exchange({ now: (base + SPAN + 1) * H + 7 * 60e3 }), data: small, state: old, now: (base + SPAN + 1) * H + 7 * 60e3 }); assert.equal(up.state.eqAt.filter(h => h === null).length, 0, 'a state file from before this field is taken over'); }
console.log('equity unread for more than 48 hours counts as unread');
// the real snapshot plus the made-up hours: the list, the alerts and a record day
const Mx = E.extend(M, [one.seam, ...one.hours]);
assert.equal(Mx.T, T + SPAN); assert.equal(Mx.fixedT, T); assert.equal(Mx.base.size, 172);
assert(Mx.d.events.filter(e => e[0] >= T).every(e => Mx.base.has(e[2])), 'whale events only from accounts known at the snapshot');
// the list published right at a selection hour is the one the rule holds from then on, as seen an hour or a day later
{ const sel = T + 1 + (((rule.from - T - 1) % 24) + 24) % 24, Ms = E.extend(M, [one.seam, ...one.hours.slice(0, sel - T)]), at = L.listNow(Ms, E, rule), later = E.run(Mx, { from: rule.from, to: Mx.T }).log.find(x => x.i === sel);
  assert.equal(Ms.T, sel); assert.equal(at.selectedAt, d.h0 + sel); assert(later, 'the longer run selects at the same hour');
  assert.deepEqual(at.rows.filter(x => x.held).map(x => x.a).sort(), later.held.map(j => Mx.d.accounts[Mx.d.keep[j]]).sort()); assert.deepEqual(at.rows.filter(x => x.held).map(x => x.place), at.rows.filter(x => x.held).map(x => x.place).sort((a, b) => a - b), 'listed by place'); }
// turnover comes from recorded holdings: an account that never traded has none, whatever prices did; hours that could not be read add nothing
{ const hrs = [one.seam, ...one.hours], quiet = L.turnover(hrs, 6, 2e6, rule.look), busy = L.turnover(hrs, 5, 2e6, rule.look);
  assert.deepEqual(quiet, { turn: 0, turnDays: 3 }); assert(busy.turn > 0); assert.deepEqual(L.turnover(hrs.slice(0, 20), 5, 2e6, rule.look), { turn: null, turnDays: null }); assert.deepEqual(L.turnover(hrs, 5, 0, rule.look), { turn: null, turnDays: null });
  const gap = hrs.map(x => x.seam || x.h % 2 ? x : { ...x, miss: [...x.miss, 5] }); assert(L.turnover(gap, 5, 2e6, rule.look).turn === 0, 'changes across unread hours are not counted'); }
// the list's move since yesterday is not computed when one of its accounts could not be read
{ const r0 = E.run(Mx, { from: rule.from, to: Mx.T }), t0 = S.tilt(Mx, r0, Mx.T); assert(Math.abs(t0.own + t0.swap - (t0.now - t0.was)) < 1e-9);
  const j = r0.held[0], keep = Mx.known[j * Mx.T + Mx.T - 1]; Mx.known[j * Mx.T + Mx.T - 1] = 0; assert.deepEqual(S.tilt(Mx, r0, Mx.T), { unknown: true }); Mx.known[j * Mx.T + Mx.T - 1] = keep; }
// price is not trading: the same coins held through a 10% fall move the list's net side, and none of it is called a trade
{ const rows = [...Mx.keep ?? Mx.d.keep], HRS = 30, r1 = E.run(Mx, { from: rule.from, to: T }), held = r1.held.map(j => M.d.keep[j]), px0 = d.price.map(p => p[T]);
  const make = sell => Array.from({ length: HRS + 1 }, (_, q) => { const i = q - 1, x = { h: base + i, px: px0.map(v => v * (1 - .1 * Math.max(0, i) / HRS)), fd: d.coins.map(() => 0), pos: {}, eq: {}, miss: [] }; if (i < 0) x.seam = true;
    d.accounts.forEach((_, r) => { x.pos[r] = d.coins.map((_, k) => k ? 0 : (sell && i >= 20 ? 5e5 : 1e6) / px0[0]); if (q === 0 || i === 0) x.eq[r] = [1e6, (base + i) * H]; }); return x; });
  for (const sell of [false, true]) { const Mt = E.extend(M, make(sell)), res = E.run(Mt, { from: rule.from, to: Mt.T }), t = S.tilt(Mt, res, Mt.T);
    assert(Math.abs(t.trade + t.price + t.swap - (t.now - t.was)) < 1e-9, 'three parts add up'); if (sell) assert(t.trade < -.4 && t.trade > -.5, String(t.trade)); else { assert.equal(t.trade, 0); assert(t.price < -.05, String(t.price)); } } }
console.log('the list since yesterday: trades, price and members are kept apart');
const list = L.listNow(Mx, E, rule);
// days on the list and daily places, against the run's own log and a fresh ranking of each day
{ const log = E.run(Mx, { from: rule.from, to: Mx.T }).log, on = (a, x) => x.held.some(j => d.accounts[Mx.d.keep[j]] === a); let i = log.at(-1).i; assert.equal(d.h0 + i, list.selectedAt);
  for (const x of list.rows) { let n = 0; while (n < log.length && on(x.a, log.at(-1 - n))) n++; assert.equal(x.days, n); assert.equal(x.days > 0, x.held);
    assert.equal(x.places.at(-1), x.place); assert(x.places.length <= L.PLACES);
    x.places.forEach((p, q) => { const s = E.scores(Mx, i - 24 * (x.places.length - 1 - q), rule.look), j = Mx.d.keep.indexOf(d.accounts.indexOf(x.a)); assert.equal(p, [...s].filter(v => v > s[j]).length + 1); }); }
  assert(list.rows.some(x => x.days > 1)); assert(list.rows.some(x => new Set(x.places).size > 1)); }
 assert.equal(list.rows.filter(x => x.held).length, rule.n); assert(list.rows.length <= 30); assert.equal((list.selectedAt - d.h0 - rule.from) % 24, 0); assert(list.selectedAt <= list.asof && list.asof - list.selectedAt < 24);
// ten people followed for 30 days: chosen once, never changed, and no number moves when later hours arrive
{ const start = rule.from + 24 * 14, whole = followNow(Mx, E, rule, { start, group: null }), who = j => d.accounts[Mx.d.keep[j]], upTo = n => cutModel(start + n);
  assert.deepEqual(whole.rows.map(x => x.a), L.ranked(Mx, E, rule, start).slice(0, 10).map(who)); assert.equal(whole.hours, 720); assert.equal(whole.rows[0].curve.length, 30);
  const held = L.listNow(upTo(0), E, rule).rows.filter(x => x.held).map(x => x.a); assert(held.every(a => whole.rows.some(x => x.a === a)), 'the six on the list are among the ten');
  const first = followNow(upTo(0), E, rule, { start, group: null }); assert.equal(first.hours, 0); assert.equal(first.above, null); assert.deepEqual(first.rows.map(x => x.a), whole.rows.map(x => x.a), 'chosen from what was known at the start');
  const part = followNow(upTo(241), E, rule, { start, group: first.rows.map(x => x.a) }); assert.equal(part.hours, 240); part.rows.forEach((x, i) => assert.deepEqual(x.curve, whole.rows[i].curve.slice(0, 10)));
  const other = whole.rows.map(x => x.a).reverse(); assert.deepEqual(followNow(Mx, E, rule, { start, group: other }).rows.map(x => x.a), other, 'a fixed group is never chosen again');
  assert.deepEqual(followNow(M, E, rule, { start, group: null }).rows, whole.rows, 'after 30 days the result no longer moves');
  assert.equal(followNow(Mx, E, rule, { start: Mx.T + 5, group: null }).rows, null);
  // one person worked out by hand: yesterday-hour's holdings, one hour late, fee on what is traded, funding on what is held
  const j = Mx.d.keep.indexOf(d.accounts.indexOf(whole.rows[0].a)); let w = Array(K).fill(0), e = 1;
  for (let i = start; i < start + 720; i++) { const g = d.coins.map((_, k) => i > start ? Mx.W[(j * Mx.T + i - 2) * K + k] : 0); let c = 0, r = 0;
    w = w.map((v, k) => { if (Math.abs(g[k] - v) <= .01) return v; c += Math.abs(g[k] - v); return g[k]; }); w.forEach((v, k) => { const x = Mx.R[i * K + k]; r += v * x - v * (1 + x) * Mx.F[i * K + k]; }); r -= c * 6.5e-4; w = w.map((v, k) => v * (1 + Mx.R[i * K + k]) / (1 + r)); e *= 1 + r; }
  assert(Math.abs(e - 1 - whole.rows[0].ret) < 1e-9); assert.equal(whole.above, whole.rows.filter(x => x.ret > whole.others.p50).length); }
// a failed read just before the start neither removes a person nor fixes an empty group
{ const start = rule.from + 24 * 14, now = cutModel(start), ten = m => followNow(m, E, rule, { start, group: null }).rows?.map(x => x.a), want = ten(now), row = a => now.d.keep.indexOf(d.accounts.indexOf(a));
  const missed = (js, a, b) => { const known = now.known.slice(), W = now.W.slice(), ar = now.ar.slice(), on = now.on.slice(); for (const j of js) for (let i = a; i < b; i++) { known[j * now.T + i] = on[j * now.T + i] = ar[j * now.T + i] = 0; W.fill(0, (j * now.T + i) * K, (j * now.T + i + 1) * K); } return { ...now, known, W, ar, on, cache: new Map() }; };
  for (const a of want) { const m = missed([row(a)], start - 1, start); assert(!L.ranked(m, E, rule, start).includes(row(a)), 'the list itself drops this person'); assert(ten(m).includes(a), 'the follow keeps them'); }
  const all = [...Array(now.A).keys()]; assert(ten(missed(all, start - 1, start)).filter(a => want.includes(a)).length >= 9, 'nobody read in the last hour');
  assert(!ten(missed([row(want[0])], start - 40, start - 30)).includes(want[0]), 'unread before the last day: out, as on the list');
  assert.equal(followNow(missed(all, start - 60, start), E, rule, { start, group: null }).rows, null, 'too few people: nobody is fixed'); }
console.log('30-day follow: chosen once, unchanged by later hours, matches a hand calculation');
const good = L.alertsNow(Mx, S, rule, hl(0, d.h0 + Mx.T - 1), (d.h0 + Mx.T) * H + 7 * 60e3), bad = L.alertsNow(Mx, S, rule, hl(61, d.h0 + Mx.T - 1), (d.h0 + Mx.T) * H + 7 * 60e3), stale = L.alertsNow(Mx, S, rule, hl(0, d.h0 + Mx.T - 1), (d.h0 + Mx.T + 4) * H);
assert.equal(good.status, 'ok'); assert(['risk', 'none'].includes(good.line.code));
for (const x of [bad, stale]) { assert.equal(x.status, 'incomplete'); assert.equal(x.line.text, '資料不完整，無法判斷風險'); assert.equal(x.cards.length, 0); assert(!JSON.stringify(x).includes('沒有新的風險警示')); }
for (const c of good.cards) for (const k of ['act', 'why', 'facts', 'steps', 'against', 'drop', 'until', 'dataTime']) assert(Array.isArray(c[k]) ? c[k].length : c[k], `card ${c.coin} lacks ${k}`);
console.log('health: 19.8% unread is fine, 21% or more than 3 hours is "資料不完整，無法判斷風險"; line now:', good.line.text);
// no look-ahead in the new stretch: scrambling everything after hour C changes no decision at C
const C = T + 30, twisted = one.hours.map(x => x.h < d.h0 + C ? x : { ...x, px: x.px.map(v => v * 1.5), pos: Object.fromEntries(Object.keys(x.pos).map(r => [r, d.coins.map(() => 9)])) });
const Ma = E.extend(M, [one.seam, ...one.hours]), Mb = E.extend(M, [one.seam, ...twisted]); const pk = m => E.pick(m, C, [], {}).next.join();
assert.equal(pk(Ma), pk(Mb)); assert.deepEqual(E.run(Ma, { from: rule.from, to: C }).rets, E.run(Mb, { from: rule.from, to: C }).rets);
const brief = m => JSON.stringify(S.brief(m, C)); assert.equal(brief(Ma), brief(Mb));
console.log('no look-ahead in the new hours: ok');
// the public record: day 1 starts at a selection hour, is written only when complete, and does not change when written again
const F = L.recordStart(rule, d.h0, base), day1 = L.recordDay(Mx, E, S, rule, F, 1, hash), day2 = L.recordDay(Mx, E, S, rule, F, 2, hash);
assert.equal((F - rule.from) % 24, 0); assert(F >= T); assert(day1 && day2); assert.equal(L.recordDay(Mx, E, S, rule, F, 3, hash), null, 'day 3 is not over yet');
assert.equal(JSON.stringify(L.recordDay(Mx, E, S, rule, F, 1, hash)), JSON.stringify(day1)); assert.equal(day1.list.length, rule.n);
assert(Math.abs((1 + day1.ret.cum) * (1 + day2.ret.day) - (1 + day2.ret.cum)) < 1e-12, 'cumulative return is the product of the days'); assert(day1.random.cum.p5 <= day1.random.cum.p50 && day1.random.cum.p50 <= day1.random.cum.p95); assert(day1.starts.min <= day1.starts.max);
assert(day2.outcomes.length === day1.alerts.length, 'every alert of day 1 has its result in day 2'); assert(!/最強|高手|建議跟單/.test(JSON.stringify([day1, day2, good, list])));
console.log('record day 1:', JSON.stringify({ date: day1.date, ret: day1.ret, random: day1.random.cum, btc: day1.btc, alerts: day1.alerts.length }));
// written once: on time it carries the numbers, late it is marked missed without numbers, and an existing file is never replaced
const due1 = (d.h0 + F + 25) * H, fresh = () => ({ start: F, days: 0, missed: [], last: null }), args = { M: Mx, E, S, rule, ruleHash: hash, missing: [] };
const onTime = L.recordFiles({ ...args, rec: fresh(), now: due1 + 7 * 60e3, exists: () => false });
assert.equal(onTime[0].name, 'record/2026-12-27.json'); assert.equal(onTime[0].body.ret.cum, day1.ret.cum); assert(!onTime[0].body.missed);
const lateRec = fresh(), tooLate = L.recordFiles({ ...args, rec: lateRec, now: due1 + 3 * H + 60e3, exists: () => false }).find(f => f.body.day === 1);
assert.equal(tooLate.body.missed, true); assert(!('ret' in tooLate.body) && !('alerts' in tooLate.body)); assert.deepEqual(lateRec.missed.slice(0, 1), ['2026-12-27']);
const keptRec = fresh(), kept = L.recordFiles({ ...args, rec: keptRec, now: due1 + 7 * 60e3, exists: n => n === 'record/2026-12-27.json' });
assert(!kept.some(f => f.name === 'record/2026-12-27.json'), 'an existing day must not be written again'); assert.equal(keptRec.days, 2);
console.log('record files: written once; a day written too late is marked missed');
// the record opens only after 24 hours in a row without a break, at the next selection hour, and is then never moved
{ const h = 499560, go = (rec, last, o = {}) => L.openRecord(rec, { rule, h0: d.h0, before: last - 1, last, at: (last + 1) * H + 7 * 60e3, ok: true, ...o });
  const old = go({ start: 1465, official: h, days: 0 }, h); assert.equal(old.start, null, 'the start set before this rule is withdrawn'); assert.equal(old.clean, 1);
  let rec = { start: null }; for (let i = 0; i < 23; i++) go(rec, h + i); assert.equal(rec.start, null); assert.equal(rec.clean, 23); go(rec, h + 23);
  assert(rec.start >= h + 24 - d.h0 && rec.start < h + 48 - d.h0 && (rec.start - rule.from) % 24 === 0); const start = rec.start; go(rec, h + 40, { before: h + 23 }); assert.equal(rec.start, start, 'a later break does not move it'); assert.equal(rec.clean, 0);
  rec = { start: null }; for (let i = 0; i < 20; i++) go(rec, h + i); go(rec, h + 23, { before: h + 19 }); assert.equal(rec.clean, 0, 'more than 3 hours between runs starts the count again');
  go(rec, h + 25, { before: h + 23 }); assert.equal(rec.start, null); for (let i = 26; i < 60; i++) go(rec, h + i); assert(rec.start !== null);
  rec = { start: null }; for (let i = 0; i < 23; i++) go(rec, h + i); go(rec, h + 23, { ok: false }); assert.equal(rec.start, null, 'an incomplete hour starts the count again');
  assert.equal(go({ start: 1465, days: 1 }, h, { begun: true }).start, 1465, 'a record that has begun is left alone'); }
console.log('record start: waits for 24 clean hours, then stays put');
// right after the hour turns the newest price may not be there yet: that hour waits for the next run instead of getting a stale price
{ const clock = { now: (base + 3) * H + 5e3 }, api = exchange(clock), real = api.candles; api.candles = async (c, a, b) => (await real(c, a, b)).filter(x => x.t < (base + 3) * H);
  const o = await L.collect({ api, data: small, state: null, now: clock.now }); assert.deepEqual(o.hours.map(x => x.h), [base, base + 1]); assert.equal(o.stats.held, 1); assert.equal(o.state.last, base + 1);
  clock.now += 40 * 60e3; const o2 = await L.collect({ api, data: small, state: null, now: clock.now }); assert.equal(o2.hours.length, 3); }
console.log('newest hour without its closing price: held back, not guessed');
// one line per account on a card: its net change over the 24 hours, from the recorded holdings; what could not be read is never shown as closed
{ const px = d.price.map(p => p[T]), rows = [...Mx.base].slice(0, 7), HRS = 40, at = T + HRS, usd = x => x * 1e6 / px[0], plan = {       // BTC, in million USD at each hour after the snapshot
    sells: i => i < 20 ? 16 : i < 22 ? 8 : i < 24 ? 4 : i < 26 ? 2 : 0, opensA: i => i < 25 ? 0 : 5, opensB: i => i < 26 ? 0 : 4, trip: i => i >= 24 && i < 28 ? 3 : 0, gone: i => i < 27 ? 0 : 6,
    trickle: i => i < 20 ? 6 : i < 21 ? 7.5 : Math.max(5, 7.5 - .2 * (i - 21)), late: i => i < 30 ? -9 : -2 }, name = Object.keys(plan), who = n => d.accounts[rows[name.indexOf(n)]];
  const unread = (n, i) => n === 'gone' ? i >= 30 : n === 'late' ? i < 22 : false, hand = Array.from({ length: HRS + 1 }, (_, q) => { const i = q - 1, x = { h: base + i, px, fd: d.coins.map(() => 0), pos: {}, eq: {}, miss: [] }; if (i < 0) x.seam = true;
    d.accounts.forEach((_, r) => { const z = rows.indexOf(r); if (z < 0 || unread(name[z], i)) { x.miss.push(r); return; } x.pos[r] = d.coins.map((_, k) => k ? 0 : usd(plan[name[z]](i))); }); return x; });
  const Mh = E.extend(M, hand), card = S.advise(Mh, at).cards.find(c => c.coin === 'BTC'), line = n => card.facts.filter(f => f.who === who(n)), all = JSON.stringify(card);
  assert.equal(E.signals(Mh).filter(s => s.k === 0 && s.i >= at - 24 && s.kind === 'cut' && s.j === rows[0]).length, 4, 'one seller sets off four signals');
  for (const n of name) assert(line(n).length <= 1, n + ' has more than one line');
  assert.equal(line('sells')[0].text, '平掉 1,600 萬美元的多單'); assert.equal(line('opensA')[0].text, '新開多單 500 萬美元');
  assert.equal(line('trip').length, 0); assert(card.facts.some(f => /另有 1 個帳戶進出後，24 小時淨變動不到 25 萬美元/.test(f.text)), 'the round trip is folded and counted');
  assert(/^新開多單 600 萬美元（這是 .* 最後讀到的倉位，之後讀不到，不代表已平倉）$/.test(line('gone')[0].text), line('gone')[0].text);
  assert(/^空單由 900 萬美元減到 200 萬美元（從 .* 才讀得到）$/.test(line('late')[0].text), line('late')[0].text);
  // sales too small to be events still count: the last large change was an add, the account ended smaller. It is the sixth by size, past the five lines shown, so read the tally
  assert(all.includes('6 個大戶照 24 小時淨變動各算一票：4 個偏多、2 個偏空') && card.more === 1, all);
  assert(!/減倉/.test(card.why), 'three of six accounts reduced: not mostly reducing, although most of the signals are cuts');
  // alone it is shown, with its net change; and a position is valued at the price now, so a falling price is not a sale
  const alone = E.extend(M, hand.map(x => ({ ...x, miss: d.accounts.map((_, r) => r).filter(r => r !== rows[5] || x.miss.includes(r)) }))), one = S.advise(alone, at).cards.find(c => c.coin === 'BTC');
  assert.equal(one.facts.find(f => f.who === who('trickle')).text, '多單由 600 萬美元減到 500 萬美元');
  const half = E.extend(M, hand.map((x, q) => ({ ...x, px: px.map((v, k) => k ? v : v * (1 - .05 * Math.max(0, q - 25) / 15)), miss: d.accounts.map((_, r) => r).filter(r => r !== rows[1]) }))), cheap = S.advise(half, at).cards.find(c => c.coin === 'BTC');
  assert.equal(cheap.facts.find(f => f.who === who('opensA')).text, '新開多單 475 萬美元'); }
console.log('cards: one line per account, round trips folded, unread is not closed');
// most accounts reducing while the money and the votes go the other way: the title says the votes and the largest move, not only 「減倉」
{ const px = d.price.map(p => p[T]), rows = [...Mx.base].slice(0, 3), usd = x => x * 1e6 / px[1], HRS = 30, at = T + HRS, when = S.when(M, at), names = rows.map(r => d.accounts[r].slice(0, 6));
  const card = (plan, lostAt = Infinity) => { const hand = Array.from({ length: HRS + 1 }, (_, q) => { const i = q - 1, x = { h: base + i, px, fd: d.coins.map(() => 0), pos: {}, eq: {}, miss: [] }; if (i < 0) x.seam = true;
    d.accounts.forEach((_, r) => { const z = rows.indexOf(r); if (z < 0 || (z === 0 && i >= lostAt)) x.miss.push(r); else x.pos[r] = d.coins.map((_, k) => k === 1 ? usd(plan[z][i < 20 ? 0 : 1]) : 0); }); return x; }); const Mh = E.extend(M, hand); return [S.advise(Mh, at).cards.find(c => c.coin === 'ETH'), Mh]; };
  const [mixed, Mh] = card([[1.38, 8.27], [5, 2], [-4, -1]]);
  assert.equal(mixed.why, `24 小時淨變動較大的 3 個大戶，2 個偏多、1 個偏空，意見不一。金額最大的是 ${names[0]}：多單由 138 萬美元加到 827 萬美元。其中 1 個減多單、1 個減空單，可能是看法改變，也可能只是停利或調整資金`);
  assert.equal(mixed.level, 'review'); assert.equal(mixed.code, 'cut'); assert.equal(mixed.trade, false);
  const [same] = card([[8, 0], [5, 2], [0, 0]]);
  assert.equal(same.why, `24 小時淨變動較大的 2 個大戶，動作都偏空。金額最大的是 ${names[0]}：平掉 800 萬美元的多單。其中 2 個減多單，可能是看法改變，也可能只是停利或調整資金`); assert.equal(same.code, 'cut-long');
  const [single] = card([[8, 0], [0, 0], [0, 0]]); assert.equal(single.why, `24 小時淨變動較大的只有 1 個大戶，動作偏空。${names[0]}：平掉 800 萬美元的多單。可能是看法改變，也可能只是停利或調整資金`);
  // the largest move belongs to an account that cannot be read any more: the title keeps saying so, like the line below it
  const [lost] = card([[8, 0], [5, 2], [0, 0]], 24); assert(/平掉 800 萬美元的多單（這是 .* 最後讀到的倉位，之後讀不到，不代表已平倉）。/.test(lost.why), lost.why);
  // the file says which zone its card times are in: files from before this release are UTC and do not
  assert.equal(good.cardTimes, 'Asia/Taipei');
  // every time on a card is Taiwan time: eight hours after the UTC hour it stands for
  assert.equal(Date.parse(`2027-${when.slice(0, 5).replace('/', '-')}T${when.slice(6)}Z`) % (24 * H), ((d.h0 + at + 8) % 24) * H);
  // the list's two fields: what is held now and the net change over 24 hours, both at the price now; unread stays unread
  assert.deepEqual(L.bookOf(Mh, rows[0], E.DEFAULTS.eventUsd), { coins: { ETH: 8270000 }, changes: [{ coin: 'ETH', was: 1380000, now: 8270000 }] });
  assert.deepEqual(L.bookOf(Mh, rows[0], 7e6).changes, []); assert.deepEqual(L.bookOf(Mh, 200, 1), { coins: null, changes: null });
  const cut = { ...Mh, held: Mh.held.map((x, n) => n + Mh.heldFrom === Mh.T - 25 ? x.map(() => null) : x) };
  assert.deepEqual(L.bookOf(cut, rows[0], 1), { coins: { ETH: 8270000 }, changes: null }, 'read now, not read a day ago: the change is unknown');
  const flat = card([[3.73, 0], [0, 0], [0, 0]])[1]; assert.deepEqual(L.bookOf(flat, rows[0], E.DEFAULTS.eventUsd), { coins: {}, changes: [{ coin: 'ETH', was: 3730000, now: 0 }] }, 'just closed is not the same as flat all along');
  const risen = { ...Mh, d: { ...Mh.d, price: Mh.d.price.map((p, k) => k === 1 ? p.map((v, i) => i === Mh.T ? v * 2 : v) : p) } }; assert.deepEqual(L.bookOf(risen, rows[1], 1).changes, [{ coin: 'ETH', was: 1e7, now: 4e6 }], 'both ends at the same price');
  const noPrice = { ...Mh, d: { ...Mh.d, price: Mh.d.price.map((p, k) => k === 1 ? p.map((v, i) => i === Mh.T ? null : v) : p) } }; assert.deepEqual(L.bookOf(noPrice, rows[0], 1), { coins: null, changes: null }, 'a holding without a price is not shown as nothing'); }
console.log('cards say the votes and the largest move; 24-hour changes keep unread apart from flat');
