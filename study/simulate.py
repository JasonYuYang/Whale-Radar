import json, time
import numpy as np
src = open('study/analyse.py').read().split("COST = 13.0")[0]
exec(src)
F = {}
for c in coins:   # hourly funding paid by longs
    f = np.zeros(T + 1); t = H0 * 3600000
    for _ in range(8):
        k = post({'type': 'fundingHistory', 'coin': c, 'startTime': t, 'endTime': H1 * 3600000}); time.sleep(1.2)
        for x in k:
            i = x['time'] // 3600000 - H0
            if 0 <= i <= T: f[i] = float(x['fundingRate'])
        if len(k) < 490: break
        t = k[-1]['time'] + 1
    F[c] = f
N, K = len(rows), len(coins)
R = np.stack([np.append(O[c][1:] / O[c][:-1] - 1, 0) for c in coins], 1)      # return over hour i (open i -> open i+1)
R = np.nan_to_num(R)                                                          # no return before a coin is listed
Fm = np.stack([np.append(F[c][1:], 0) for c in coins], 1)                     # stamped at the END of hour i, paid by whoever held during hour i
raw = np.stack([P[c] for c in coins], 2); known = ~np.isnan(raw).any(2)       # accounts x hours x coins, end of hour i
px = np.stack([O[c][1:] for c in coins], 1)                                   # price at end of hour i
val = np.nan_to_num(raw) * px[None]
eq = np.zeros((N, T))
for j, r in enumerate(rows):
    ts = np.array([e[0] / 3600000 - H0 for e in r.get('eq_old', []) + r['eq']]); v = np.array([float(e[1]) for e in r.get('eq_old', []) + r['eq']])
    ok = v > 1e4
    k = np.searchsorted(ts[ok], np.arange(1, T + 1), 'right') - 1      # last value published by the end of hour i, never a later one
    eq[j] = np.where(k >= 0, v[ok][k], np.nan) if ok.any() else np.nan
known &= ~np.isnan(eq)
W = val / eq[:, :, None]; W[~known] = 0; W = np.nan_to_num(W)
lev = np.abs(W).sum(2, keepdims=True); W = W * np.minimum(1, 3 / np.maximum(lev, 1e-9))   # cap 3x
# account return in hour i+1 when holding its end-of-hour-i weights, used only for scoring
ar = np.zeros((N, T)); ar[:, 1:] = (W[:, :-1] * R[None, 1:T]).sum(2)
S0 = 14 * 24; DAYS = range(S0, T - 1, 24)
active = lambda i: known[:, i - S0:i].all(1) & (np.abs(W[:, i - S0:i]).sum(2) > .1).mean(1).__gt__(.25)
def score(i):
    d = ar[:, i - S0:i].reshape(N, 14, 24).sum(2); s = d.mean(1) / (d.std(1, ddof=1) + 1e-9); s[~active(i)] = -np.inf; return s
SC = {i: score(i) for i in DAYS}
MK = np.mean([O[c] / O[c][S0] for c in coins if np.isfinite(O[c][S0])], 0)      # equal-weight market
def run(pick, sign=1, label='', detail=True):
    """pick(i, held) -> account indices, called once a day at hour i. Orders fill one hour later."""
    e = 1.0; w = np.zeros(K); held = []; curve = []; turn = cost = fund = 0; swaps = 0
    pending = np.zeros(K)
    for i in range(S0, T - 1):
        if (i - S0) % 24 == 0:
            new = list(pick(i, held)); swaps += len(set(new) - set(held)); held = new
        # signal seen at the end of hour i-1, filled at the open of hour i+1 -> use weights from i-1... one full hour of delay
        target = sign * W[held, i - 1].mean(0) if held else np.zeros(K)
        tr = np.where(np.abs(pending - w) > .01, pending - w, 0)      # orders decided an hour ago fill now, at open i
        c = np.abs(tr).sum() * 6.5e-4 / 1; c = np.abs(tr).sum() * .00065
        w = w + tr; turn += np.abs(tr).sum(); cost += c * e
        g = (w * R[i]).sum(); f = (w * (1 + R[i]) * Fm[i]).sum(); fund += f * e
        ne = e * (1 + g - f - c); w = w * (1 + R[i]) * e / ne if ne > 0 else w * 0; e = max(ne, 0)
        pending = target; curve.append(e)
    curve = np.array(curve); d = curve[23::24]; dr = np.diff(np.log(np.maximum(np.append([1.0], d), 1e-9)))
    dd = (curve / np.maximum.accumulate(np.maximum(curve, 1)) - 1).min()
    mk = np.array([MK[S0 + 24 * (k + 1)] / MK[S0 + 24 * k] - 1 for k in range(len(d))]); r1 = np.exp(dr) - 1; beta = np.cov(r1, mk)[0, 1] / mk.var(ddof=1)
    o = {'s': label, 'ret': round((e - 1) * 100, 1), 'mdd': round(dd * 100, 1), 'sharpe': round(dr.mean() / (dr.std(ddof=1) + 1e-9) * 365 ** .5, 2), 'turnover_x': round(turn, 1), 'cost_pct': round(cost * 100, 1), 'funding_pct': round(fund * 100, 1), 'swaps': swaps, 'beta': round(float(beta), 2), 'ret_ex_market_pct': round(float((r1 - beta * mk).sum() * 100), 1), 'curve': [round(x, 4) for x in d]}
    if detail: print('SIM', json.dumps(o, ensure_ascii=False), flush=True)
    return o
