// @ts-nocheck
// Ten people followed for 30 days without a change: the top ten at one selection hour, whatever their places do later.
// The list changes most days, so it says whether the rule works and nothing about one person. This does the second.
// Each is followed alone with the engine's own costs: an hour late, 6.5 bp a side, funding paid, at most 3x.
// Everyone else who could be scored at the start is followed the same way, because "up 5%" means nothing until it is known what the others did.
import { iso, ranked } from './live.js';
export const DAYS = 30;
/** follow: { start: hour index, group: addresses once they are fixed, else null } */
export function followNow(M, E, rule, { start, group }) {
  const { h0, accounts, keep } = M.d, head = { v: 1, rule: rule.id, start: iso(h0 + start), end: iso(h0 + start + DAYS * 24), days: DAYS, dataTime: iso(h0 + M.T), simulated: '模擬績效，不是實際交易' };
  if (M.T < start) return { ...head, hours: 0, rows: null };
  const order = ranked(M, E, rule, start), who = j => accounts[keep[j]], hours = Math.max(0, Math.min(DAYS * 24, M.T - 1 - start)), to = start + hours;
  const all = order.map((j, p) => {
    const r = E.run(M, { from: start, to, fixed: [j] }).rets; let unread = 0; for (let i = start; i < to; i++) unread += !M.known[j * M.T + i];
    return { a: who(j), place: p + 1, ret: E.total(r), fall: E.drawdown(r), unread, curve: E.curve(r) };
  });
  const rets = all.map(x => x.ret), mid = E.quantile(rets, .5), mine = group ?? all.slice(0, rule.keep).map(x => x.a);
  return { ...head, hours, pool: all.length, others: { p25: E.quantile(rets, .25), p50: mid, p75: E.quantile(rets, .75) }, btc: E.total(E.hold(M, 'BTC', start, to)),
    above: hours ? all.filter(x => mine.includes(x.a) && x.ret > mid).length : null,
    rows: mine.map(a => { const x = all.find(y => y.a === a); return { ...x, rank: rets.filter(v => v > x.ret).length + 1 }; }) };
}
