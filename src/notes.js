// What a follower should know before copying an account, as words for the screen. Pure: no network, no numbers made here.
// The same rules as the widget (android-widget Notes.java), so the page and the widget say the same thing about the same account.

import { taipei } from './day.js';

/** @typedef {import('./insights.js').Insight} Insight */

export const CARRY_PCT = 10;      // open loss above this share of equity: he is holding a losing book
export const HEDGE_PCT = 50;      // top position offset by spot above this share: not a directional bet
export const NEUTRAL_SHARE = 0.1; // net below this share of everything held: no side worth naming
export const MIN_ADDS = 10;
export const LOSING_ADDS = 0.6;

/** @param {number} v */
const pct = (v) => `${v >= 10 ? Math.round(v) : v.toFixed(1)}%`;
/** @param {number} v */
const signed = (v) => `${v < 0 ? '−' : '+'}$${Math.abs(v) >= 1e6 ? `${(Math.abs(v) / 1e6).toFixed(1)}M` : `${Math.round(Math.abs(v) / 1e3)}K`}`;
/** @param {number} t */
const md = (t) => { const d = taipei(t); return `${d.getUTCMonth() + 1}/${d.getUTCDate()}`; };

/**
 * The side an account is on after its longs, shorts and spot are set against each other. One definition for every screen.
 * The side is the sign of the net and nothing else. It is called hedged only when the net is small beside everything held;
 * a biggest position that is offset by spot is a warning (see `warnings`), not a reason to hide a clear net side.
 * `label` says so when the biggest position points the other way.
 * @param {Pick<Insight, 'net'|'gross'|'top'|'unread'>|null} info
 * @returns {{dir:'long'|'short'|'flat'|'unknown', label:string}}
 */
export function sideOf(info) {
  if (!info) return { dir: 'unknown', label: '方向不明' };
  // Without the spot balances or the other markets the net side cannot be known: a hedged short would read as a plain short.
  if (info.unread?.some((u) => u === 'spot' || u === 'other')) return { dir: 'unknown', label: '方向不明' };
  if (info.gross < 1) return { dir: 'flat', label: '空倉' };
  if (Math.abs(info.net) < Math.max(1, info.gross * NEUTRAL_SHARE)) return { dir: 'flat', label: '已對沖' };
  const long = info.net > 0, differs = !!info.top && info.top.long !== long;
  return { dir: long ? 'long' : 'short', label: differs ? (long ? '淨多' : '淨空') : long ? '偏多' : '偏空' };
}

/**
 * Warnings, most important first. `tag` is the short word for a row, `line` the sentence for the detail.
 * @param {Insight|null} info @returns {{tag:string, line:string}[]}
 */
export function warnings(info) {
  /** @type {{tag:string, line:string}[]} */
  const out = [];
  if (!info) return out;
  const since = info.fillsCapped && info.fillsFrom !== null ? `${md(info.fillsFrom)} 起` : '近 30 天';
  if (info.sameAs) out.push({ tag: `同 #${info.sameAs}`, line: `持倉和 #${info.sameAs} 幾乎一樣，很可能是同一個操盤者。兩個都跟，等於同一筆單下兩次。` });
  const hedged = info.top?.hedgedPct ?? 0;
  if (info.top && hedged >= HEDGE_PCT) {
    out.push({ tag: `對沖 ${hedged}%`, line: `最大倉（${info.top.long ? '做多' : '做空'} ${info.top.coin}）有 ${hedged}% 被他帳上的現貨抵銷。這不是在賭方向，照著做你拿到的是另一筆交易。` });
  }
  if (info.upnlPct !== null && info.upnlPct <= -CARRY_PCT) {
    out.push({ tag: `浮虧 ${pct(-info.upnlPct)}`, line: `目前倉位的浮動虧損（被現貨抵銷的部分不算）是帳戶淨值的 ${pct(-info.upnlPct)}，他正在扛單。` });
  }
  if (info.liquidations) out.push({ tag: `強平 ${info.liquidations} 次`, line: `${since}被強制平倉 ${info.liquidations} 次。` });
  if (info.adds !== null && info.addsLosing !== null && info.adds >= MIN_ADDS && info.addsLosing >= info.adds * LOSING_ADDS) {
    out.push({ tag: '逆勢加倉', line: `${since}有 ${info.adds} 張加倉的單，其中 ${info.addsLosing} 張下在比均價更差的位置（攤平）。行情不回頭時這種做法虧得最快。` });
  }
  if (info.allTimePnl !== null && info.allTimePnl < 0) {
    out.push({ tag: '歷史總虧', line: `開戶以來的總損益是 ${signed(info.allTimePnl)}。最近的成績不代表長期。` });
  }
  return out;
}

const UNREAD = /** @type {Record<string, string>} */ ({ fills: '成交紀錄（強平、加倉、持倉時間沒有檢查）', spot: '現貨（對沖、浮虧沒有檢查）', other: '其他市場的倉位', orders: '掛單', equity: '淨值' });
/** What could not be read this time, in words; '' when everything was. Not being able to check is not the same as nothing found. @param {Insight|null} info */
export function unread(info) {
  const parts = (info?.unread ?? []).map((u) => UNREAD[u] ?? u);
  return parts.length ? `這次沒讀到：${parts.join('、')}。` : '';
}
