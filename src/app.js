import { DAY, MIN_DAYS, MIN_POOL, WEIGHTS, computeRisk, computeStats, findHedges, money, nearestLiq } from './core.js';
import { KEY, elsewhereOf, isCurrent, load, refresh, save, withPool } from './radar.js';
import { LIVE_KEY, fetchLive, heldRows, listStale, loadLive, riskLine, saveLive } from './live.js';
import { unread, warnings } from './notes.js';
import { DUST_USD, against, clock, dayOf, dayText, price, tally } from './day.js';

/** @typedef {import('./core.js').Position} Position */

const EVERY = 60_000;
let state = load();
// The list under test and the line about risk, from the hourly files. Until the list is ready the page ranks as before.
let live = loadLive();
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

/** @param {string} address */
const nameOf = (address) => (heldRows(live.list) ? live.list?.rows.find((r) => r.a === address)?.name ?? state.added.find((p) => p.address === address)?.name : state.pool.find((p) => p.address === address)?.name) ?? address.slice(0, 6);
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
/** @param {number|null|undefined} v */
const entry = (v) => (v ? `均價 ${price(v)}` : '');
/** The biggest position, his average entry, and how many more there are. @param {Position[]} ps */
const book = ([main, ...rest]) => [side(main), ` ${main.coin} ${money(main.value)}${main.entry ? `（${entry(main.entry)}）` : ''}${rest.length ? `，另有 ${rest.length} 個倉位` : ''}`];
/** One line per position for the details, the first five. @param {Position[]} ps */
const lines = (ps) => [...ps.slice(0, 5).map((p) => h('p', {}, side(p),
  ` ${p.coin} ${money(p.value)}・${p.leverage} 倍・${p.entry ? `進場${entry(p.entry)}・` : ''}`,
  h('span', { className: p.upnl >= 0 ? 'up' : 'down' }, `${p.upnl >= 0 ? '浮盈' : '浮虧'} ${money(Math.abs(p.upnl))}`),
  `・離強平 ${pct(p.liqPct)}`)), ps.length > 5 ? h('p', { className: 'sub' }, `另有 ${ps.length - 5} 個較小的倉位`) : null].filter((x) => x !== null);
/** What a listed account did over the 24 hours before the list's data time. @param {import('./live.js').Row} row @param {number} max */
const listedDay = (row, max) => dayText(row.changes, { money, scope: '，12 檔幣', min: live.list?.changeUsd, max });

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
      main ? h('span', { className: 'sub' }, ...book(positions), hedge)
          : h('span', { className: 'sub' }, address in state.snapshots ? '空倉' : '倉位沒讀到')),
    sparkline((state.history[address]?.week ?? []).map((p) => p.pnl)),
    h('span', { className: 'right' },
      h('span', { className: 'score' }, r ? `${Math.round(r.score)} 分` : '—'),
      h('span', { className: `sub ${liq !== null && liq < 10 ? 'down' : ''}` }, `離強平 ${address in state.snapshots ? pct(liq) : '不明'}`)),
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
    ...lines(positions),
    h('p', { className: 'sub' }, r.address));
}

