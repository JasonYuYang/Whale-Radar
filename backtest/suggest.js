// Turns signals into suggestions. Each one carries its facts, reasoning, evidence for and against, and what would change it.
import * as E from './engine.js';
export const NAME = { open: '大戶開倉或反手', add: '大戶加倉', cut: '大戶大減倉', herd: '集體同向', crowd: '擁擠', panic: '急跌', panicbuy: '急跌且大戶買入' };
export const GATE = { n: 200, days: 60, bp: E.ROUND_TRIP_BP };
const usd = k => { const w = Math.abs(k) / 10; return w >= 1e4 ? `${(w / 1e4).toFixed(2)} 億美元` : `${Math.round(w).toLocaleString('en-US')} 萬美元`; };
const sgn = (x, d = 0) => (x < 0 ? '−' : '+') + Math.abs(x).toFixed(d), pct = (x, d = 1) => sgn(x * 100, d) + '%';
const side = x => x > 0 ? '多' : '空';
export const when = (M, i) => new Date((M.d.h0 + i) * 36e5).toISOString().slice(5, 16).replace('T', ' ').replace('-', '/');
export const passes = r => r.n >= GATE.n && r.days >= GATE.days && !!r.ci && r.ci[0] > GATE.bp;
export function whyNot(r) {
  if (!r.n) return '還沒有任何已知結果的同類事件';
  const o = []; if (r.n < GATE.n) o.push(`只有 ${r.n} 次，少於 ${GATE.n} 次`); if (r.days < GATE.days) o.push(`只分布在 ${r.days} 天，少於 ${GATE.days} 天`);
  if (!r.ci) o.push('樣本太少，算不出區間'); else if (r.ci[0] <= GATE.bp) o.push(r.ci[0] <= 0 ? '區間包含 0 或更低，分不出是不是運氣' : '區間下限不足以支付成本'); return o.join('；');
}
const recText = r => r.n ? `過去 ${r.n.toLocaleString('en-US')} 次，順著訊號方向持有 24 小時，平均 ${sgn(r.bp)} bp，${Math.round(r.hit * 100)}% 有賺${r.ci ? `，95% 區間 ${sgn(r.ci[0])} 至 ${sgn(r.ci[1])} bp` : ''}` : '沒有已知結果的紀錄';

export function table(M, from, to) { return E.KINDS.map(k => { const r = E.record(M, k, 24, from, to); return { kind: k, name: NAME[k], ...r, pass: passes(r), why: whyNot(r) }; }); }

