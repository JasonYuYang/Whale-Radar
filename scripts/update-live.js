// @ts-nocheck
// Hourly job: read the hours that ended since the last run, join them to the fixed snapshot, and write the current list,
// the current alerts, the data's health and the daily public record into a checkout of the `live-data` branch.
//   node scripts/update-live.js --out <dir> [--official] [--max-hours 48] [--record-from <hour index>]
// --official is passed only on main: the public record starts with the first such run. Everything read before it is marked "back" (事後補算).
// Read-only: public info endpoints, no keys, no orders.
import fs from 'node:fs'; import path from 'node:path'; import zlib from 'node:zlib'; import crypto from 'node:crypto';
import { post, settle } from '../src/api.js';
import * as E from '../backtest/engine.js'; import * as S from '../backtest/suggest.js'; import * as L from '../backtest/live.js';

const arg = (name, fallback = null) => { const i = process.argv.indexOf('--' + name); return i < 0 ? fallback : process.argv[i + 1] ?? true; };
const root = new URL('../backtest/', import.meta.url).pathname, out = arg('out'), official = process.argv.includes('--official');
if (!out) { console.error('usage: node scripts/update-live.js --out <dir>'); process.exit(2); }
const read = (f, fallback = null) => { try { return JSON.parse(fs.readFileSync(f, 'utf8')); } catch (e) { if (e.code === 'ENOENT') return fallback; throw e; } };
const write = (f, x) => { fs.mkdirSync(path.dirname(f), { recursive: true }); fs.writeFileSync(f, JSON.stringify(x) + '\n'); };
const sleep = ms => new Promise(r => setTimeout(r, ms));
/** Five tries with a growing wait: the exchange and the network both drop requests now and then. */
async function retry(fn) { let err; for (const wait of [0, 2e3, 6e3, 15e3, 30e3]) { if (wait) await sleep(wait); try { return await fn(); } catch (e) { err = e; } } throw err; }
const api = {
  fills: (user, startTime, endTime) => retry(() => post({ type: 'userFillsByTime', user, startTime, endTime }, 20)),
  state: user => retry(() => post({ type: 'clearinghouseState', user }, 2)),
  portfolio: user => retry(() => post({ type: 'portfolio', user }, 20)),
  candles: (coin, startTime, endTime) => retry(() => post({ type: 'candleSnapshot', req: { coin, interval: '1h', startTime, endTime } }, 20, 60)),
  funding: (coin, startTime) => retry(() => post({ type: 'fundingHistory', coin, startTime }, 20, 20)),
};

const rule = read(root + 'rule.json'), data = read(root + 'data.json'), ruleHash = crypto.createHash('sha256').update(fs.readFileSync(root + 'rule.json')).digest('hex');
E.sameRule(rule, data);
const fixed = E.load(data, new Uint8Array(zlib.gunzipSync(Buffer.from(read(root + 'weights.json').gz, 'base64'))));
const started = Date.now(), now = +arg('now', started), clock = () => now + Date.now() - started, budget = +arg('minutes', 40) * 60e3, maxHours = +arg('max-hours', 48);
let state = read(path.join(out, 'state.json')), total = { hours: 0, read: 0, quick: 0, failed: 0, capped: 0, lost: 0, off: 0, drift: 0, equityRead: 0, equityFailed: 0 }, more = false, last = null;
const before = state ? state.last : Math.floor(started / L.HOUR) - 1, missingBefore = new Set(state?.missing);
if (state && state.rule !== rule.id) throw Error(`state.json belongs to ${state.rule}, the rule file says ${rule.id}: a new rule needs a new record`);

// 1. collect, a batch of hours at a time, saving after each batch so an interrupted first run carries on where it stopped
do {
  const got = await L.collect({ api, data, state, now: clock(), clock, maxHours, each: (items, fn) => settle(items, fn) });
  const st = got.state, wasOfficial = st.record.official; last = got.stats; more = got.stats.more;
  for (const k of Object.keys(total)) total[k] += got.stats[k] || 0;
  const add = (got.seam ? [got.seam] : []).concat(got.hours);
  for (const x of add) {
    if (!x.seam) { if (wasOfficial === null || x.h < wasOfficial) x.back = 1; if (got.stats.at - (x.h + 1) * L.HOUR > rule.health.staleHours * L.HOUR) x.late = 1;
      if (x.late || x.miss.length / data.accounts.length > rule.health.unreadShare) st.missing.push(x.h); }
    const name = `days/${L.dayOf(x.h)}.json`, file = path.join(out, name), day = read(file, { date: L.dayOf(x.h), hours: [] });
    if (day.hours.some(y => y.h === x.h && !!y.seam === !!x.seam)) continue;           // already written: never twice, never changed
    day.hours.push(x); write(file, day); if (!st.files.includes(name)) st.files.push(name);
  }
  st.rule = rule.id; st.missing = [...new Set(st.missing)].slice(-2000);
  state = st; write(path.join(out, 'state.json'), state);
  console.log('batch', JSON.stringify(got.stats));
} while (more && Date.now() - started < budget);

