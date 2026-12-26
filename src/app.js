import { DAY, MIN_DAYS, MIN_POOL, WEIGHTS, computeRisk, computeStats, findHedges, money, nearestLiq } from './core.js';
import { KEY, elsewhereOf, isCurrent, load, refresh, save, withPool } from './radar.js';

/** @typedef {import('./core.js').Position} Position */

const EVERY = 60_000;
let state = load();
/** @type {string|null} */
let open = null;
/** @type {string|null} */
let error = null;
let busy = false;

/** @template {HTMLElement} T @param {string} id @returns {T} */
const $ = (id) => /** @type {T} */ (document.getElementById(id));

/** @param {string} tag @param {Record<string, any>} [props] @param {(Node|string|null)[]} kids */
function h(tag, props = {}, ...kids) {
  const el = Object.assign(document.createElement(tag), props);
  el.append(...kids.filter((k) => k !== null));
  return el;
}

/** @param {number} t */
const clock = (t) => {
  const d = new Date(t);
  const day = d.toDateString() === new Date().toDateString() ? '' : `${d.getMonth() + 1}/${d.getDate()} `;
  return day + d.toLocaleTimeString('zh-TW', { hour: 'numeric', minute: '2-digit' });
};
/** @param {string} address */
const nameOf = (address) => state.pool.find((p) => p.address === address)?.name ?? address.slice(0, 6);
/** @param {number|null} v */
const pct = (v) => (v === null ? '無' : `${v.toFixed(1)}%`);

/** @param {number[]} values */
function sparkline(values) {
  const svg = document.createElementNS('http://www.w3.org/2000/svg', 'svg');
  svg.setAttribute('viewBox', '0 0 72 32');
  svg.setAttribute('aria-hidden', 'true');
  if (values.length < 2) return svg;
  const lo = Math.min(0, ...values);
  const span = Math.max(0, ...values) - lo || 1;
  /** @param {number} v */
  const y = (v) => (30 - ((v - lo) / span) * 28).toFixed(1);
  /** @param {string} d @param {string} cls */
  const path = (d, cls) => {
    const p = document.createElementNS('http://www.w3.org/2000/svg', 'path');
    p.setAttribute('d', d);
    p.setAttribute('class', cls);
    svg.append(p);
  };
  path(`M0 ${y(0)}H72`, 'zero');
  path(`M${values.map((v, i) => `${((i / (values.length - 1)) * 72).toFixed(1)} ${y(v)}`).join('L')}`, 'line');
  svg.classList.add(values[values.length - 1] >= 0 ? 'up' : 'down');
  return svg;
}

/** @param {Position} p */
const side = (p) => h('span', { className: p.size > 0 ? 'up' : 'down' }, p.size > 0 ? '做多' : '做空');

/** @param {string} address @param {number} i */
function boardRow(address, i) {
  const r = state.ranked.find((x) => x.address === address);
  const positions = state.snapshots[address]?.positions ?? [];
  const main = positions[0];
  const liq = nearestLiq(positions);
  const current = isCurrent(state, address, Date.now());
  const act = state.events.find((e) => e.address === address)?.text;
  const elsewhere = elsewhereOf(state, address, Date.now());
  const hedge = !elsewhere ? '・對沖不明' : findHedges(positions, elsewhere).length ? '・疑似對沖' : '';
  const li = h('li');
  li.append(h('button', {
    className: 'row', type: 'button', id: `row-${address}`, ariaExpanded: String(open === address),
    onclick: () => { open = open === address ? null : address; render(); },
  },
    h('span', {},
      h('span', { className: 'name' }, `${i + 1}　${nameOf(address)}`, act ? h('span', { className: 'act' }, act) : null),
      current ? null : h('span', { className: 'sub down' }, '讀不到最新資料，以下是舊的'),
      main ? h('span', { className: 'sub' }, side(main), ` ${main.coin} ${money(main.value)}`,
          positions.length > 1 ? ` +${positions.length - 1}` : '', hedge)
          : h('span', { className: 'sub' }, '空倉')),
    sparkline((state.history[address]?.week ?? []).map((p) => p.pnl)),
    h('span', { className: 'right' },
      h('span', { className: 'score' }, r ? `${Math.round(r.score)} 分` : '—'),
      h('span', { className: `sub ${liq !== null && liq < 10 ? 'down' : ''}` }, `離強平 ${pct(liq)}`)),
  ));
  if (open === address && r) li.append(detail(r, positions));
  return li;
}

