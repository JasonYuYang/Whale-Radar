// @ts-nocheck
// Turns signals into suggestions. Each one carries its facts, reasoning, evidence for and against, and what would change it.
import * as E from './engine.js';
export const NAME = { open: '大戶開倉或反手', add: '大戶加倉', cut: '大戶大減倉', herd: '集體同向', crowd: '擁擠', panic: '急跌', panicbuy: '急跌且大戶買入' };
export const GATE = { n: 200, days: 60, bp: E.ROUND_TRIP_BP };
const usd = k => { const w = Math.abs(k) / 10; return w >= 1e4 ? `${(w / 1e4).toFixed(2)} 億美元` : w < 1 ? '不到 1 萬美元' : `${Math.round(w).toLocaleString('en-US')} 萬美元`; };
const sgn = (x, d = 0) => (x < 0 ? '−' : '+') + Math.abs(x).toFixed(d), pct = (x, d = 1) => sgn(x * 100, d) + '%';
const side = x => x > 0 ? '多' : '空';
// every time in a card is Taiwan time; the screens that show them say so
export const when = (M, i) => new Date((M.d.h0 + i + 8) * 36e5).toISOString().slice(5, 16).replace('T', ' ').replace('-', '/');
export const passes = r => r.n >= GATE.n && r.days >= GATE.days && !!r.ci && r.ci[0] > GATE.bp;
export function whyNot(r) {
  if (!r.n) return '還沒有任何已知結果的同類事件';
  const o = []; if (r.n < GATE.n) o.push(`只有 ${r.n} 次，少於 ${GATE.n} 次`); if (r.days < GATE.days) o.push(`只分布在 ${r.days} 天，少於 ${GATE.days} 天`);
  if (!r.ci) o.push('樣本太少，算不出區間'); else if (r.ci[0] <= GATE.bp) o.push(r.ci[0] <= 0 ? '區間包含 0 或更低，分不出是不是運氣' : '區間下限不足以支付成本'); return o.join('；');
}
const recText = r => r.n ? `過去 ${r.n.toLocaleString('en-US')} 次，順著訊號方向持有 24 小時，平均 ${sgn(r.bp)} bp，${Math.round(r.hit * 100)}% 有賺${r.ci ? `，95% 區間 ${sgn(r.ci[0])} 至 ${sgn(r.ci[1])} bp` : ''}` : '沒有已知結果的紀錄';

export function table(M, from, to) { return E.KINDS.map(k => { const r = E.record(M, k, 24, from, to); return { kind: k, name: NAME[k], ...r, pass: passes(r), why: whyNot(r) }; }); }

// the state of a coin's price at hour asof, and its falls during the last 24 hours, with no lockout
function drops(M, k, asof) {
  const P = M.d.price[k], hit = []; for (let i = Math.max(24, asof - 24); i < asof; i++) { if (!P[i - 23]) continue; const h1 = P[i + 1] / P[i] - 1, h24 = P[i + 1] / P[i - 23] - 1; if (h1 <= -.03 || h24 <= -.08) hit.push({ i, h1, h24 }); }
  const hi = Math.max(...P.slice(asof - 24, asof + 1).filter(Boolean)); return { hit, high: P[asof] / hi - 1, move: P[asof - 24] ? P[asof] / P[asof - 24] - 1 : null };
}
// how much lower the price went in the 24 hours after earlier first alerts whose outcome was known at asof
function furtherLow(M, asof) { const v = E.signals(M).filter(s => s.kind === 'panic' && s.i + 25 <= asof).map(s => { const P = M.d.price[s.k]; return Math.min(...P.slice(s.i + 1, s.i + 26)) / P[s.i + 1] - 1; }); return v.length >= 20 ? { n: v.length, med: E.quantile(v, .5), bad: E.quantile(v, .1) } : null; }

