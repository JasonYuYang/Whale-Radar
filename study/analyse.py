import bisect, glob, json, math, os, random, time, urllib.request
import numpy as np
random.seed(7); rng = np.random.default_rng(7)
D = [json.load(open(f)) for f in sorted(glob.glob('shard-*.json'))]
rows = [r for d in D for r in d['rows'] if 'error' not in r]
end = min(d['end'] for d in D); start = max(d['start'] for d in D)
H0, H1 = start // 3600000 + 1, end // 3600000; T = H1 - H0
def post(b):
    for k in range(5):
        try: return json.load(urllib.request.urlopen(urllib.request.Request('https://api.hyperliquid.xyz/info', json.dumps(b).encode(), {'Content-Type': 'application/json'}), timeout=40))
        except Exception as e: err = e; time.sleep(10)
    raise err
meta, ctx = post({'type': 'metaAndAssetCtxs'})
vol = sorted(((float(c['dayNtlVlm']), u['name']) for u, c in zip(meta['universe'], ctx)), reverse=True)
coins = [n for _, n in vol[:12]]
O = {}
for c in coins:
    k = post({'type': 'candleSnapshot', 'req': {'coin': c, 'interval': '1h', 'startTime': H0 * 3600000, 'endTime': H1 * 3600000}}); time.sleep(1.5)
    o = np.full(T + 1, np.nan)
    for x in k:
        i = x['t'] // 3600000 - H0
        if 0 <= i <= T: o[i] = float(x['o'])
    for i in range(1, T + 1):
        if np.isnan(o[i]): o[i] = o[i - 1]
    O[c] = o
print('COINS', coins, 'accounts', len(rows), 'hours', T, 'days', T / 24)
# position at the END of hour i, nan when before the first available fill of a capped account
# an account that filled all 12 pages may have later fills we did not fetch: unknown after its last fetched hour
cutoff = [max((int(k) for h in r['hours'].values() for k in h), default=0) if r.get('pages', 0) >= 12 else None for r in rows]
q = lambda v: [round(float(x), 1) for x in np.quantile(v, [0, .25, .5, .75, 1])]
print('DATA', json.dumps({'hit_page_limit': sum(k is not None for k in cutoff), 'days_missing_at_end': q([H1 - k for k in cutoff if k is not None] or [0]) , 'fills': q([r['n'] for r in rows]), 'pages': q([r['pages'] for r in rows]),
  'history_starts_after_day_1': sum(r['from'] is not None and r['from'] > start + 86400000 for r in rows), 'of_which_over_9900_fills': sum(r['from'] is not None and r['from'] > start + 86400000 and r['n'] >= 9900 for r in rows)}).replace('days_missing', 'hours_missing'), flush=True)
P = {}
for c in coins:
    m = np.full((len(rows), T), np.nan)
    for j, r in enumerate(rows):
        h = {int(k): v for k, v in r['hours'].get(c, {}).items()}
        capped = r['from'] is not None and r['from'] > start + 86400000 and (r['n'] >= 9900 or bool(os.environ.get('STRICT')))   # STRICT: every late-starting history counts as cut off
        if not h:
            m[j] = r['pos'].get(c, 0.0)      # no fills in the known period: position never changed
            if capped: m[j, (H0 + np.arange(T)) * 3600000 < r['from']] = np.nan
            continue
        early = [k for k in h if k < H0]      # fills in the partial hour before H0
        cur = h[max(early)] if early else r['first'][c][1]
        z, e = r['pos'].get(c, 0.0), h[max(h)]; stale = abs(z - e) > .01 * max(abs(z), abs(e))   # history ends before the snapshot
        for i in range(T):
            t = H0 + i
            if t in h: cur = h[t]
            m[j, i] = np.nan if (capped and t * 3600000 < r['from']) or (stale and t > max(h)) else cur
    for j, k in enumerate(cutoff):
        if k is not None: m[j, max(k - H0, 0):] = np.nan
    P[c] = m
COST = 13.0; HZ = [4, 24, 72]
def fwd(c, i, h):  # enter at open of hour i+1
    o = O[c]
    return (o[i + 1 + h] / o[i + 1] - 1) * 1e4 if i + 1 + h <= T else np.nan