/** A row of the list under test. Place, side and warnings come from list.json; the positions are read here. @param {import('./live.js').Row} row */
function listRow(row) {
  const address = row.a;
  // The side counts every market; the positions read here are the main market's only. Say so, and never call a position the biggest when it is not.
  const other = row.info?.otherNotional ?? 0, top = row.info?.top ?? null, away = !!top && top.coin.includes(':');
  const late = readLate(row);
  const positions = state.snapshots[address]?.positions ?? [];
  const main = positions[0];
  const liq = nearestLiq(positions);
  const read = address in state.snapshots;
  const current = isCurrent(state, address, Date.now());
  const act = state.events.find((e) => e.address === address)?.text;
  const notes = warnings(row.info);
  const li = h('li');
  li.append(h('button', {
    className: 'row list', type: 'button', id: `row-${address}`, ariaExpanded: String(open === address),
    onclick: () => { open = open === address ? null : address; render(); },
  },
    h('span', {},
      h('span', { className: 'name' }, `第 ${row.place} 名　${row.name}`, act ? h('span', { className: 'act' }, act) : null),
      read && !current ? h('span', { className: 'sub down' }, '讀不到最新倉位，以下是舊的') : null,
      h('span', { className: 'sub' }, h('span', { className: row.side.dir === 'long' ? 'up' : row.side.dir === 'short' ? 'down' : '' }, labelOf(row, main)), late,
        main ? (other > 0 ? '　主市場最大倉 ' : '　最大倉 ') : '', ...(main ? book(positions) : [read ? '' : '　倉位沒讀到'])),
      h('span', { className: 'sub' }, listedDay(row, 2)),
      other > 0 ? h('span', { className: 'sub' }, `其他市場另有 ${money(other)}，沒有列在這裡`) : null,
      notes.length ? h('span', { className: 'sub warn' }, notes.slice(0, 2).map((n) => n.tag).join('・')) : null),
    h('span', { className: 'right' },
      h('span', { className: 'sub' }, row.lev === null ? '槓桿不明' : `槓桿 ${row.lev >= 2.99 ? '3 倍以上' : `${row.lev.toFixed(1)} 倍`}`),
      h('span', { className: `sub ${liq !== null && liq < 10 ? 'down' : ''}` }, `${other > 0 ? '主市場' : ''}離強平 ${read ? pct(liq) : '不明'}`)),
  ));
  if (open === address) li.append(h('div', { className: 'detail' },
    h('h3', {}, '24 小時內做了什麼'),
    h('p', {}, listedDay(row, 12)),
    h('p', { className: 'sub note' }, `算到 ${clock(Date.parse(live.list?.dataTime ?? ''))}，只看 12 檔追蹤的幣，進出後的淨變動；都用現在的價格算，單純漲跌不算變動。`),
    h('h3', {}, '他怎麼交易'),
    h('p', {}, row.lev === null ? '槓桿算不出來：這一小時讀不到他的倉位，或他的淨值太久沒讀到。' : `槓桿 ${row.lev >= 2.99 ? '3 倍以上' : `${row.lev.toFixed(1)} 倍`}・${row.turn === null ? '換手還沒有足夠的紀錄' : `最近 ${row.turnDays ?? ''} 天平均每天換手約淨值的 ${row.turn.toFixed(1)} 倍`}`),
    h('p', { className: 'sub note' }, '只算 12 檔追蹤的幣；槓桿超過 3 倍以 3 倍計，換手是成交造成的倉位變動。這是習慣，不是成績。'),
    ...(notes.length ? [h('h3', {}, '跟單前要知道'), ...notes.map((n) => h('p', {}, n.line))] : []),
    row.info ? null : h('p', { className: 'sub note' }, '這個帳戶的細節還沒讀到，所以沒有警示可以顯示，不代表沒有問題。'),
    row.info && unread(row.info) ? h('p', { className: 'sub note' }, `${unread(row.info)}沒檢查到的項目不會出現警示，不代表沒有問題。`) : null,
    row.infoAt ? h('p', { className: 'sub note' }, `方向與警示讀於 ${clock(Date.parse(row.infoAt))}。`) : null,
    h('h3', {}, other > 0 ? '目前倉位（只有主市場）' : '目前倉位'),
    other > 0 ? h('p', { className: 'sub note' }, `其他市場另有 ${money(other)} 的倉位${away && top ? `，他最大的一筆是${top.long ? '做多' : '做空'} ${top.coin} ${money(top.value)}` : ''}${row.infoAt ? `（${clock(Date.parse(row.infoAt))} 讀）` : ''}。上面的方向已經算進去；下面的即時倉位和離強平只含主市場。`) : null,
    ...(positions.length ? lines(positions) : [h('p', {}, read ? '空倉' : '倉位沒讀到，不代表空倉。')]),
    h('p', { className: 'sub' }, address)));
  return li;
}