// What one account's position in a coin did over the 24 hours before asof, in thousand USD. Both ends are coins valued at the price at asof,
// so a move in the price alone is no change. Recorded holdings are used where they exist; the fixed snapshot has only its large changes.
// `since` / `seen` are set when the account could not be read at the start / the end: then the nearest hour that was read is used, never zero.
function netMove(M, r, k, asof) {
  const { d } = M, lo = asof - 25, hi = asof - 1, z = M.held ? M.heldFrom : Infinity, now = d.price[k][asof], at = i => M.held[i - z][r];
  if (!M.byRow) { M.byRow = new Map(); for (const e of d.events) { const q = e[2] * M.K + e[1]; if (!M.byRow.has(q)) M.byRow.set(q, []); M.byRow.get(q).push(e); } M.row = new Map(d.keep.map((x, j) => [x, j])); }
  const ev = (M.byRow.get(r * M.K + k) || []).filter(e => e[0] > lo && e[0] <= hi), old = ev.filter(e => e[0] <= z), coins = (e, x) => x * 1e3 / d.price[k][e[0]], j = M.row.get(r), known = i => i >= z ? !!at(i) : j === undefined || !!M.known[j * M.T + i];
  let first = lo < z && !old.length && M.held ? z : lo, last = hi; while (first < hi && !known(first)) first++; while (last > lo && !known(last)) last--;
  const a = lo < z && old.length ? coins(old[0], old[0][3]) : first >= z && at(first) ? at(first)[k] : null;
  const b = last >= z && at(last) ? at(last)[k] : old.length ? coins(old.at(-1), old.at(-1)[4]) : null;
  if (a === null || b === null) return null;
  return { a: a * now / 1e3, b: b * now / 1e3, since: first > lo && first !== z ? first : null, seen: last < hi ? last : null };
}
const moveText = (a, b) => a === 0 ? `新開${side(b)}單 ${usd(b)}` : b === 0 ? `平掉 ${usd(a)}的${side(a)}單` : a * b < 0 ? `由${side(a)}單 ${usd(a)}反手做${side(b)}，新倉位 ${usd(b)}` : `${side(a)}單由 ${usd(a)}${Math.abs(b) > Math.abs(a) ? '加' : '減'}到 ${usd(b)}`;
// the same move with what could not be read: a position last seen hours ago is never told as closed
const told = (M, { a, b, since, seen }) => moveText(a, b) + (since === null ? '' : `（從 ${when(M, since + 1)} 才讀得到）`) + (seen === null ? '' : `（這是 ${when(M, seen + 1)} 最後讀到的倉位，之後讀不到，不代表已平倉）`);

