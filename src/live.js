// The hourly files written by scripts/update-live.js: the list under test and the one line about risk.
// The homepage reads them here. It makes no judgement of its own: the words come from the files.

export const LIVE_URL = 'https://raw.githubusercontent.com/JasonYuYang/Whale-Radar/live-data/';
export const LIVE_KEY = 'whale-radar-live-v1';
export const INCOMPLETE = '資料不完整，無法判斷風險';

/** @typedef {import('./insights.js').Insight} Insight */
/**
 * @typedef {{a:string, name:string, place:number, held:boolean, lev:number|null, turn:number|null, turnDays:number|null,
 *   side:{dir:string, label:string}, info:Insight|null, infoAt:string|null}} Row
 * @typedef {{v:number, ready:boolean, at:string, dataTime:string, pool:number, total:number, status:string, rows:Row[]}} List
 * @typedef {{status:string, goodUntil:string, dataTime:string, line:{code:string, text:string, coins?:string[]}}} Alerts
 * @typedef {{list:List|null, alerts:Alerts|null, tried:boolean}} Live
 */

/** @param {any} x @returns {List|null} */
export function parseList(x) {
  const num = (/** @type {unknown} */ v) => v === null || (typeof v === 'number' && Number.isFinite(v));
  const ok = x && x.v === 2 && Array.isArray(x.rows) && typeof x.pool === 'number' && typeof x.total === 'number'
    && Number.isFinite(Date.parse(x.at)) && Number.isFinite(Date.parse(x.dataTime))
    && x.rows.every((/** @type {any} */ r) => /^0x[0-9a-f]{40}$/.test(r?.a) && typeof r.name === 'string' && Number.isInteger(r.place) && typeof r.held === 'boolean'
      && typeof r.side?.label === 'string' && typeof r.side.dir === 'string' && num(r.lev) && num(r.turn) && (r.info === null || typeof r.info === 'object'));
  return ok ? x : null;
}
/** @param {any} x @returns {Alerts|null} */
export function parseAlerts(x) {
  return x && typeof x.status === 'string' && typeof x.line?.text === 'string' && Number.isFinite(Date.parse(x.goodUntil)) ? x : null;
}

/** @returns {Live} */
export function loadLive() {
  try {
    const s = JSON.parse(localStorage.getItem(LIVE_KEY) ?? 'null');
    return { list: parseList(s?.list), alerts: parseAlerts(s?.alerts), tried: false };
  } catch { return { list: null, alerts: null, tried: false }; }
}
/** @param {Live} live */
export function saveLive(live) {
  try { localStorage.setItem(LIVE_KEY, JSON.stringify({ list: live.list, alerts: live.alerts })); } catch { /* private mode */ }
}

/** A file that cannot be read keeps the one already here; its own time then says how old it is. @param {Live} live @returns {Promise<Live>} */
export async function fetchLive(live) {
  /** @param {string} name */
  const get = async (name) => {
    try {
      const res = await fetch(LIVE_URL + name, { cache: 'no-cache', signal: AbortSignal.timeout(10_000) });
      return res.ok ? await res.json() : null;
    } catch { return null; }
  };
  const [list, alerts] = await Promise.all([get('list.json'), get('alerts.json')]);
  return { list: parseList(list) ?? live.list, alerts: parseAlerts(alerts) ?? live.alerts, tried: true };
}

/**
 * The one line for the top of the page. Incomplete data comes first: an old "nothing new" must never look current.
 * @param {Alerts|null} alerts @param {number} now @returns {{code:string, text:string}}
 */
export function riskLine(alerts, now) {
  if (!alerts || alerts.status !== 'ok' || now > Date.parse(alerts.goodUntil)) return { code: 'incomplete', text: INCOMPLETE };
  return { code: alerts.line.code, text: alerts.line.text };
}

/** The six on the list, in the rule's order, once the screens have switched to it. @param {List|null} list @returns {Row[]|null} */
export const heldRows = (list) => (list && list.ready ? list.rows.filter((r) => r.held) : null);
