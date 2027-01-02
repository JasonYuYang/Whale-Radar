// The hourly files written by scripts/update-live.js: the list under test and the one line about risk.
// The homepage reads them here. It makes no judgement of its own: the words come from the files.

export const LIVE_URL = 'https://raw.githubusercontent.com/JasonYuYang/Whale-Radar/live-data/';
export const LIVE_KEY = 'whale-radar-live-v1';
export const INCOMPLETE = '資料不完整，無法判斷風險';
export const STALE_HOURS = 3;     // the same limit as backtest/rule.json (health.staleHours); a test holds them together

/** @typedef {import('./insights.js').Insight} Insight */
/**
 * @typedef {{a:string, name:string, place:number, held:boolean, lev:number|null, turn:number|null, turnDays:number|null,
 *   side:{dir:string, label:string}, info:Insight|null, infoAt:string|null,
 *   coins?:Record<string, number>|null, changes?:import('./day.js').Change[]|null}} Row
 * @typedef {{v:number, ready:boolean, at:string, dataTime:string, pool:number, total:number, status:string, changeUsd?:number, rows:Row[]}} List
 * @typedef {{status:string, goodUntil:string, dataTime:string, line:{code:string, text:string, coins?:string[]},
 *   lastRisk?:{at:string, coins:string[]}|null}} Alerts
 * @typedef {{list:List|null, alerts:Alerts|null, tried:boolean}} Live
 */

/** The two fields a file from before this release does not have. @param {any} r */
const bookOk = (r) => (r.coins == null || (typeof r.coins === 'object' && Object.values(r.coins).every(Number.isFinite)))
  && (r.changes == null || (Array.isArray(r.changes) && r.changes.every((/** @type {any} */ c) => typeof c?.coin === 'string' && Number.isFinite(c.was) && Number.isFinite(c.now))));
/** @param {any} x @returns {List|null} */
export function parseList(x) {
  const num = (/** @type {unknown} */ v) => v === null || (typeof v === 'number' && Number.isFinite(v));
  const ok = !!x && x.v === 2 && Array.isArray(x.rows) && typeof x.pool === 'number' && typeof x.total === 'number'
    && Number.isFinite(Date.parse(x.at)) && Number.isFinite(Date.parse(x.dataTime))
    && x.rows.every((/** @type {any} */ r) => /^0x[0-9a-f]{40}$/.test(r?.a) && typeof r.name === 'string' && Number.isInteger(r.place) && typeof r.held === 'boolean'
      && r.place >= 1 && typeof r.side?.label === 'string' && typeof r.side.dir === 'string' && num(r.lev) && !(r.lev < 0) && num(r.turn) && !(r.turn < 0)
      && bookOk(r) && (r.infoAt == null || Number.isFinite(Date.parse(r.infoAt)))
      && (r.info === null || (typeof r.info === 'object' && (r.info.unread === undefined || Array.isArray(r.info.unread)))))
    && (x.changeUsd === undefined || Number.isFinite(x.changeUsd)) && typeof x.ready === 'boolean' && x.rows.filter((/** @type {any} */ r) => r.held).length <= 6;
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

/**
 * With no network the files already here are kept; their own times then say how old they are.
 * When the server did answer and alerts.json is missing or not what the page expects, there is no line about risk to trust:
 * an older "nothing new" must not stand in for it. A list that cannot be read keeps the last good one, which says its own age.
 * @param {Live} live @returns {Promise<Live>}
 */
export async function fetchLive(live) {
  /** @param {string} name */
  const get = async (name) => {
    try {
      const res = await fetch(LIVE_URL + name, { cache: 'no-cache', signal: AbortSignal.timeout(10_000) });
      return { answered: true, body: res.ok ? await res.json().catch(() => null) : null };
    } catch { return { answered: false, body: null }; }
  };
  const [list, alerts] = await Promise.all([get('list.json'), get('alerts.json')]);
  return { list: parseList(list.body) ?? live.list, alerts: alerts.answered ? parseAlerts(alerts.body) : live.alerts, tried: true };
}

/**
 * The one line for the top of the page. Incomplete data comes first: an old "nothing new" must never look current.
 * When the last complete data carried a warning, that warning stays visible with its time: losing the data does not end a fall.
 * @param {Alerts|null} alerts @param {number} now @param {(t:number)=>string} [clock] @returns {{code:string, text:string}}
 */
export function riskLine(alerts, now, clock = (t) => new Date(t).toISOString().slice(5, 16).replace('T', ' ')) {
  if (!alerts) return { code: 'incomplete', text: INCOMPLETE };
  const { line, dataTime } = alerts, at = Date.parse(dataTime);
  if (alerts.status === 'ok' && now <= Date.parse(alerts.goodUntil)) return { code: line.code, text: Number.isFinite(at) ? `${line.text}（資料 ${clock(at)}）` : line.text };
  const was = line.code === 'risk' && Array.isArray(line.coins) ? { at: dataTime, coins: line.coins } : alerts.lastRisk, t = was ? Date.parse(was.at) : NaN;
  if (!was || !Array.isArray(was.coins) || !was.coins.length || !Number.isFinite(t)) return { code: 'incomplete', text: INCOMPLETE };
  return { code: 'incomplete', text: `${INCOMPLETE}。最後一次警示（${clock(t)}）：急跌 ${was.coins.slice(0, 2).join('、')}${was.coins.length > 2 ? ` 等 ${was.coins.length} 檔` : ''}` };
}
/** Is the list too old, or marked incomplete, to be read as current? @param {List} list @param {number} now */
export const listStale = (list, now) => list.status !== 'ok' || now - Date.parse(list.dataTime) > STALE_HOURS * 36e5;

/** The six on the list, in the rule's order, once the screens have switched to it. @param {List|null} list @returns {Row[]|null} */
export const heldRows = (list) => (list && list.ready ? list.rows.filter((r) => r.held) : null);