function build(M, asof, quick) {
  const { d } = M, recent = E.signals(M).filter(s => s.i >= asof - 24 && s.i < asof), rec = {}; for (const k of E.KINDS) rec[k] = E.record(M, k, 24, 0, asof, quick);
  const cards = [], low24 = quick ? null : furtherLow(M, asof);
  d.coins.forEach((coin, k) => {
    const S = recent.filter(s => s.k === k), D = drops(M, k, asof); if (!S.length && !D.hit.length) return;
    const by = t => S.filter(s => s.kind === t), P = d.price[k], now = P[asof], whales = [...by('open'), ...by('add'), ...by('cut')], facts = [];
    // one line per account: where its position stood 24 hours before and where it stands now, however many trades that took
    const latest = new Map(); for (const s of [...whales].sort((a, b) => a.i - b.i)) latest.set(s.j, s);
    const nets = [...latest.values()].map(s => ({ s, ...netMove(M, s.j, k, asof) })).filter(x => x.a !== undefined).map(x => ({ ...x, dir: Math.sign(x.b - x.a) }));
    const moved = nets.filter(x => Math.abs(x.b - x.a) * 1e3 >= E.DEFAULTS.eventUsd).sort((x, y) => Math.abs(y.b - y.a) - Math.abs(x.b - x.a)), round = nets.length - moved.length;
    for (const { s, a, b, since, seen } of moved.slice(0, 5)) facts.push({ t: when(M, s.i), who: d.accounts[s.j], text: told(M, { a, b, since, seen }) });
    const more = moved.length - facts.length, h = by('herd').at(-1), c = by('crowd').at(-1), first = D.hit[0], lastHit = D.hit.at(-1);
    if (round) facts.push({ t: when(M, Math.max(...nets.filter(x => !moved.includes(x)).map(x => x.s.i))), text: `${moved.length ? '另有 ' : ''}${round} 個帳戶進出後，24 小時淨變動不到 ${E.DEFAULTS.eventUsd / 1e4} 萬美元` });
    if (h) facts.push({ t: when(M, h.i), text: `之前 24 小時內 ${h.up + h.dn} 個帳戶開倉或加倉，${h.up} 個做多、${h.dn} 個做空` });
    // "unusual for this coin" and "majority" are different things
    const major = c ? Math.sign(c.long - c.short) : 0, odd = c ? (c.dir > 0 ? '多' : '空') : '';
    const crowdText = c ? (major === c.dir ? `多數人做${odd}，而且比平常更集中` : major === 0 ? `多空人數相同，但比平常偏${odd}` : `比平常偏${odd}，但多數仍做${side(major)}`) : '';
    if (c) facts.push({ t: when(M, c.i), text: `持倉帳戶 ${c.long} 多、${c.short} 空：${crowdText}` });
    if (first) facts.push({ t: when(M, lastHit.i), text: `急跌條件最近一次成立：1 小時 ${pct(lastHit.h1)}，24 小時 ${pct(lastHit.h24)}${D.hit.length > 1 ? `；過去 24 小時有 ${D.hit.length} 個小時成立` : ''}` });
    // one vote per account, by the same net change as its line, so one busy account cannot look like agreement
    const count = v => { const up = v.filter(x => x > 0).length; return [up, v.length - up]; }, [up, dn] = count(moved.map(x => x.dir)), votes = Math.sign(up - dn), split = !!h && votes !== 0 && votes !== h.dir, lean = split ? 0 : h ? h.dir : votes;
    // mostly reducing: more accounts ended smaller than ended bigger or on the other side; a turn that left under 1M USD counts as smaller
    const cuts = moved.filter(({ a, b }) => a !== 0 && (a * b < 0 ? Math.abs(b) < 1000 : Math.abs(b) < Math.abs(a))), closing = cuts.length > moved.length - cuts.length, kinds = [...new Set(S.map(s => s.kind))];
    const [gu, gd] = count([...latest.values()].map(s => s.dir)), gate = Math.sign(gu - gd);     // the check behind a "trade" card stays as it was: each account's latest signal
    const ok = kinds.filter(t => t !== 'crowd' && passes(rec[t])), okDir = [...new Set(ok.flatMap(t => by(t).map(s => s.dir)))], clash = ok.length && (okDir.length > 1 || (gate !== 0 && gate !== okDir[0]) || (h && h.dir !== okDir[0]));
    const back = first && (D.move >= 0 || (D.high > -.03 && asof - 1 - lastHit.i >= 6)), v = E.vol(M, k, asof), cap = Math.min(.05, .02 / v);
    let level, act, why, drop, code;     // code: a short stable name for the kind of card, so a screen can say it in another language
    const undo = '這些大戶回補原來的倉位';
    if (first && !back) { level = 'risk'; code = 'risk'; act = '預期波動變大，方向不明；檢查保證金'; drop = '價格回到 24 小時前的水準'; why = `${coin} 已從 24 小時高點跌 ${(-D.high * 100).toFixed(1)}%，波動放大時，強制平倉的風險先升高；過去的抄底紀錄還不能證明會賺`; }
    else if (ok.length && !clash) { level = 'trade'; code = okDir[0] > 0 ? 'trade-long' : 'trade-short'; act = `可以進入人工複核：做${side(okDir[0])}`; drop = undo; why = `「${NAME[ok[0]]}」通過樣本數、天數與成本門檻，方向也沒有互相矛盾；仍需新資料驗證`; }
    else if (ok.length) { level = 'review'; code = 'conflict'; act = '訊號互相矛盾，不開倉'; drop = undo; why = `「${NAME[ok[0]]}」雖然通過門檻，但其他大戶或訊號方向相反`; }
    else if (closing) { const ln = cuts.filter(s => s.a > 0).length, sh = cuts.length - ln, x = ln === sh ? '' : ln > sh ? '多' : '空'; level = 'review'; code = !x ? 'cut' : ln > sh ? 'cut-long' : 'cut-short'; drop = undo; act = x ? `手上有${x}單的人，重新檢查持有理由；不要因此反向開倉` : '重新檢查持有理由；不要因此開倉';
      // the votes first, then the largest move: most accounts can be reducing while the money goes the other way
      const top = moved[0], most = `${d.accounts[top.s.j].slice(0, 6)}：${told(M, top)}`, maybe = '可能是看法改變，也可能只是停利或調整資金', cut = [ln ? `${ln} 個減多單` : '', sh ? `${sh} 個減空單` : ''].filter(Boolean).join('、');
      why = moved.length === 1 ? `24 小時淨變動較大的只有 1 個大戶，動作偏${up ? '多' : '空'}。${most}。${maybe}` : `24 小時淨變動較大的 ${moved.length} 個大戶，${up && dn ? `${up} 個偏多、${dn} 個偏空，意見不一` : `動作都偏${up ? '多' : '空'}`}。金額最大的是 ${most}。其中 ${cut}，${maybe}`; }
    else if (round && !moved.length && !h && !c && !first) { level = 'watch'; code = 'unchanged'; act = '不需要動作'; drop = '出現新的大額淨變動'; why = '大戶進出後，倉位和 24 小時前差不多'; }
    else if (moved.length || h) { level = 'watch'; code = 'research'; act = '列入研究清單，不開倉'; drop = undo; why = split ? '集體訊號與大戶票數方向相反，沒有清楚訊號' : lean ? `大戶動作整體偏${side(lean)}，但同類訊號過去沒有通過門檻` : '大戶動作方向互相矛盾，沒有清楚訊號'; }
    else if (c && !first) { level = major === c.dir ? 'review' : 'watch'; code = major !== c.dir ? 'crowd-shift' : c.dir > 0 ? 'crowd-long' : 'crowd-short'; drop = '多空人數回到平常範圍'; act = major === c.dir ? `手上有${odd}單的人，檢查是否和多數人押同一邊` : '留意持倉人數正在改變，不需要動作'; why = major === c.dir ? `追蹤帳戶${crowdText}；反轉時，同方向的人可能同時出場` : `追蹤帳戶${crowdText}，還稱不上擁擠`; }
    else { level = 'watch'; code = 'recovered'; act = '急跌後已回升；仍要確認保證金足夠'; drop = '再次急跌時會重新警示'; why = `${coin} 過去 24 小時曾急跌，現在${D.move >= 0 ? `比 24 小時前高 ${(D.move * 100).toFixed(1)}%` : `離高點只差 ${(-D.high * 100).toFixed(1)}%`}`; }
    const lastI = Math.max(...S.map(s => s.i), lastHit ? lastHit.i : 0), card = { coin, k, level, code, act, why };
    if (!quick) {
      const agree = [moved.length ? `${moved.length} 個大戶照 24 小時淨變動各算一票：${up} 個偏多、${dn} 個偏空` : '', h ? `集體方向偏${side(h.dir)}` : '', c ? crowdText : ''].filter(Boolean), note = split ? '集體訊號和大戶票數相反，互相抵消。' : lean && c ? (lean === c.dir ? '新動作和持倉變化同方向。' : '新動作和持倉變化方向相反，證據互相抵消。') : up && dn ? '方向分歧，要打折看待。' : moved.length === 1 ? '只有一個帳戶，可能是個別原因。' : '';
      const steps = [
        { q: '這代表什麼？', a: whales.length ? '減倉和開倉都是已發生的成交，不是猜測。但只看得到 Hyperliquid 的部位，大戶可能在別的交易所有相反部位，所以動作不等於看法。' : first ? '這是價格已經發生的變化，不是預測。急跌後可能續跌，也可能反彈。' : '這是人數上的變化，不是金額，也不代表接下來的方向。' },
        { q: '訊號之間一致嗎？', a: agree.length ? agree.join('；') + '。' + note : '只有價格訊號，沒有大戶動作可以比對。' }];
      if (first) steps.push({ q: '現在才行動，還有用嗎？', a: `目前離 24 小時高點 ${pct(D.high)}。${low24 ? `過去 ${low24.n} 次警示之後，24 小時內再跌的中位數是 ${pct(low24.med)}，最差一成跌超過 ${(-low24.bad * 100).toFixed(1)}%。` : '過去警示不到 20 次，無法估計還會跌多少。'}警示通常在跌了一段之後才出現。` });
      else steps.push({ q: '現在才行動，來得及嗎？', a: `${D.move === null ? '' : `${coin} 過去 24 小時 ${pct(D.move)}。`}來回成本約 ${E.ROUND_TRIP_BP} bp，任何優勢都要先超過它。` });
      if (kinds.length) steps.push({ q: '同類訊號過去有用嗎？', list: kinds.map(t => ({ kind: NAME[t], text: recText(rec[t]), pass: t !== 'crowd' && passes(rec[t]), why: t === 'crowd' ? '只當作風險資訊，不當作方向' : whyNot(rec[t]) })) });
      const against = []; if (split) against.push('集體訊號與大戶票數相反'); if (up && dn) against.push(`${up} 個大戶動作偏多、${dn} 個偏空`); if (moved.length === 1) against.push('只有單一帳戶'); if (c && lean && major === c.dir && lean === c.dir) against.push('同方向已經擁擠'); if (whales.length || h || c) against.push('看不到其他交易所的對沖部位'); if (first) against.push('急跌後也常反彈，現在減碼可能賣在低點'); if (!ok.length && kinds.length) against.push('相關訊號都沒通過歷史門檻');
      const oc = asof + 24 <= M.T ? { ret: P[asof + 24] / now - 1, low: Math.min(...P.slice(asof, asof + 25)) / now - 1 } : null;
      const dirKinds = kinds.filter(t => t !== 'crowd');
      Object.assign(card, { facts, more, steps, against, price: now, vol: v, cap, size: level === 'trade' ? cap : 0, trade: level === 'trade', drop, until: when(M, lastI + 25), after: oc,
        change: level === 'trade' ? '新資料中的平均報酬轉為負值，或區間重新包含成本' : dirKinds.length ? `「${dirKinds.map(t => NAME[t]).join('」或「')}」累積到 ${GATE.n} 次、分布 ${GATE.days} 天以上，且區間下限高於 ${GATE.bp} bp` : '出現大戶成交或急跌；人數變化本身不會用來建議開倉' });
      card.rank = { trade: 0, risk: 1, review: 2, watch: 3 }[level] * 1e6 - whales.reduce((a, s) => a + Math.abs(s.b - s.a), 0) / 1e3;
    }
    cards.push(card);
  });
  return cards;
}
// the cards at one hour without the long explanations: what the public record lists as issued
export const brief = (M, asof) => build(M, asof, true);
export function advise(M, asof) {
  const cards = build(M, asof, false), old = asof - 24 >= 336 ? build(M, asof - 24, true) : null;
  for (const c of cards) { const o = old && old.find(x => x.coin === c.coin); c.was = !old ? null : !o ? 'new' : o.level === c.level && o.act === c.act ? 'same' : 'changed'; if (o) c.before = o.act; }
  cards.sort((a, b) => a.rank - b.rank);
  return { asof, at: when(M, asof), cards, ended: old ? old.filter(o => !cards.some(c => c.coin === o.coin)).map(o => ({ coin: o.coin, act: o.act })) : [], quiet: M.d.coins.filter(c => !cards.some(x => x.coin === c)), score: scorecard(M, asof) };
}
// replay one suggestion list a day up to asof and see what the price did next
export function scorecard(M, asof) {
  const o = {}; let days = 0;
  for (let i = asof - 24; i >= 360; i -= 24) { days++; for (const c of build(M, i, true)) { const P = M.d.price[c.k], r = P[i + 24] / P[i] - 1, l = Math.min(...P.slice(i, i + 25)) / P[i] - 1; (o[c.level] ||= []).push([r, l]); } }
  const all = []; for (let i = asof - 24; i >= 360; i -= 24) for (const P of M.d.price) if (P[i]) all.push([P[i + 24] / P[i] - 1, Math.min(...P.slice(i, i + 25)) / P[i] - 1]);
  const f = v => v && v.length ? { n: v.length, ret: E.mean(v.map(x => x[0])), up: v.filter(x => x[0] > 0).length / v.length, low: E.quantile(v.map(x => x[1]), .5) } : { n: 0 };
  return { days, rows: ['trade', 'risk', 'review', 'watch'].map(level => ({ level, ...f(o[level]) })), all: f(all) };
}

