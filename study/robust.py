"""Try to break strategy A. Chosen AFTER seeing its result, so these checks can only weaken the claim."""
import io, contextlib
buf = io.StringIO()
with contextlib.redirect_stdout(buf): exec(open('study/simulate.py').read().split("A = run(top(6, 10)")[0])
cache = {}
def scores(i, look, W_):
    key = (i, look, id(W_))
    if key not in cache:
        a = np.zeros((N, look * 24)); a[:] = (W_[:, i - look * 24 - 1:i - 1] * R[None, i - look * 24:i]).sum(2)
        d = a.reshape(N, look, 24).sum(2); s = d.mean(1) / (d.std(1, ddof=1) + 1e-9)
        ok = known[:, i - look * 24:i].all(1) & ((np.abs(W_[:, i - look * 24:i]).sum(2) > .1).mean(1) > .25)
        cache[key] = np.where(ok, s, -np.inf)
    return cache[key]
def go(n=6, keep=10, look=14, delay=1, off=0, cm=1.0, W_=None, rand=None, every=1, start=None, ban=()):
    W_ = W if W_ is None else W_; s0 = (start or 14 * 24) + off + 1; e = 1.0; w = np.zeros(K); held = []; rets = []; who = {}
    q = []
    for i in range(s0, T - 1):
        if (i - s0) % (24 * every) == 0:
            s = scores(i, look, W_).copy()
            if ban: s[list(ban)] = -np.inf
            order = [int(j) for j in np.argsort(-s) if np.isfinite(s[j])]
            if rand is not None: rand.shuffle(order)
            stay = [j for j in held if j in (order if rand is not None else order[:keep])]
            if rand is not None: stay = stay[:n - 1]        # about one swap a day, like A
            held = (stay + [j for j in order if j not in stay])[:n]
        q.append(W_[held, i - 1].mean(0) if held else np.zeros(K))
        tgt = q[-1 - delay] if len(q) > delay else np.zeros(K)
        tr = np.where(np.abs(tgt - w) > .01, tgt - w, 0); c = np.abs(tr).sum() * .00065 * cm; w = w + tr
        for j in held: who[j] = who.get(j, 0) + float((W_[j, i - 1] * R[i]).sum()) / n
        x = (w * R[i]).sum() - (w * (1 + R[i]) * Fm[i]).sum() - c; e2 = e * (1 + x); w = w * (1 + R[i]) / (1 + x); rets.append(x); e = e2
    return np.array(rets), who
tot = lambda r: (np.prod(1 + r) - 1) * 100
pr = lambda k, v: print('ROB', json.dumps({k: v}, ensure_ascii=False), flush=True)
rd = lambda v: [round(float(x), 1) for x in v]
base_r, who = go(); pr('A', round(tot(base_r), 1)); D10 = 240; half = len(base_r) // 2
pr('first10d / rest', rd([tot(base_r[:D10]), tot(base_r[D10:])])); pr('first half / second half', rd([tot(base_r[:half]), tot(base_r[half:])]))
RR = [go(rand=np.random.default_rng(1000 + k))[0] for k in range(300)]
f = lambda sl: np.array([tot(r[sl]) for r in RR]); full = slice(None)
for name, sl in [('all', full), ('first10d', slice(0, D10)), ('after10d', slice(D10, None)), ('half1', slice(0, half)), ('half2', slice(half, None))]:
    v = f(sl); pr('rotating random ' + name, {'median': round(float(np.median(v)), 1), 'p95': round(float(np.percentile(v, 95)), 1), 'A': round(tot(base_r[sl]), 1), 'A_percentile': round(float((v < tot(base_r[sl])).mean() * 100))})
offs = [tot(go(off=o)[0]) for o in range(24)]; pr('24 start hours: min/median/max', rd([min(offs), np.median(offs), max(offs)])); pr('start hours all', rd(offs))
sd = {f'day+{d}': round(tot(go(off=24 * d)[0]), 1) for d in (0, 3, 6, 9, 12, 15, 20, 25)}; pr('later start day', sd)
pr('lookback days', {l: round(tot(go(look=l, start=21 * 24)[0]), 1) for l in (7, 10, 14, 21)})
pr('number held', {n: round(tot(go(n=n, keep=round(n * 1.67))[0]), 1) for n in (3, 6, 10, 15, 20, 30)})
pr('delay hours', {d: round(tot(go(delay=d)[0]), 1) for d in (1, 2, 4, 8, 12, 24)})
pr('cost multiple', {m: round(tot(go(cm=m)[0]), 1) for m in (0, 1, 2, 3)})
pr('hold days between ranking', {m: round(tot(go(every=m)[0]), 1) for m in (1, 2, 3, 5, 7, 14)})
best = sorted(who, key=lambda j: -who[j])
pr('top contributors pct', [[rows[j]['a'][:8], round(who[j] * 100, 1)] for j in best[:6]]); pr('accounts ever held', len(who))
pr('without best 1/2/3 accounts', rd([tot(go(ban=tuple(best[:k]))[0]) for k in (1, 2, 3)]))
o = {}
for k, c in enumerate(coins):
    W2 = W.copy(); W2[:, :, k] = 0; o[c] = round(tot(go(W_=W2)[0]), 1)
pr('without one coin', o)
dA = np.array([np.prod(1 + base_r[k:k + 24]) - 1 for k in range(0, len(base_r) - 23, 24)]); m = np.mean([[np.prod(1 + r[k:k + 24]) - 1 for k in range(0, len(r) - 23, 24)] for r in RR], 0)
x = dA - m; L = 5; nb = len(x); bs = []
for _ in range(5000):
    st = rng.integers(0, nb, nb // L + 1); bs.append(np.concatenate([x[(s + np.arange(L)) % nb] for s in st])[:nb].mean())
pr('daily excess over random, bp: mean, 95% block interval', rd([x.mean() * 1e4, *np.percentile(np.array(bs) * 1e4, [2.5, 97.5])]))
pr('return without best 1/3/5 days', rd([(np.prod(1 + np.sort(dA)[:-k]) - 1) * 100 for k in (1, 3, 5)]))
day = lambda r: np.cumprod(1 + r)[23::24]
C = np.array([day(r) for r in RR]); s0 = 14 * 24 + 1; n = C.shape[1]
b = O['BTC'][s0:]; mk = MK[s0:]
pr('curve', {'A': [round(float(x) * 100, 1) for x in day(base_r)], 'p5': rd(np.percentile(C, 5, 0) * 100), 'p50': rd(np.percentile(C, 50, 0) * 100), 'p95': rd(np.percentile(C, 95, 0) * 100), 'BTC': rd(b[24::24][:n] / b[0] * 100), 'start_ms': int((H0 + s0) * 3600000)})
dd = lambda r: (np.cumprod(1 + r) / np.maximum.accumulate(np.maximum(np.cumprod(1 + r), 1)) - 1).min() * 100
pr('mdd A / random median', rd([dd(base_r), np.median([dd(r) for r in RR])]))
print('SETUP', N, 'accounts', int(known.all(1).sum()), 'fully known', len(elig), 'eligible at start')