export function advise(M, asof) {
  const { d } = M, recent = E.signals(M).filter(s => s.i >= asof - 24 && s.i < asof), rec = {}; for (const k of E.KINDS) rec[k] = E.record(M, k, 24, 0, asof);
  const cards = [];
  d.coins.forEach((coin, k) => {
    const S = recent.filter(s => s.k === k); if (!S.length) return;
    const by = t => S.filter(s => s.kind === t), P = d.price[k], now = P[Math.min(asof, M.T)], whales = [...by('open'), ...by('add'), ...by('cut')];
    const facts = [];
    for (const s of whales.sort((a, b) => Math.abs(b.b - b.a) - Math.abs(a.b - a.a)).slice(0, 5)) {
      const what = s.kind === 'open' ? (s.a === 0 ? `新開${side(s.b)}單 ${usd(s.b)}` : `由${side(s.a)}反手做${side(s.b)}，新倉位 ${usd(s.b)}`) : s.kind === 'add' ? `${side(s.b)}單由 ${usd(s.a)} 加到 ${usd(s.b)}` : s.b === 0 ? `平掉 ${usd(s.a)}的${side(s.a)}單` : `${side(s.a)}單由 ${usd(s.a)} 減到 ${usd(s.b)}`;
      facts.push({ t: when(M, s.i), who: d.accounts[s.j], text: what });
    }
    const more = whales.length - facts.length;
    for (const s of by('herd')) facts.push({ t: when(M, s.i), text: `24 小時內 ${s.up + s.dn} 個帳戶開倉或加倉，${s.up} 個做多、${s.dn} 個做空` });
    for (const s of by('crowd')) facts.push({ t: when(M, s.i), text: `持倉帳戶 ${s.long} 多、${s.short} 空，${s.dir > 0 ? '偏多' : '偏空'}程度在過去紀錄的${s.dir > 0 ? '最高' : '最低'} 10%` });
    for (const s of by('panic')) facts.push({ t: when(M, s.i), text: `1 小時 ${pct(s.h1)}，24 小時 ${pct(s.h24)}；同一小時追蹤帳戶淨${s.flow > 0 ? '買入' : '賣出'} ${usd(s.flow)}` });
    // one vote per account (its latest direction), so one busy account cannot look like agreement
    const lastDir = new Map(); for (const s of [...whales].sort((a, b) => a.i - b.i)) lastDir.set(s.j, s.dir);
    const up = [...lastDir.values()].filter(x => x > 0).length, dn = lastDir.size - up, h = by('herd').at(-1), c = by('crowd').at(-1), p = by('panic').at(-1);
    const lean = h ? h.dir : up > dn ? 1 : dn > up ? -1 : 0, bigCut = by('cut').filter(s => s.dir === -Math.sign(s.a || 1)), closing = bigCut.length > by('open').length + by('add').length;
    const kinds = [...new Set(S.map(s => s.kind))], ok = kinds.filter(t => t !== 'crowd' && passes(rec[t]));
    const mv = P[asof - 24] ? now / P[asof - 24] - 1 : null, v = E.vol(M, k, asof), cap = Math.min(.05, .02 / v);
    let level, act, why;
    if (ok.length) { level = 'trade'; act = `可以進入人工複核：順著「${NAME[ok[0]]}」的方向`; why = `「${NAME[ok[0]]}」通過樣本數、天數與成本門檻，仍需新資料驗證`; }
    else if (p) { level = 'risk'; act = '暫停加碼，先檢查保證金；不要因為急跌就抄底'; why = `${coin} 已觸發急跌條件，波動放大時強制平倉的風險先升高；而過去的抄底紀錄還不能證明會賺`; }
    else if (closing) { const longs = bigCut.filter(s => s.a > 0).length, sh = bigCut.length - longs, x = longs === sh ? '' : longs > sh ? '多' : '空'; level = 'review'; act = x ? `手上有${x}單的人，重新檢查持有理由；不要因此反向開倉` : '重新檢查持有理由；不要因此開倉'; why = `大戶以減倉為主（多單 ${longs} 筆、空單 ${sh} 筆），可能是看法改變，也可能只是停利或調整資金`; }
    else if (c && !whales.length && !h) { level = 'review'; act = `手上有${side(c.dir)}單的人，檢查是否和多數人押同一邊`; why = `追蹤帳戶${c.dir > 0 ? '偏多' : '偏空'}的程度罕見；反轉時，同方向的人可能同時出場`; }
    else { level = 'watch'; act = '列入研究清單，不開倉'; why = lean ? `大戶動作整體偏${side(lean)}，但同類訊號過去沒有穩定賺錢` : '大戶動作方向互相矛盾，沒有清楚訊號'; }
    const dirOf = s => s.kind === 'crowd' ? '' : ` ${s.dir > 0 ? '看多' : '看空'}`;
    const steps = [
      { q: '這代表什麼？', a: whales.length ? `減倉和開倉都是已發生的成交，不是猜測。但只看得到 Hyperliquid 的部位，大戶可能在別的交易所有相反部位，所以動作不等於看法。` : p ? '這是價格已經發生的變化，不是預測。急跌後常見的風險是強制平倉接連發生，但方向可能延續，也可能反彈。' : '這是人數上的集中，不是金額，也不代表接下來的方向。' },
      { q: '訊號之間一致嗎？', a: [lastDir.size ? `${lastDir.size} 個大戶各算一票：${up} 個動作偏多、${dn} 個偏空` : '', h ? `集體方向偏${side(h.dir)}` : '', c ? `整體持倉偏${side(c.dir)}` : ''].filter(Boolean).join('；') + '。' + (lean && c ? (lean === c.dir ? '新動作和既有持倉同方向，表示更擁擠。' : '新動作和既有持倉方向相反，證據互相抵消。') : up && dn ? '方向分歧，要打折看待。' : lastDir.size === 1 ? '只有一個帳戶，可能是個別原因。' : '') },
      { q: '同類訊號過去有用嗎？', list: kinds.map(t => ({ kind: NAME[t], text: recText(rec[t]), pass: t !== 'crowd' && passes(rec[t]), why: t === 'crowd' ? '只當作風險資訊，不當作方向' : whyNot(rec[t]) })) },
      { q: '現在才行動，來得及嗎？', a: mv === null ? '沒有足夠價格資料。' : `${coin} 過去 24 小時 ${pct(mv)}。來回成本約 ${E.ROUND_TRIP_BP} bp，任何優勢都要先超過它。` },
    ];
    const against = []; if (up && dn) against.push(`有 ${Math.min(up, dn)} 個大戶動作方向相反`); if (lastDir.size === 1) against.push('只有單一帳戶'); if (c && lean && c.dir === lean) against.push('同方向已經擁擠'); against.push('看不到其他交易所的對沖部位'); if (!ok.length) against.push('相關訊號都沒通過歷史門檻');
    const oc = asof + 24 <= M.T ? P[asof + 24] / P[asof] - 1 : null, low = asof + 24 <= M.T ? Math.min(...P.slice(asof, asof + 25)) / P[asof] - 1 : null;
    cards.push({ coin, level, act, why, facts, more, steps, against, price: now, vol: v, cap, size: ok.length ? cap : 0, trade: ok.length > 0,
      change: ok.length ? '新資料中的平均報酬轉為負值，或區間重新包含成本' : `同類訊號累積到 ${GATE.n} 次、分布 ${GATE.days} 天以上，且區間下限高於 ${GATE.bp} bp`,
      drop: p ? '24 小時內沒有再觸發急跌' : '這些大戶回補原來的倉位，或 24 小時內沒有新動作', until: when(M, asof + 24), after: oc === null ? null : { ret: oc, low }, rank: { trade: 0, risk: 1, review: 2, watch: 3 }[level] * 1e6 - whales.reduce((a, s) => a + Math.abs(s.b - s.a), 0) / 1e3 });
  });
  cards.sort((a, b) => a.rank - b.rank);
  return { asof, at: when(M, asof), cards, quiet: d.coins.filter(c => !cards.some(x => x.coin === c)) };
}