// the copied book at the end of the period, added up across accounts, and what changed in 24 hours
export function book(M, res, to) {
  const at = i => { let L = res.log[0]; for (const x of res.log) if (x.i <= i) L = x; const w = M.d.coins.map(() => 0), n = M.d.coins.map(() => [0, 0]); for (const j of L.held) for (let k = 0; k < M.K; k++) { const x = M.W[(j * M.T + i) * M.K + k]; w[k] += x / L.held.length; if (Math.abs(x) > .01) n[k][x > 0 ? 0 : 1]++; } return { w, n }; };
  const i = Math.min(to, M.T) - 1, a = at(i), b = res.rets.length > 30 ? at(i - 24) : null, sum = f => a.w.reduce((s, x) => s + f(x), 0);
  return { at: when(M, i + 1), net: sum(x => x), gross: sum(Math.abs), rows: M.d.coins.map((coin, k) => ({ coin, w: a.w[k], was: b ? b.w[k] : null, long: a.n[k][0], short: a.n[k][1] })).filter(x => Math.abs(x.w) >= .005).sort((x, y) => Math.abs(y.w) - Math.abs(x.w)) };
}
// What an account's own trades did to its net side over hours p+1..i, as a share of its equity: coins bought or sold at the hour's price.
// The rest of the change is price and equity moving under it. Needs the recorded holdings, so null for hours of the fixed snapshot.
function traded(M, j, p, i) {
  if (!M.held || p < M.heldFrom) return null;
  const r = M.d.keep[j], at = h => M.held[h - M.heldFrom][r]; let sum = 0, scale = null;
  for (let h = p; h <= i; h++) {
    const c = at(h); if (!c) return null;
    let gross = 0, w = 0; for (let k = 0; k < M.K; k++) { gross += Math.abs(c[k]) * (M.d.price[k][h + 1] || 0); w += Math.abs(M.W[(j * M.T + h) * M.K + k]); }
    if (gross > 0 && w > 0) scale = w / gross;      // one over equity, after the 3x cap; an empty book keeps the last one
    if (h > p) { const b = at(h - 1); let usd = 0; for (let k = 0; k < M.K; k++) usd += (c[k] - b[k]) * (M.d.price[k][h + 1] || 0); if (usd) { if (scale === null) return null; sum += usd * scale; } }
  }
  return sum;
}
// How the list's net side moved since 24 hours before, split in three: what the same accounts traded, what price and equity did, and what changing members did.
// For the detail page only. The six flip together often enough that as a headline it would be noise.
export function tilt(M, res, to) {
  const i = Math.min(to, M.T) - 1, p = i - 24; if (!res.log.length || p < res.log[0].i) return null;
  const at = x => { let L = res.log[0]; for (const y of res.log) if (y.i <= x) L = y; return L.held; };
  const net = (held, x) => held.reduce((s, j) => { let n = 0; for (let k = 0; k < M.K; k++) n += M.W[(j * M.T + x) * M.K + k]; return s + n / held.length; }, 0);
  const a = at(p), b = at(i), read = (held, x) => held.every(j => M.known[j * M.T + x]);
  if (!read(a, p) || !read(a, i) || !read(b, i)) return { unknown: true };     // an account that could not be read counts as flat in W: that is not the account changing its book
  const was = net(a, p), mid = net(a, i), now = net(b, i);
  const t = a.map(j => traded(M, j, p, i)), own = mid - was, trade = t.includes(null) ? null : t.reduce((s, x) => s + x / a.length, 0);
  return { was, now, own, trade, price: trade === null ? null : own - trade, swap: now - mid, changed: a.filter(j => !b.includes(j)).length };
}
// why each account is in the copy list at the last ranking
export function roster(M, res, look, every) {
  const L = res.log.at(-1); if (!L) return null; const { i } = L, s = E.scores(M, i, look), order = [...s.keys()].filter(j => s[j] > -Infinity).sort((a, b) => s[b] - s[a]);
  const row = j => { let r = 0, win = 0; for (let q = 0; q < look; q++) { let g = 0; for (let h = i - look * 24 + q * 24, e = h + 24; h < e; h++) g += M.ar[j * M.T + h]; r += g; win += g > 0; }
    const w = M.d.coins.map((c, k) => [c, M.W[(j * M.T + i - 1) * M.K + k]]).filter(x => Math.abs(x[1]) > .02).sort((a, b) => Math.abs(b[1]) - Math.abs(a[1])).slice(0, 3);
    return { who: M.d.accounts[M.d.keep[j]], place: order.indexOf(j) + 1, score: s[j], ret: r, win, w, isNew: L.added.includes(j), got: res.who.get(j) || 0 }; };
  return { at: when(M, i), pool: L.pool, look, every, rows: L.held.map(row), dropped: L.dropped.map(j => ({ who: M.d.accounts[M.d.keep[j]], place: order.indexOf(j) + 1 })) };
}