/** @param {import('./core.js').Ranked} r @param {Position[]} positions */
function detail(r, positions) {
  /** @param {string} label @param {string} raw @param {number} points @param {number} weight */
  const line = (label, raw, points, weight) => h('tr', {},
    h('th', { scope: 'row' }, label), h('td', {}, raw), h('td', {}, points.toFixed(0)),
    h('td', {}, `×${Math.round(weight * 100)}%`), h('td', {}, (points * weight).toFixed(1)));
  return h('div', { className: 'detail' },
    h('table', {},
      h('thead', {}, h('tr', {}, ...['指標', '數值', '百分位', '權重', '得分'].map((t) => h('th', { scope: 'col' }, t)))),
      h('tbody', {},
        line('Sharpe', r.stats.sharpe.toFixed(2), r.parts.sharpe, WEIGHTS.sharpe),
        line('最大回撤', pct(r.stats.drawdown), r.parts.drawdown, WEIGHTS.drawdown),
        line('風控', `${r.risk.leverage.toFixed(1)}倍`, r.parts.risk, WEIGHTS.risk),
        line('賺錢天數', pct(r.stats.consistency), r.parts.consistency, WEIGHTS.consistency)),
      h('tfoot', {}, h('tr', {}, h('th', { scope: 'row', colSpan: 4 }, `總分（${r.stats.days} 天資料）`), h('td', {}, r.score.toFixed(1))))),
    ...positions.slice(0, 5).map((p) => h('p', {}, side(p),
      ` ${p.coin} ${money(p.value)}・${p.leverage} 倍・`,
      h('span', { className: p.upnl >= 0 ? 'up' : 'down' }, `${p.upnl >= 0 ? '浮盈' : '浮虧'} ${money(Math.abs(p.upnl))}`),
      `・離強平 ${pct(p.liqPct)}`)),
    h('p', { className: 'sub' }, r.address));
}

