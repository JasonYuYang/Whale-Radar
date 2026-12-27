import * as E from './engine.js'; import * as S from './suggest.js';
let M;
async function bytes(url, kind) { const r = await fetch(new URL(url, import.meta.url)); if (!r.ok) throw Error(url + ' ' + r.status); return r[kind](); }
export async function init() {
  const [d, w] = await Promise.all([bytes('data.json', 'json'), bytes('weights.json', 'json')]);
  const gz = Uint8Array.from(atob(w.gz), c => c.charCodeAt(0));
  M = E.load(d, new Uint8Array(await new Response(new Blob([gz]).stream().pipeThrough(new DecompressionStream('gzip'))).arrayBuffer()));
  const b = d.price[0]; let crash = 360; for (let i = 360; i < M.T - 24; i++) if (b[i] / b[i - 24] < b[crash] / b[crash - 24]) crash = i;
  return { h0: d.h0, T: d.T, coins: d.coins, accounts: d.accounts.length, usable: M.A, crash };
}
export function handle({ type, p }) {
  if (type === 'test') { const r = E.study(M, p, 1000); return { ret: r.ret, dd: r.dd, days: r.days, curve: r.curve, band: r.band, btc: E.curve(r.btc), btcRet: E.total(r.btc), fee: r.fee, fund: r.fund, swaps: r.swaps, pct: r.pct, verdict: S.verdict(r), roster: S.roster(M, r, p.look, p.every), signals: S.table(M, p.from, p.to) }; }
  if (type === 'advise') return S.advise(M, p.asof);
}