base = {(c, h): np.nanmean([fwd(c, i, h) for i in range(T)]) for c in coins for h in HZ}
def tq(df): z = 1.96; return z + (z**3 + z) / (4 * df) + (5 * z**5 + 16 * z**3 + 3 * z) / (96 * df**2) + (3 * z**7 + 19 * z**5 + 17 * z**3 - 15 * z) / (384 * df**3)   # 97.5% t quantile
def interval(day, a, h):
    # holds overlap across days: resample blocks of h // 24 + 2 whole days (circular), t quantile on the effective number of blocks with events
    L = h // 24 + 2; day = np.array(day) - H0 // 24; n = max((H1 - 1) // 24 - H0 // 24 + 1, L)
    S, N = np.bincount(day, a, n), np.bincount(day, minlength=n)
    st = (rng.integers(0, n, (2000, math.ceil(n / L)))[:, :, None] + np.arange(L)) % n; k = N[st].sum((1, 2)); ok = k > 0
    w = np.add.reduceat(N, np.arange(0, n, L)); eff = w.sum()**2 / (w**2).sum()
    if eff < 2: return None
    half = tq(eff - 1) * (S[st].sum((1, 2))[ok] / k[ok]).std() * math.sqrt(eff / (eff - 1)); return [round(np.mean(a) - half, 1), round(np.mean(a) + half, 1)]