export function verdict(r) {
  const p = (x, d = 1) => pct(x, d), pc = x => (x * 100).toFixed(1).replace(/\.0$/, '') + '%', S = [], add = (q, ok, a) => S.push({ q, ok, a });
  add('扣掉 BTC 漲跌的影響，還有賺嗎？', r.hedged > 0 && r.t >= 2, `同期 BTC ${p(E.total(r.btc))}。組合平均淨部位是本金的 ${sgn(r.netAvg * 100)}%，${Math.round(r.shortShare * 100)}% 的時間偏空，所以大盤方向會直接影響成績。扣掉這部分後是 ${p(r.hedged)}，t 值 ${r.t.toFixed(1)}；至少要 2 才算明顯。`);
  add('是不是隨便選人也做得到？', r.pct >= .95, `用同一批帳戶隨機選人 1,000 次，中位數 ${p(r.rmed)}。這個成績勝過其中 ${pc(r.pct)}，門檻是 95%。`);
  add('每天的領先穩定嗎？', r.ci ? r.ci[0] > 0 : null, r.ci ? `平均每天比隨機選人多 ${sgn(r.excess * 1e4)} bp，95% 區間 ${sgn(r.ci[0] * 1e4)} 至 ${sgn(r.ci[1] * 1e4)} bp。${r.ci[0] > 0 ? '區間高於 0。' : '區間包含 0，所以可能沒有優勢。'}` : '少於 14 天，區間不可靠，所以不判斷。');
  add('前半和後半都有效嗎？', r.p1 >= .5 && r.p2 >= .5 && r.h1 > 0 && r.h2 > 0, `前半 ${p(r.h1)}，勝過 ${pc(r.p1)} 的隨機選人；後半 ${p(r.h2)}，勝過 ${pc(r.p2)}。`);
  add('是不是只靠少數幾天？', r.days >= 14 ? r.worst5 > 0 : null, r.days >= 14 ? `拿掉最賺的 5 天後，報酬變成 ${p(r.worst5)}。` : '天數太少，不判斷。');
  add('是不是只靠一個帳戶？', r.ret > 0 && r.no1 >= r.ret / 2, `從頭就不選貢獻最大的帳戶，報酬變成 ${p(r.no1)}。拿掉一個後至少要保留一半獲利才算通過。`);
  if (r.starts.length > 1) { const v = r.starts.map(x => x.ret), n = r.starts.filter(x => x.pct >= .95).length; add('換個起跑時刻還一樣嗎？', n >= 22, `同樣規則改在 24 個不同時刻起跑，報酬介於 ${p(Math.min(...v))} 和 ${p(Math.max(...v))}。其中 ${n} 個時刻勝過 95% 的隨機選人，至少要 22 個。`); }
  add('測試夠久嗎？', null, `目前 ${Math.round(r.days)} 天；以這種波動，就算優勢是真的，大約也要 9 個月到將近 2 年才分得出來，所以這項現在無法判定。`);
  const can = S.filter(x => x.ok !== null), n = can.filter(x => x.ok).length; return { steps: S, n, of: can.length, na: S.length - can.length, all: n === can.length };
}
