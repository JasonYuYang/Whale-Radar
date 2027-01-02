// The page for the ten people followed for 30 days. It only shows follow.json, written every hour by scripts/update-live.js.
import { taipei } from './day.js';
import { LIVE_URL } from './live.js';

/**
 * @typedef {{a:string, name:string, place:number, ret:number, fall:number, unread:number, curve:number[], rank:number}} Person
 * @typedef {{v:number, start:string, end:string, days:number, dataTime:string, hours:number, pool:number, btc:number, above:number|null,
 *   others:{p25:number, p50:number, p75:number}, rows:Person[]|null}} Follow
 */
const STALE_HOURS = 3;

/** @param {any} x @returns {Follow|null} */
export function parseFollow(x) {
  const num = Number.isFinite, time = (/** @type {any} */ t) => typeof t === 'string' && num(Date.parse(t));
  if (!x || x.v !== 1 || !time(x.start) || !time(x.end) || !time(x.dataTime) || !num(x.hours) || !num(x.days)) return null;
  if (x.rows === null) return x;
  return Array.isArray(x.rows) && num(x.pool) && num(x.btc) && [x.others?.p25, x.others?.p50, x.others?.p75].every(num) && (x.above === null || num(x.above))
    && x.rows.every((/** @type {any} */ r) => /^0x[0-9a-f]{40}$/.test(r?.a) && typeof r.name === 'string' && [r.place, r.ret, r.fall, r.unread, r.rank].every(num) && Array.isArray(r.curve) && r.curve.every(num)) ? x : null;
}

const pct = (/** @type {number} */ v) => { const s = (v * 100).toFixed(1); return `${v > 0 && s !== '0.0' ? '+' : ''}${s === '-0.0' ? '0.0' : s}%`; };
const when = (/** @type {string} */ t) => { const d = taipei(Date.parse(t)); return `${d.getUTCMonth() + 1}/${d.getUTCDate()} ${d.toISOString().slice(11, 16)}`; };

/** The line under the title. @param {Follow} f @param {number} now */
export function statusOf(f, now) {
  if (f.hours >= f.days * 24) return `${f.days} 天追完了 · ${when(f.start)} 到 ${when(f.end)}`;
  const old = now - Date.parse(f.dataTime) > STALE_HOURS * 36e5 ? `資料停在 ${when(f.dataTime)}，之後沒有更新` : `資料到 ${when(f.dataTime)}`;
  return f.rows ? `第 ${Math.floor(f.hours / 24) + 1} 天，共 ${f.days} 天 · ${old}` : `${when(f.start)} 開始 · ${old}`;
}
/** What the numbers say so far, next to what luck alone would give. @param {Follow} f @returns {[string, string]} */
export function answerOf(f) {
  if (!f.rows) return ['還沒開始', `台灣時間 ${when(f.start)} 選出當時的前 10 名，之後 ${f.days} 天不換人。`];
  if (f.above === null) return ['剛選好，還沒有結果', `固定追到 ${when(f.end)}。`];
  const n = f.rows.length, luck = `隨便挑 ${n} 人，大約也會有 ${Math.round(n / 2)} 人。`;
  return [`${n} 人裡有 ${f.above} 人比一般好`, f.hours >= f.days * 24 ? `${luck}一次 ${f.days} 天的結果，不能證明之後也會這樣。` : `${luck}還沒追完，先不要下結論。`];
}

/** @param {string} tag @param {string} text @param {string} [cls] */
const el = (tag, text, cls) => { const e = document.createElement(tag); e.textContent = text; if (cls) e.className = cls; return e; };
/** @param {number[]} curve growth of 1 at the end of each day */
function spark(curve) {
  const ns = 'http://www.w3.org/2000/svg', svg = document.createElementNS(ns, 'svg'), v = [1, ...curve], lo = Math.min(...v), span = Math.max(...v) - lo || 1;
  svg.setAttribute('viewBox', '0 0 72 32'); svg.setAttribute('aria-hidden', 'true');
  const y = (/** @type {number} */ x) => 30 - (x - lo) / span * 28;
  const add = (/** @type {string} */ cls, /** @type {string} */ points) => { const p = document.createElementNS(ns, 'polyline'); p.setAttribute('class', cls); p.setAttribute('points', points); svg.append(p); };
  add('zero', `0,${y(1)} 72,${y(1)}`);
  add('line', v.map((x, i) => `${(i / (v.length - 1) * 72).toFixed(1)},${y(x).toFixed(1)}`).join(' '));
  return svg;
}
/** @param {Person} p @param {Follow} f */
function person(p, f) {
  const li = el('li', '', 'person'), left = el('div', ''), right = el('div', '', 'right'), up = p.ret >= 0 ? 'up' : 'down';
  left.append(el('span', p.name, 'name'), el('span', `開始時第 ${p.place} 名`, 'sub'));
  if (!f.hours) { li.append(left); return li; }
  left.append(el('span', `最多跌過 ${pct(p.fall)}`, 'sub'));
  if (p.unread) left.append(el('span', `有 ${p.unread} 小時讀不到，當作沒有倉位`, 'sub warn'));
  const mid = el('div', '', up); if (p.curve.length > 1) mid.append(spark(p.curve));
  right.append(el('span', pct(p.ret), `score ${up}`), el('span', `${f.pool} 人中第 ${p.rank}`, 'sub'));
  li.append(left, mid, right); return li;
}

/** @param {Follow|null} f @param {number} now */
function render(f, now) {
  const $ = (/** @type {string} */ id) => /** @type {HTMLElement} */ (document.getElementById(id));
  $('status').textContent = f ? statusOf(f, now) : '讀不到追蹤資料，稍後再開一次';
  if (!f) return;
  const [head, line] = answerOf(f);
  $('answer').replaceChildren(el('strong', head), el('p', line, 'sub')); $('answer').hidden = false;
  $('people').replaceChildren(...(f.rows ?? []).map((p) => person(p, f)));
  $('compare').hidden = !f.rows || !f.hours; if ($('compare').hidden) return;
  $('others').replaceChildren(...[[`一般（${f.pool} 人的中位數）`, pct(f.others.p50)], ['中間一半的人', `${pct(f.others.p25)} 到 ${pct(f.others.p75)}`], ['買 BTC 放著', pct(f.btc)]]
    .map(([k, v]) => { const li = el('li', ''); li.append(el('span', k), el('span', v)); return li; }));
}

if (typeof document !== 'undefined') {
  fetch(`${LIVE_URL}follow.json`, { cache: 'no-cache', signal: AbortSignal.timeout(10_000) }).then((r) => (r.ok ? r.json() : null)).catch(() => null).then((x) => render(parseFollow(x), Date.now()));
}