def report(name, ev):
    out = {'signal': name, 'n': len(ev), 'days': len({(H0 + i) // 24 for _, i, _ in ev})}
    for h in HZ:
        x = [(((H0 + i) // 24), d * (fwd(c, i, h) - base[c, h]), d * fwd(c, i, h)) for c, i, d in ev]
        x = [y for y in x if not math.isnan(y[1])]
        if len(x) < 10: out[f'{h}h'] = None; continue
        a = np.array([y[1] for y in x])
        out[f'{h}h'] = {'excess_bp': round(a.mean(), 1), 'ci': interval([y[0] for y in x], a, h), 'net_bp': round(a.mean() - COST, 1), 'hit': round((a > 0).mean() * 100), 'raw_bp': round(np.mean([y[2] for y in x]), 1), 'raw_ci': interval([y[0] for y in x], np.array([y[2] for y in x]), h), 'n': len(x)}
    print('RESULT', json.dumps(out), flush=True); return out
opens, adds, cuts, flow = [], [], [], {c: [] for c in coins}
for c in coins:
    m, o = P[c], O[c]
    for i in range(1, T):
        a, b = m[:, i - 1], m[:, i]
        ch = np.where(~np.isnan(a) & ~np.isnan(b) & (a != b))[0]
        for j in ch:
            x, y, px = a[j], b[j], o[i]
            if y != 0 and (x == 0 or x * y < 0):
                if abs(y) * px >= 1e6: opens.append((c, i, int(np.sign(y))))
            elif x != 0 and abs(y) > abs(x):
                if abs(y - x) * px >= 1e6 and abs(y) >= 1.2 * abs(x): adds.append((c, i, int(np.sign(y))))
            elif abs(x - y) * px >= 1e6 and abs(y) <= .5 * abs(x): cuts.append((c, i, int(np.sign(y - x))))
            if abs(y - x) * px >= 2.5e5 and (abs(y) > abs(x) or x * y < 0): flow[c].append((i, int(j), int(np.sign(y - x))))
report('1 單一巨鯨開倉/反手 >=1M', opens); report('2 單一巨鯨加倉', adds); report('3 單一巨鯨減倉', cuts)
herd = []
for c in coins:
    last = -99
    for i in range(24, T):
        w = {}
        if i - last < 24: continue
        for (k, j, d) in flow[c][bisect.bisect(flow[c], (i - 23,)):bisect.bisect(flow[c], (i + 1,))]: w[j] = d
        if max(sum(d > 0 for d in w.values()), sum(d < 0 for d in w.values())) >= 5:   # PLAN: at least 5 on the SAME side
            s = sum(w.values()) / len(w)
            if abs(s) >= .6 : herd.append((c, i, int(np.sign(s)))); last = i   # 80% same side
report('4 集體同向 >=5 戶、80%', herd)
crowd = []
for c in coins:
    net = np.nansum(np.sign(P[c]), 0) / np.maximum(1, np.sum((P[c] != 0) & ~np.isnan(P[c]), 0)); last = -99
    for i in range(24 * 14, T):
        past = net[:i]
        if i - last < 24: continue
        if net[i] >= np.quantile(past, .9) and net[i] > np.median(past): crowd.append((c, i, 1)); last = i
        elif net[i] <= np.quantile(past, .1) and net[i] < np.median(past): crowd.append((c, i, -1)); last = i
report('5 擁擠：跟群眾方向', crowd)
panic, panicw = [], []
for c in coins:
    o, m = O[c], P[c]; last = -99
    for i in range(24, T):
        if i - last < 24: continue
        if o[i + 1] / o[i] - 1 <= -.03 or o[i + 1] / o[i - 23] - 1 <= -.08:
            panic.append((c, i, 1)); last = i
            if np.nansum(m[:, i] - m[:, i - 1]) > 0: panicw.append((c, i, 1))
report('6 恐慌抄底', panic); report('7 恐慌且巨鯨淨買', panicw)
# pre-warning test from the alert rules: is a fall of 5% or more within 24 hours likelier than usual for that coin?
def fall(c, i):
    o = O[c]; return float(o[i + 1:i + 26].min() / o[i + 1] - 1 <= -.05) if i + 25 <= T else np.nan
fb = {c: np.nanmean([fall(c, i) for i in range(24, T)]) for c in coins}
def risk(name, ev):
    x = [((H0 + i) // 24, fall(c, i), fb[c]) for c, i in ev]; x = [y for y in x if y[1] == y[1]]
    if len(x) < 10: print('RISK', name, 'only', len(x), 'events'); return
    d = np.array([y[1] - y[2] for y in x]); ci = interval([y[0] for y in x], d * 100, 24)
    print('RISK', json.dumps({'when': name, 'n': len(x), 'fall_pct': round(np.mean([y[1] for y in x]) * 100, 1), 'usual_pct': round(np.mean([y[2] for y in x]) * 100, 1), 'diff_points_ci': ci}, ensure_ascii=False))
risk('單一巨鯨大減多單', [(c, i) for c, i, d in cuts if d < 0]); risk('單一巨鯨開空', [(c, i) for c, i, d in opens if d < 0])
risk('集體做空', [(c, i) for c, i, d in herd if d < 0]); risk('集體做多', [(c, i) for c, i, d in herd if d > 0])
risk('巨鯨極度偏多', [(c, i) for c, i, d in crowd if d > 0]); risk('巨鯨極度偏空', [(c, i) for c, i, d in crowd if d < 0]); risk('急跌後', [(c, i) for c, i, d in panic])
print('BASE24', {c: round(base[c, 24], 1) for c in coins}, 'RET60', {c: round((O[c][-1] / O[c][0] - 1) * 100, 1) for c in coins})
# persistence, first half against second half of the last 30 days
def daily(r):
    if not r['pnl']: return []
    p = [(a[0], float(a[1]), float(b[1])) for a, b in zip(r['pnl'], r['eq'])]; out = []; hi = p[-1][0]
    at = lambda t: min(p, key=lambda x: abs(x[0] - t))
    while hi - 864e5 >= p[0][0] - 468e5:
        a, b = at(hi - 864e5), at(hi)
        out.insert(0, (b[1] - a[1], a[2]) if a != b and abs(a[0] - hi + 864e5) <= 468e5 and abs(b[0] - hi) <= 468e5 and a[2] >= 1e4 else None); hi -= 864e5
    return out
A, Z = [], []
for r in rows:
    d = daily(r)
    if len(d) < 28: continue
    x, y = [v for v in d[-30:-15] if v], [v for v in d[-15:] if v]
    if len(x) < 12 or len(y) < 12: continue
    sh = lambda z: np.mean([v[0] for v in z]) / (np.std([v[0] for v in z], ddof=1) + 1e-9)
    A.append((sh(x), sh(y), sum(v[0] for v in y) / np.median([v[1] for v in y]) * 100, sum(v[0] for v in y) > 0)); Z.append([v[0] if v else np.nan for v in [None] * (30 - len(d[-30:])) + d[-30:]])
if len(A) < 10: print('PERSIST', json.dumps({'n': len(A)})); raise SystemExit
A = np.array(A, float); Z = np.array(Z); rk = lambda v: np.argsort(np.argsort(v))
rho = np.corrcoef(rk(A[:, 0]), rk(A[:, 1]))[0, 1]; bs = []
for _ in range(2000):
    # accounts share the same market days, so resample accounts and days together
    k = rng.integers(0, len(A), len(A)); q = [Z[np.ix_(k, rng.integers(0, 15, 15) + s)] for s in (0, 15)]
    x, y = [np.nanmean(z, 1) / (np.nanstd(z, 1, ddof=1) + 1e-9) for z in q]; bs.append(np.corrcoef(rk(x), rk(y))[0, 1])
half = 2.145 * np.std(bs)   # t quantile, 14 degrees of freedom (15 days per half)
top = A[A[:, 0] >= np.quantile(A[:, 0], .8)]; bot = A[A[:, 0] <= np.quantile(A[:, 0], .2)]
print('PERSIST', json.dumps({'n': len(A), 'rho': round(rho, 3), 'ci': [round(max(-1, rho - half), 3), round(min(1, rho + half), 3)],
  'top20_next_ret_median_pct': round(float(np.median(top[:, 2])), 2), 'all_median_pct': round(float(np.median(A[:, 2])), 2), 'bottom20_median_pct': round(float(np.median(bot[:, 2])), 2),
  'top20_profitable_pct': round(top[:, 3].mean() * 100), 'all_profitable_pct': round(A[:, 3].mean() * 100), 'bottom20_profitable_pct': round(bot[:, 3].mean() * 100)}))
