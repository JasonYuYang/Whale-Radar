import json, sys, time, urllib.request
shard, n = int(sys.argv[1]), int(sys.argv[2])
API = 'https://api.hyperliquid.xyz/info'
spent = []
def post(body, w):
    while True:
        now = time.time(); spent[:] = [s for s in spent if now - s[0] < 60]
        if sum(s[1] for s in spent) + w <= 1050: break
        time.sleep(1)
    spent.append((time.time(), w))
    for k in range(5):
        try:
            r = urllib.request.Request(API, json.dumps(body).encode(), {'Content-Type': 'application/json'})
            return json.load(urllib.request.urlopen(r, timeout=40))
        except Exception as e:
            err = e; time.sleep(8 * (k + 1))
    raise err
lb = json.load(urllib.request.urlopen('https://stats-data.hyperliquid.xyz/Mainnet/leaderboard', timeout=180))
acc = []
for r in lb['leaderboardRows']:
    w = dict(r['windowPerformances']); eq = float(r['accountValue']); mv = float(w['month']['vlm'])
    if eq > 1e6 and mv > 2e7 and float(w['week']['vlm']) > 1e6 and mv / eq < 150: acc.append(r['ethAddress'].lower())
acc.sort(); mine = acc[shard::n]
end = int(time.time() * 1000); start = end - 60 * 86400000
out = []
for a in mine:
    try:
        st = post({'type': 'clearinghouseState', 'user': a}, 2)
        pf = dict(post({'type': 'portfolio', 'user': a}, 20)); old = pf['allTime']['accountValueHistory']; pf = pf['month']   # month covers only the last 30 of the 60 days
        # Raw fills, so counts compare with the documented limits: 2,000 a page, the latest 10,000 in total.
        fills = []; seen = set(); t = start; short = 0
        for page in range(12):
            f = [x for x in post({'type': 'userFillsByTime', 'user': a, 'startTime': t, 'endTime': end}, 120) if (x['tid'], x['oid'], x['side']) not in seen]
            if not f: break
            short += len(f) < 1990
            fills += f; seen |= {(x['tid'], x['oid'], x['side']) for x in f}; t = f[-1]['time']
        # position after the last fill in each hour, per main-dex perp
        hours = {}; first = {}
        for x in sorted(fills, key=lambda x: x['time']):
            c = x['coin']
            if ':' in c or '@' in c or '/' in c: continue
            s0 = float(x['startPosition']); after = s0 + (1 if x['side'] == 'B' else -1) * float(x['sz'])
            first.setdefault(c, [x['time'], s0])
            hours.setdefault(c, {})[x['time'] // 3600000] = after
        out.append({'a': a, 'n': len(fills), 'from': fills[0]['time'] if fills else None, 'pages': page + 1, 'short_pages': short,
                    'pos': {p['position']['coin']: float(p['position']['szi']) for p in st['assetPositions']},
                    'first': first, 'hours': hours, 'pnl': pf['pnlHistory'], 'eq': pf['accountValueHistory'],
                    'eq_old': [p for p in old if p[0] < pf['accountValueHistory'][0][0]]})
    except Exception as e:
        out.append({'a': a, 'error': str(e)[:120]})
json.dump({'end': end, 'start': start, 'total': len(acc), 'rows': out}, open(f'shard-{shard}.json', 'w'))
good = [o for o in out if 'error' not in o]
print('PAGES', json.dumps({'more_after_a_short_page': sum(o['short_pages'] > 1 for o in good), 'at_cap': sum(o['n'] >= 9900 for o in good), 'accounts': len(good)}))
print('accounts', len(acc), 'mine', len(mine), 'errors', sum('error' in o for o in out), 'fills', sum(o.get('n', 0) for o in out))