const checked = await L.verify({ api, data, state, clock, rows: L.sample(state) });
for (const x of checked) console.log('VERIFY', JSON.stringify(x));

// 2. join the fixed snapshot and judge the data
const hours = state.files.flatMap(f => read(path.join(out, f)).hours), M = E.extend(fixed, hours);
if (M.T !== state.last - data.h0 + 1) throw Error(`day files reach hour ${data.h0 + M.T - 1} but state.json says ${state.last}`);
const list = L.listNow(M, E, rule), lastHour = hours.at(-1);
state.health = { last: state.last, lastEnd: L.iso(state.last + 1), total: data.accounts.length, unread: lastHour.miss.length, noEquity: state.eq.filter(e => e === null).length,
  scorable: list.pool, missing: state.missing.filter(h => h > state.last - 14 * 24).map(L.iso), failed: total.failed, capped: total.capped, lost: total.lost, off: total.off, drift: total.drift, verify: { checked: checked.length, matched: checked.filter(x => x.match).length }, checkedAt: new Date(clock()).toISOString() };
const st = L.status(state.health, rule, clock()); state.health.status = st.ok ? 'ok' : 'incomplete'; state.health.why = st.why;
const { run, ...listFile } = list; write(path.join(out, 'list.json'), { v: 1, ...listFile, status: state.health.status, note: '測試中的名單。這不是成績排名，也不是投資建議。' });
write(path.join(out, 'alerts.json'), { ...L.alertsNow(M, S, rule, state.health, clock()), health: state.health });

// 3. the public record: one file a day, written once
const rec = state.record, written = [];
if (rec.start === null && arg('record-from')) { rec.start = +arg('record-from'); rec.test = true; }        // test runs only
if (rec.official === null && official && !more && st.ok) rec.official = state.last + 1;      // hours read before this are marked "back"
// day 1 waits until the job has run without a break for a day (live.js, openRecord)
if (official && !rec.test) L.openRecord(rec, { rule, h0: data.h0, before, last: state.last, at: started, ok: st.ok && !more && !state.missing.some(h => !missingBefore.has(h)),
  begun: fs.existsSync(path.join(out, 'record')) && fs.readdirSync(path.join(out, 'record')).length > 0 });
// state.json only ever counts record days whose files are already on the branch, that is, published together with their proof of time.
// A day written in this run is counted by the next run, read back from its file. A day whose file never arrived is written again.
const dayFile = N => `record/${L.dayOf(data.h0 + rec.start + 24 * (N - 1))}.json`;
if (rec.start !== null) { rec.days = 0; rec.missed = []; rec.last = null;
  for (let f; (f = read(path.join(out, dayFile(rec.days + 1)))); ) { rec.days++; if (f.missed) rec.missed.push(f.date); else rec.last = { day: f.day, date: f.date, rule: f.ret.cum, random: f.random.cum.p50, btc: f.btc.cum, starts: f.starts }; } }
for (const f of L.recordFiles({ M, E, S, rule, ruleHash, rec: structuredClone(rec), missing: state.missing, now: clock(), exists: name => fs.existsSync(path.join(out, name)) })) { write(path.join(out, f.name), f.body); written.push(f.name); }
write(path.join(out, 'state.json'), state);
const summary = { last: state.health.lastEnd, hoursWritten: total.hours, seconds: Math.round((Date.now() - started) / 1e3), accounts: data.accounts.length, unread: state.health.unread, failedReads: total.failed, pageLimit: total.capped, olderFillsOutOfReach: total.lost, notMatchingExchange: total.off, drift: total.drift, noEquity: state.health.noEquity, quick: total.quick, fillsRead: total.read, scorable: `${list.pool}/${data.accounts.length}`, verified: `${checked.filter(x => x.match).length}/${checked.length}`, status: state.health.status, record: written, recordStart: rec.start === null ? null : L.iso(data.h0 + rec.start), cleanHours: rec.clean ?? null, more };
console.log('SUMMARY', JSON.stringify(summary));
if (process.env.GITHUB_OUTPUT) fs.appendFileSync(process.env.GITHUB_OUTPUT, `more=${more}\nrecord=${written.join(' ')}\n`);