/** A side read well before the list's data time carries its own time: it is not this hour's. @param {import('./live.js').Row} row */
function readLate(row) {
  const at = row.infoAt ? Date.parse(row.infoAt) : NaN, data = live.list ? Date.parse(live.list.dataTime) : NaN;
  return row.side.dir !== 'unknown' && data - at > 2 * 36e5 ? `（${clock(at)} 讀）` : '';
}
/**
 * The word for the side. When the biggest position on screen points the other way from the net, the word says the net is meant.
 * @param {import('./live.js').Row} row @param {{size:number}|undefined} main
 */
function labelOf(row, main) {
  const d = row.side.dir;
  return main && (d === 'long' || d === 'short') && (main.size > 0) !== (d === 'long') ? (d === 'long' ? '淨多' : '淨空') : row.side.label;
}

/**
 * The biggest position of an account further down the list, as list.json has it, and the largest one against its side, so that
 * 「偏多」 never hides a big short. Once the side is unknown his details are older than his holdings on record, so those are used. @param {import('./live.js').Row} r
 */
function topOf(r) {
  const known = !!r.info && r.side.dir !== 'unknown', top = known ? r.info?.top : null, held = Object.entries(r.coins ?? {}).sort((a, b) => Math.abs(b[1]) - Math.abs(a[1]))[0];
  const main = top ? { coin: top.coin, long: top.long, usd: top.value, entry: top.entry } : !known && held ? { coin: held[0], long: held[1] > 0, usd: Math.abs(held[1]), entry: null } : null;
  if (!main) return [known ? '沒有倉位' : r.coins ? '12 檔幣沒有倉位，其他的沒讀到' : '倉位沒讀到'];
  const back = against(r.coins, main.long), word = (/** @type {boolean} */ long) => side(/** @type {Position} */ ({ size: long ? 1 : -1 }));
  return [known ? '最大倉 ' : '12 檔幣最大倉 ', word(main.long), ` ${main.coin} ${money(main.usd)}${main.entry ? `（${entry(main.entry)}）` : ''}`, ...(back ? ['，也有', word(!main.long), ` ${back.coin} ${money(Math.abs(back.usd))}`] : [])];
}
/** How many of them are long and short each coin. @param {import('./live.js').Row[]} rows */
function tallyRow(rows) {
  const t = tally(rows), n = rows.length - t.unread;
  const cell = (/** @type {number} */ k, /** @type {number} */ usd, /** @type {string} */ cls) => h('td', { className: k ? cls : 'sub' }, k ? `${k} 人 ${money(usd)}` : '0');
  return h('li', { className: 'tally' }, h('p', {}, n ? `各幣多空（12 檔追蹤的幣，${n} 人讀得到${t.unread ? `、${t.unread} 人讀不到` : ''}；${money(DUST_USD)} 以下不算）` : '各幣多空：這次讀不到'),
    n ? h('table', {}, h('thead', {}, h('tr', {}, ...['幣', '做多', '做空'].map((x) => h('th', { scope: 'col' }, x)))),
      h('tbody', {}, ...t.coins.map((c) => h('tr', {}, h('th', { scope: 'row' }, c.coin), cell(c.long, c.longUsd, 'up'), cell(c.short, c.shortUsd, 'down'))))) : null);
}