function render() {
  const focused = document.activeElement?.id;
  const stale = state.updatedAt > 0 && Date.now() - state.updatedAt > 5 * EVERY;
  $('status').textContent = busy ? '更新中…'
    : state.updatedAt ? `${clock(state.updatedAt)} 讀到${stale ? '（過期）' : ''}` : '還沒有資料';
  /** @type {HTMLButtonElement} */ ($('refresh')).disabled = busy;

  const notices = [
    error && `${error}。${state.updatedAt ? '畫面是舊資料。' : ''}請檢查網路後按右上角重試。`,
    state.provisional && '有些帳戶還沒讀到，排名是暫定的。',
    state.scoredAt && Date.now() - state.scoredAt > DAY + 5 * EVERY && `分數是 ${clock(state.scoredAt)} 算的，還沒能更新。`,
    state.updatedAt && state.ranked.length < MIN_POOL && `只有 ${state.ranked.length} 個帳戶能排名，樣本太少，排名僅供參考。`,
  ].filter(Boolean);
  $('notice').hidden = notices.length === 0;
  $('notice').textContent = notices.join(' ');

  const mains = state.board.flatMap((a) => state.snapshots[a]?.positions.slice(0, 1) ?? []);
  $('summary').textContent = state.updatedAt
    ? `前 ${state.board.length} 名：多 ${mains.filter((p) => p.size > 0).length}・空 ${mains.filter((p) => p.size < 0).length}　有效帳戶 ${state.ranked.length}/${state.pool.length}`
    : '';
  $('board').replaceChildren(...state.board.map(boardRow));

  const events = state.events.slice(0, 20);
  $('events-section').hidden = events.length === 0;
  $('events').replaceChildren(...events.map((e) => h('li', {}, h('span', {}, `${nameOf(e.address)}　${e.text}`), h('span', { className: 'sub' }, clock(e.t)))));

  $('all').replaceChildren(
    ...state.ranked.map((r) => h('li', {}, h('span', {}, `${r.rank}　${nameOf(r.address)}`), h('span', {}, r.score.toFixed(1)))),
    ...state.pool.filter((p) => state.updatedAt && !state.ranked.some((r) => r.address === p.address))
      .map((p) => h('li', { className: 'sub' }, h('span', {}, p.name), h('span', {}, whyUnranked(p.address)))));

  $('list-date').textContent = state.list.updatedAt
    ? `名單每週自動更新，這份是 ${state.list.updatedAt} 的。你的增減會保留。` : '還沒下載到最新名單，先用內建的 6 個。';
  $('accounts').replaceChildren(...state.pool.map((p) => h('li', {},
    h('span', {}, p.name, h('span', { className: 'sub' }, `${p.address.slice(0, 8)}…${p.address.slice(-4)}`)),
    h('button', { type: 'button', ariaLabel: `移除 ${p.name}`, onclick: () => remove(p.address) }, '移除'))));
  if (focused?.startsWith('row-')) document.getElementById(focused)?.focus();
}

/** @param {string} address */
function whyUnranked(address) {
  if (!isCurrent(state, address, Date.now())) return '讀不到';
  const { month } = state.history[address];
  if (!computeStats(month)) return `不足 ${MIN_DAYS} 天`;
  return computeRisk(state.snapshots[address].positions, month[month.length - 1].equity) ? '等待排名' : '幾乎空倉';
}

/** @param {typeof state} a @param {typeof state} b */
const sameEdits = (a, b) => JSON.stringify([a.added, a.removed]) === JSON.stringify([b.added, b.removed]);

async function update() {
  if (busy || state.pool.length === 0) return;
  busy = true;
  render();
  const started = state;
  // The pool may be edited while the request runs, here or in another tab.
  let edited = false;
  try {
    const next = await refresh(started);
    edited = !sameEdits(state, started);
    state = edited ? withPool(next, { added: state.added, removed: state.removed }) : next;
    error = null;
    save(state);
  } catch (e) {
    edited = !sameEdits(state, started);
    error = e instanceof Error ? e.message : String(e);
  }
  busy = false;
  render();
  if (edited) update();
}

/** @param {Parameters<typeof withPool>[1]} change */
function edit(change) {
  state = withPool(state, change);
  save(state);
  render();
  update();
}

/** @param {string} address */
function remove(address) {
  edit({
    added: state.added.filter((a) => a.address !== address),
    removed: [...state.removed, address],
  });
}

$('refresh').onclick = update;
$('add').onsubmit = (e) => {
  e.preventDefault();
  const form = /** @type {HTMLFormElement} */ (e.target);
  const data = new FormData(form);
  const address = String(data.get('address')).trim().toLowerCase();
  if (state.pool.some((p) => p.address === address)) return;
  edit({
    added: [...state.added, { address, name: String(data.get('name')).trim() || address.slice(0, 6) }],
    removed: state.removed.filter((a) => a !== address),
  });
  form.reset();
};
document.addEventListener('visibilitychange', () => { if (!document.hidden) update(); });
window.addEventListener('storage', (e) => { if (e.key === KEY) { state = load(); render(); } });
setInterval(() => { if (!document.hidden) update(); }, EVERY);
if ('serviceWorker' in navigator) navigator.serviceWorker.register('./sw.js');

render();
update();