def top(n, keep, every=1):
    def f(i, held):
        if held and ((i - S0) // 24) % every: return held
        order = [int(j) for j in np.argsort(-SC[i]) if np.isfinite(SC[i][j])]
        stay = [j for j in held if j in order[:keep]]
        return stay + [j for j in order if j not in stay][:n - len(stay)]
    return f
six = ['0x082e843a431aef031264dc232693dd710aedca88','0x218a65e21eddeece7a9df38c6bbdd89f692b7da2','0x5d2822d7cf7f3aeefa3b92826645b5838b75caca','0xeeade075ad49c18774e0aee2443633389226ec4d','0xf17ee7727b73d356efcca6156f96e0be27de1332','0x020ca66c30bec2c4fe3861a94e4db4a498a35872']
idx = {r['a']: j for j, r in enumerate(rows)}; vid = [idx[a] for a in six if a in idx]
elig = [int(j) for j in np.where(active(S0))[0]]
if len(elig) < 6: raise SystemExit(f'only {len(elig)} accounts have 14 days of known positions and equity: re-run collect.py (needs eq_old)')
print('SETUP', json.dumps({'accounts': N, 'fully_known': int(known.all(1).sum()), 'eligible_at_start': len(elig), 'eligible_at_end': int(np.isfinite(SC[max(SC)]).sum()), 'video_accounts_found': len(vid), 'test_days': (T - 1 - S0) / 24, 'coins': coins}))
A = run(top(6, 10), label='A 前6名每日輪動'); A7 = run(top(6, 10, 7), label='A7 每週輪動'); A20 = run(top(20, 30), label='A20 前20名')
B = run(lambda i, h: vid, label='B 影片帳戶'); C = run(lambda i, h: elig, label='C 全部平均'); Fd = run(top(6, 10), -1, 'F 反著做A')
tot = ar[:, S0:].sum(1); tot[[j for j in range(N) if j not in elig]] = -9; run(lambda i, h: [int(j) for j in np.argsort(-tot)[:6]], label='H 事後諸葛前6')
rs = []
for _ in range(300):
    p = [int(x) for x in rng.choice(elig, 6, replace=False)]; rs.append(run(lambda i, h: p, detail=False))
q = np.array([r['ret'] for r in rs]); m = np.array([r['mdd'] for r in rs])
print('RANDOM', json.dumps({'ret_pct': {str(k): round(float(np.percentile(q, k)), 1) for k in (5, 25, 50, 75, 95)}, 'mdd_median': round(float(np.median(m)), 1), 'share_beaten_by_A': round(float((q < A['ret']).mean() * 100)), 'share_beaten_by_A7': round(float((q < A7['ret']).mean() * 100)), 'share_profitable': round(float((q > 0).mean() * 100))}))
for name, cs in [('BTC', ['BTC']), ('12檔平均', coins)]:
    x = np.mean([np.nan_to_num(O[c][S0:T] / O[c][S0:T][np.isfinite(O[c][S0:T])][0], nan=1) for c in cs], 0); print('HOLD', name, round((x[-1] - 1) * 100, 1), 'mdd', round((x / np.maximum.accumulate(x) - 1).min() * 100, 1), json.dumps([round(v, 4) for v in x[24::24]]))