/** Everything that differs once the page shows the list under test. @param {import('./live.js').Row[]} rows @param {import('./live.js').List} list */
function renderList(rows, list) {
  const sides = (/** @type {import('./live.js').Row[]} */ rs) => {
    const count = (/** @type {string} */ d) => rs.filter((r) => r.side.dir === d).length;
    return `${rs.length} 人：偏多 ${count('long')}・偏空 ${count('short')}・已對沖或空倉 ${count('flat')}${count('unknown') ? `・方向不明 ${count('unknown')}` : ''}`;
  };
  $('summary').textContent = `測試中的名單 ${sides(rows)}　${list.pool}/${list.total} 可評分`;
  $('board').replaceChildren(...rows.map(listRow));
  $('board-note').textContent = `測試中的名單，${clock(Date.parse(list.at))} 由固定規則選出；方向是所有市場的多空和現貨相抵後的淨方向，資料時間 ${clock(Date.parse(list.dataTime))}。名單內 6 人的方向每小時重讀；其餘的在倉位有變或滿一天時重讀，不是這一小時讀的會寫出時間。`;
  $('ranking-title').textContent = '測試中的名單（到第 30 名）';
  $('all').replaceChildren(h('li', {}, `合計 ${sides(list.rows)}`), tallyRow(list.rows), ...list.rows.map((r) => h('li', {},
    h('span', {}, `第 ${r.place} 名　${r.name}${r.held ? '（名單內）' : ''}`, h('span', { className: 'sub' }, ...topOf(r))), h('span', { className: 'sub' }, `${r.side.label}${readLate(r)}`))));
  $('pool-title').textContent = '我的觀察';
  $('list-date').textContent = '你自己加的帳戶放在這裡，只顯示主市場的倉位和 24 小時內的淨變動，不排名。';
  $('accounts').replaceChildren(...state.added.map((p) => {
    const ps = state.snapshots[p.address]?.positions, day = dayOf(state.days, p.address, Date.now());
    return h('li', {},
      h('span', {}, p.name, ps && !isCurrent(state, p.address, Date.now()) ? h('span', { className: 'sub down' }, '讀不到最新倉位，以下是舊的') : null, h('span', { className: 'sub' }, ...(!ps ? ['還沒讀到'] : ps.length ? book(ps) : ['空倉'])),
        h('span', { className: 'sub' }, day ? dayText(day.changes, { money, scope: '，主市場', cut: day.cut }) : '24 小時內的變動還沒讀到')),
      h('button', { type: 'button', ariaLabel: `移除 ${p.name}`, onclick: () => remove(p.address) }, '移除'));
  }));
  $('foot').textContent = '只讀公開倉位，看不到他們在其他交易所的單。名次來自前 14 天，排在前面可能只是運氣。不是投資建議。';
}

/** The same sentence as in index.html. */
const ABOUT = '這是大戶現在的部位，不是叫你買。目前沒有證據顯示這份名單能贏過隨機選人。';
/**
 * The cache can pair this script with the page of the release before it, which has no line about risk and fewer ids.
 * Give that page what this script needs, so it works whichever copy arrives.
 */
function adopt() {
  if (!document.getElementById('about')) $('summary').before(h('p', { id: 'about' }, ABOUT));
  if (document.getElementById('risk')) return;
  const risk = Object.assign(document.createElement('a'), { id: 'risk', className: 'risk', hidden: true });
  risk.setAttribute('href', './backtest/#sug');
  $('summary').before(risk);
  /** @param {string} id @param {Element|null|undefined} el */
  const name = (id, el) => { if (el && !document.getElementById(id)) el.id = id; };
  name('board-note', $('ranking').previousElementSibling);
  name('ranking-title', document.querySelector('#ranking > summary'));
  name('pool-title', document.querySelector('#pool > summary'));
  name('foot', document.querySelector('footer p'));
}

