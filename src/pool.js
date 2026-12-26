// The account list lives in pool.json, rebuilt weekly by scripts/update-pool.js.

export const POOL_URL = 'https://raw.githubusercontent.com/JasonYuYang/Whale-Radar/main/pool.json';

/** @typedef {{address:string, name:string}} Account */
/** @typedef {{updatedAt:string, accounts:Account[]}} PoolList */

/** The accounts from the video. Always kept, and the fallback before the first download. @type {Account[]} */
export const FIXED = [
  { address: '0x082e843a431aef031264dc232693dd710aedca88', name: 'HYPE頭號' },
  { address: '0x218a65e21eddeece7a9df38c6bbdd89f692b7da2', name: 'BTC空頭' },
  { address: '0x5d2822d7cf7f3aeefa3b92826645b5838b75caca', name: 'BTC抄底' },
  { address: '0xeeade075ad49c18774e0aee2443633389226ec4d', name: 'ETH新戶' },
  { address: '0xf17ee7727b73d356efcca6156f96e0be27de1332', name: 'BTC反手' },
  { address: '0x020ca66c30bec2c4fe3861a94e4db4a498a35872', name: '麻吉' },
];

/** @param {any} raw @returns {PoolList} */
export function parsePool(raw) {
  const accounts = raw?.accounts;
  const valid = typeof raw?.updatedAt === 'string' && Array.isArray(accounts) && accounts.length > 0 && accounts.length <= 60
    && accounts.every((a) => /^0x[0-9a-f]{40}$/.test(a?.address) && typeof a.name === 'string' && a.name.length <= 12);
  if (!valid) throw new Error('名單格式不符');
  return { updatedAt: raw.updatedAt, accounts: accounts.map(({ address, name }) => ({ address, name })) };
}