// why each account is in the copy list at the last ranking
export function roster(M, res, look, every) {
  const L = res.log.at(-1); if (!L) return null; const { i } = L, s = E.scores(M, i, look), order = [...s.keys()].filter(j => s[j] > -Infinity).sort((a, b) => s[b] - s[a]);
  const row = j => { let r = 0, win = 0; for (let q = 0; q < look; q++) { let g = 0; for (let h = i - look * 24 + q * 24, e = h + 24; h < e; h++) g += M.ar[j * M.T + h]; r += g; win += g > 0; }
    const w = M.d.coins.map((c, k) => [c, M.W[(j * M.T + i - 1) * M.K + k]]).filter(x => Math.abs(x[1]) > .02).sort((a, b) => Math.abs(b[1]) - Math.abs(a[1])).slice(0, 3);
    return { who: M.d.accounts[M.d.keep[j]], place: order.indexOf(j) + 1, score: s[j], ret: r, win, w, isNew: L.added.includes(j), got: res.who.get(j) || 0 }; };
  return { at: when(M, i), pool: L.pool, look, every, rows: L.held.map(row), dropped: L.dropped.map(j => ({ who: M.d.accounts[M.d.keep[j]], place: order.indexOf(j) + 1 })) };
}

export function verdict(r, look) {
  const p = (x, d = 1) => pct(x, d), pc = x => Math.round(x * 100) + '%', S = [];
  S.push({ q: '有沒有贏大盤？', ok: r.ret > E.total(r.btc) && r.ret > E.total(r.mkt), a: `跟單 ${p(r.ret)}，BTC ${p(E.total(r.btc))}，12 檔平均 ${p(E.total(r.mkt))}。贏大盤不代表會選人，因為組合可能只是剛好偏空或偏多。` });
  S.push({ q: '是不是隨便選人也做得到？', ok: r.pct >= .95, a: `用同一批帳戶隨機選人 1,000 次，中位數 ${p(r.rmed)}。這個成績勝過其中 ${pc(r.pct)}；要到 95% 才算少見。` });
  S.push({ q: '每天的領先穩定嗎？', ok: !!r.ci && r.ci[0] > 0, a: r.ci ? `平均每天比隨機選人多 ${sgn(r.excess * 1e4)} bp，95% 區間 ${sgn(r.ci[0] * 1e4)} 至 ${sgn(r.ci[1] * 1e4)} bp。${r.ci[0] > 0 ? '區間高於 0。' : '區間包含 0，所以可能沒有優勢。'}` : '少於 10 天，無法計算區間。' });
  S.push({ q: '前半和後半都有效嗎？', ok: r.p1 >= .5 && r.p2 >= .5 && r.h1 > 0 && r.h2 > 0, a: `前半 ${p(r.h1)}，勝過 ${pc(r.p1)} 的隨機選人；後半 ${p(r.h2)}，勝過 ${pc(r.p2)}。` });
  S.push({ q: '是不是只靠少數幾天？', ok: r.worst5 !== null && r.worst5 > 0, a: r.worst5 === null ? '天數太少，無法判斷。' : `拿掉最賺的 5 天後，報酬變成 ${p(r.worst5)}。` });
  if (r.starts.length) S.push({ q: '換個起跑時刻還一樣嗎？', ok: Math.min(...r.starts) > 0, a: `同樣規則延後 0 至 23 小時開始，結果介於 ${p(Math.min(...r.starts))} 和 ${p(Math.max(...r.starts))}。差距越大，單一數字越不能相信。` });
  S.push({ q: '測試夠久嗎？', ok: r.days >= 90, a: `只有 ${Math.round(r.days)} 天。至少要 90 天，並涵蓋上漲和下跌行情。` });
  const n = S.filter(x => x.ok).length; return { steps: S, n, of: S.length, proven: n === S.length };
}