function render() {
  adopt();
  const focused = document.activeElement?.id;
  const rows = heldRows(live.list);
  const line = live.tried || live.alerts ? riskLine(live.alerts, Date.now(), clock) : null;
  $('risk').hidden = !line;
  $('risk').textContent = line ? line.text : '';
  $('risk').className = line ? `risk ${line.code}` : 'risk';
  const stale = state.updatedAt > 0 && Date.now() - state.updatedAt > 5 * EVERY;
  $('status').textContent = busy ? '更新中…'
    : state.updatedAt ? `${clock(state.updatedAt)} 讀到${stale ? '（過期）' : ''}・台灣時間` : '還沒有資料';
  /** @type {HTMLButtonElement} */ ($('refresh')).disabled = busy;

  const notices = [
    error && `${error}。${state.updatedAt ? '畫面是舊資料。' : ''}請檢查網路後按右上角重試。`,
    rows && live.list && listStale(live.list, Date.now()) && `資料不完整：名單是 ${clock(Date.parse(live.list.dataTime))} 的資料，${live.list.status === 'ok' ? '之後還沒能更新，' : '當時有太多帳戶讀不到，'}方向和警示可能已經不同。`,
    !rows && state.provisional && '有些帳戶還沒讀到，排名是暫定的。',
    !rows && state.scoredAt && Date.now() - state.scoredAt > DAY + 5 * EVERY && `分數是 ${clock(state.scoredAt)} 算的，還沒能更新。`,
    !rows && state.updatedAt && state.ranked.length < MIN_POOL && `只有 ${state.ranked.length} 個帳戶能排名，樣本太少，排名僅供參考。`,
  ].filter(Boolean);
  $('notice').hidden = notices.length === 0;
  $('notice').textContent = notices.join(' ');

  const events = state.events.slice(0, 20);
  $('events-section').hidden = events.length === 0;
  $('events').replaceChildren(...events.map((e) => h('li', {}, h('span', {}, `${nameOf(e.address)}　${e.text}`), h('span', { className: 'sub' }, clock(e.t)))));
  if (rows && live.list) {
    renderList(rows, live.list);
    if (focused?.startsWith('row-')) document.getElementById(focused)?.focus();
    return;
  }
  $('board-note').textContent = '回測用的是另一份名單，成績不代表上面這 6 人。';
  $('ranking-title').textContent = '完整排名';
  $('pool-title').textContent = '帳戶池';
  $('foot').textContent = '只讀公開倉位，看不到他們在其他交易所的單。分數來自最近約 30 天，排第一可能只是運氣。不是投資建議。';

  const board = state.watching ? [] : state.board;     // six kept from the list are not this page's own ranking
  const mains = board.flatMap((a) => state.snapshots[a]?.positions.slice(0, 1) ?? []);
  $('summary').textContent = state.updatedAt
    ? `前 ${board.length} 名：多 ${mains.filter((p) => p.size > 0).length}・空 ${mains.filter((p) => p.size < 0).length}　有效帳戶 ${state.ranked.length}/${state.pool.length}`
    : '';
  $('board').replaceChildren(...board.map(boardRow));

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
  if (busy) return;
  busy = true;
  render();
  // The line about risk and the list do not depend on the accounts kept on this phone: they are read even when there are none.
  live = await fetchLive(live);
  saveLive(live);
  const watch = heldRows(live.list)?.map((r) => r.a) ?? null;
  if (state.pool.length === 0 && !watch) { busy = false; render(); return; }
  render();     // the line about risk must not wait for the exchange, which is slowest exactly when it matters
  const started = state;
  // The pool may be edited while the request runs, here or in another tab.
  let edited = false;
  try {
    const next = await refresh(started, Date.now(), watch);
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
  if ((heldRows(live.list) ? state.added : state.pool).some((p) => p.address === address)) return;
  edit({
    added: [...state.added, { address, name: String(data.get('name')).trim() || address.slice(0, 6) }],
    removed: state.removed.filter((a) => a !== address),
  });
  form.reset();
};
document.addEventListener('visibilitychange', () => { if (!document.hidden) update(); });
window.addEventListener('storage', (e) => { if (e.key === KEY) { state = load(); render(); } if (e.key === LIVE_KEY) { live = { ...loadLive(), tried: live.tried }; render(); } });
setInterval(() => { if (!document.hidden) update(); }, EVERY);
if ('serviceWorker' in navigator) navigator.serviceWorker.register('./sw.js');

render();
update();
