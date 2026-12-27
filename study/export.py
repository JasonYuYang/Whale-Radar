"""Pack prices, funding, account weights and whale events for the browser backtest."""
import base64, io, contextlib, gzip, os
buf = io.StringIO()
with contextlib.redirect_stdout(buf): exec(open('study/simulate.py').read().split("A = run(top(6, 10)")[0])
os.makedirs('backtest', exist_ok=True)
keep = [j for j in range(N) if known[j].any()]
q = np.round(W[keep] * 1000).astype('<i2')                       # accounts x hours x coins, already capped at 3x
q = np.diff(q.transpose(0, 2, 1), axis=2, prepend=0).astype('<i2')  # accounts x coins x hours, hour-to-hour change
kn = np.packbits(known[keep], axis=1, bitorder='little')
ev = []
for ci, c in enumerate(coins):
    m, o = P[c], O[c]
    for i in range(1, T):
        a, b = m[:, i - 1], m[:, i]
        for j in np.where(~np.isnan(a) & ~np.isnan(b) & (a != b))[0]:
            if abs(b[j] - a[j]) * o[i] >= 2.5e5: ev.append([int(i), ci, int(j), round(float(a[j] * o[i] / 1e3), 2), round(float(b[j] * o[i] / 1e3), 2)])   # position before and after, thousand USD
ev.sort()
sgn = np.stack([np.sign(P[c]) for c in coins])
net = [[int(x) for x in np.nansum(sgn[k] > 0, 0)] for k in range(K)], [[int(x) for x in np.nansum(sgn[k] < 0, 0)] for k in range(K)]
flow = [[float(f'{float(x) / 1e3:.4g}') for x in np.append(0, np.nansum(np.diff(P[c], axis=1), 0) * O[c][1:T])] for c in coins]    # net buying in each hour, thousand USD
json.dump({'h0': int(H0), 'T': int(T), 'coins': coins, 'accounts': [r['a'] for r in rows], 'keep': keep,
  'price': [[float(f'{x:.6g}') if x == x else None for x in O[c]] for c in coins], 'funding': [[float(f'{x:.3g}') for x in F[c]] for c in coins],
  'events': ev, 'long': net[0], 'short': net[1], 'flow': flow}, open('backtest/data.json', 'w'), separators=(',', ':'))
json.dump({'gz': base64.b64encode(gzip.compress(kn.tobytes() + q.tobytes(), 9)).decode()}, open('backtest/weights.json', 'w'))
print('EXPORT', len(keep), T, K, len(ev), os.path.getsize('backtest/weights.json'), os.path.getsize('backtest/data.json'))
