// Hyperliquid public read-only API. Limit: 1200 weight per minute per IP.

const URL_INFO = 'https://api.hyperliquid.xyz/info';
const BUDGET = 1100;
const LIGHT = new Set(['clearinghouseState', 'spotClearinghouseState', 'perpDexs']);

/** @type {{t:number, weight:number}[]} */
let spent = [];

/** @param {number} weight */
async function reserve(weight) {
  for (;;) {
    const now = Date.now();
    spent = spent.filter((s) => now - s.t < 60_000);
    if (spent.reduce((sum, s) => sum + s.weight, 0) + weight <= BUDGET) {
      spent.push({ t: now, weight });
      return;
    }
    await new Promise((r) => setTimeout(r, spent[0].t + 60_000 - now + 50));
  }
}

/** @param {{type:string, user:string, startTime?:number, dex?:string, aggregateByTime?:boolean}} body @returns {Promise<any>} */
export function info(body) {
  return post(body, LIGHT.has(body.type) ? 2 : 20);
}

/** Any info request. Lists cost one more unit per `per` items returned; that is booked afterwards so the next calls wait if needed. @param {Record<string, unknown>} body @param {number} weight @param {number} per @returns {Promise<any>} */
export async function post(body, weight = 20, per = body.type === 'userFillsByTime' ? 20 : 0) {
  await reserve(weight);
  const res = await fetch(URL_INFO, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify(body),
    signal: AbortSignal.timeout(15_000),
  });
  if (!res.ok) throw new Error(`HTTP ${res.status}`);
  const data = await res.json();
  if (per && Array.isArray(data)) spent.push({ t: Date.now(), weight: Math.ceil(data.length / per) });
  return data;
}

/** Run jobs a few at a time and keep each outcome. @template T,R @param {T[]} items @param {(x:T)=>Promise<R>} fn @returns {Promise<PromiseSettledResult<R>[]>} */
export async function settle(items, fn) {
  /** @type {PromiseSettledResult<R>[]} */
  const out = new Array(items.length);
  let next = 0;
  await Promise.all(Array.from({ length: 5 }, async () => {
    while (next < items.length) {
      const i = next++;
      [out[i]] = await Promise.allSettled([fn(items[i])]);
    }
  }));
  return out;
}
