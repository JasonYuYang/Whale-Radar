// @ts-nocheck
import * as E from './engine.js'; import * as S from './suggest.js'; import { status, listNow, iso, INCOMPLETE } from './live.js';
// Hours recorded after the fixed snapshot live on their own branch, so main is not pushed to every hour.
const LIVE = 'https://raw.githubusercontent.com/JasonYuYang/Whale-Radar/live-data/';
let M;
async function live(d, rule) {
  const get = async f => { const r = await fetch(LIVE + f, { cache: 'no-store' }); if (!r.ok) throw Error(f + ' ' + r.status); return r.json(); };
  const st = await get('state.json'); if (st.rule !== rule.id) throw Error('live data is for another rule');
  const days = await Promise.all(st.files.map(get)); return { st, hours: days.flatMap(x => x.hours) };
}
async function bytes(url, kind) { const r = await fetch(new URL(url, import.meta.url)); if (!r.ok) throw Error(url + ' ' + r.status); return r[kind](); }
export async function init() {
  const [d, w] = await Promise.all([bytes('data.json', 'json'), bytes('weights.json', 'json')]);
  const gz = Uint8Array.from(atob(w.gz), c => c.charCodeAt(0));
  M = E.load(d, new Uint8Array(await new Response(new Blob([gz]).stream().pipeThrough(new DecompressionStream('gzip'))).arrayBuffer()));
  const rule = await bytes('rule.json', 'json'); E.sameRule(rule, d);
  // Without the hourly data the page still works on the fixed snapshot, and says how old that is.
  let now = null; try { const x = await live(d, rule); M = E.extend(M, x.hours); const s = status(x.st.health, rule, Date.now()); now = { hours: M.liveHours, health: x.st.health, record: x.st.record, ok: s.ok, why: s.why, text: INCOMPLETE }; const l = listNow(M, E, rule); now.list = { at: l.at, dataTime: iso(l.asof), pool: l.pool, rows: l.rows.filter(x => x.held).map(x => ({ a: x.a, place: x.place })) }; } catch (e) { console.warn('live data not loaded', e); }
  const b = d.price[0]; let crash = 360; for (let i = 360; i < M.T - 24; i++) if (b[i] / b[i - 24] < b[crash] / b[crash - 24]) crash = i;
  return { h0: d.h0, T: M.T, fixedT: M.fixedT, from: rule.from, coins: d.coins, accounts: d.accounts.length, usable: M.A, crash, live: now };
}
export function handle({ type, p }) {
  if (type === 'test') {
    const r = E.study(M, p, 1000), keep = ['ret', 'days', 'fall', 'fallBtc', 'curve', 'band', 'fee', 'fund', 'swaps', 'pct', 'coin', 'long', 'short', 'up', 'down', 'bestGot', 'no1', 'netAvg', 'shortShare', 'grossAvg', 'grossMax', 'week', 'day', 'mix', 'stops'];
    return { ...Object.fromEntries(keep.map(k => [k, r[k]])), best: M.d.accounts[M.d.keep[r.best]], btc: E.curve(r.btc), btcRet: E.total(r.btc), verdict: S.verdict(r), roster: S.roster(M, r, p.look, p.every), book: S.book(M, r, p.to), tilt: S.tilt(M, r, p.to), held: r.held.map(j => M.d.accounts[M.d.keep[j]]), signals: S.table(M, p.from, p.to) };
  }
  if (type === 'advise') return S.advise(M, p.asof);
}
