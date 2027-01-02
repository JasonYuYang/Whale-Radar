"""Drive the real widget on an emulator through adb. Prints one line per check."""
import base64, io, json, re, subprocess, sys, time, traceback
import xml.etree.ElementTree as ET
from PIL import Image

PKG = 'tw.whaleradar.widget'
API = int(sys.argv[1])
results = []

def adb(*a, timeout=60, check=False):
    r = subprocess.run(['adb', *a], stdout=subprocess.PIPE, stderr=subprocess.STDOUT if a[0] == 'shell' and 'jobscheduler' in a[-1] else subprocess.PIPE, timeout=timeout)
    if check and r.returncode: raise RuntimeError((r.stderr or b'').decode()[-300:] + r.stdout.decode()[-300:])
    return r.stdout.decode('utf-8', 'replace').strip()

sh = lambda c, **k: adb('shell', c, **k)

def dump():
    for _ in range(6):
        sh('rm -f /sdcard/u.xml; uiautomator dump /sdcard/u.xml')
        x = sh('cat /sdcard/u.xml')
        if x.startswith('<?xml'):
            return [n.attrib for n in ET.fromstring(x).iter('node')]
        time.sleep(2)
    raise RuntimeError('no UI dump')

def tap(n):
    x0, y0, x1, y1 = map(int, re.findall(r'\d+', n['bounds']))
    sh(f'input tap {(x0 + x1) // 2} {(y0 + y1) // 2}')

def shot(name):
    png = subprocess.run(['adb', 'exec-out', 'screencap', '-p'], capture_output=True, timeout=60).stdout
    im = Image.open(io.BytesIO(png)).convert('RGB')
    im.save(f'shots/{name}.png')
    im.thumbnail((420, 900))
    b = io.BytesIO(); im.save(b, 'JPEG', quality=60)
    print(f'SHOT {API}-{name} {base64.b64encode(b.getvalue()).decode()}', flush=True)

def close_dialogs():
    for n in dump():
        if n['resource-id'] in ('android:id/aerr_wait', 'android:id/aerr_close'):
            print('NOTE dialog:', [m['text'] for m in dump() if m['text']][:4]); tap(n); time.sleep(2); return

W, H = 1080, 1920
def widget(size=6):
    """Texts of the widget on the home screen, by view id."""
    close_dialogs()
    sh('input keyevent HOME'); time.sleep(1.5)
    for page in range(5):
        nodes = [n for n in dump() if n['resource-id'].startswith(PKG)]
        names = [n for n in nodes if n['resource-id'].endswith('/name')]
        if nodes:
            v = {}
            for n in nodes:
                v.setdefault(n['resource-id'].split('/')[-1], []).append(n['text'])
                if n['resource-id'].endswith('/refresh'): v['_refresh'] = n
            return v
        sh(f'input swipe {int(W*.9)} {H//3} {int(W*.1)} {H//3} 200'); time.sleep(1.5)
    return {}

one = lambda v, k: (v.get(k) or [''])[0]
def brief(v): return {k: x for k, x in v.items() if k in ('status_failed', 'status_busy', 'head_read', 'head_rank', 'head_rest', 'name', 'value', 'pill', 'liq', 'stale', 'msg')}

def wait(f, secs, size=6, every=3):
    t = time.time(); v = {}
    while time.time() - t < secs:
        v = widget(size)
        if v and f(v): return v, round(time.time() - t)
        time.sleep(every)
    return v, None

fresh = lambda v: len(v.get('name', [])) > 0 and all(v.get('value', [''])) and not any(v.get('stale', [])) and not one(v, 'status_busy') and not one(v, 'status_failed')

def check(name, ok, detail=''):
    results.append((name, bool(ok), detail))
    print(f"CHECK {API} {'PASS' if ok else 'FAIL'} {name} :: {json.dumps(detail, ensure_ascii=False)}", flush=True)

def step(f):
    try: f()
    except Exception:
        check(f.__name__ + ' (script error)', False, traceback.format_exc()[-600:])

def booted():
    adb('wait-for-device', timeout=300)
    for _ in range(150):
        if sh('getprop sys.boot_completed') == '1': break
        time.sleep(2)
    time.sleep(20); adb('root'); time.sleep(4); adb('wait-for-device')
    sh('svc power stayon true; input keyevent 82; wm dismiss-keyguard; settings put secure immersive_mode_confirmations confirmed')

def add(label, size):
    sh(f'am force-stop {PKG}; am start -W -n {PKG}/.MainActivity'); time.sleep(3)
    b = [n for n in dump() if n['text'].lower() in label]
    if not b: raise RuntimeError(f'no button {label}: ' + str([n['text'] for n in dump()]))
    tap(b[0]); time.sleep(4); shot(f'pin-dialog-{size}')
    btn = [n for n in dump() if n['class'].endswith('Button') and n['package'] != PKG and n['text']]
    shot(f'pin-{size}'); print('NOTE pin buttons', [n['text'] for n in btn])
    sh('logcat -c'); tap(btn[-1]); time.sleep(8); shot(f'after-add-{size}')
    placed = lambda: re.findall(r'provider=ProviderId[^\n]*whale[^\n]*', sh('dumpsys appwidget'))
    if not placed():
        # Android 12's launcher ignores the button on the emulator: drag the preview onto the home screen instead
        print('NOTE button did not place the widget; dragging the preview')
        sh(f'am force-stop {PKG}; am start -W -n {PKG}/.MainActivity'); time.sleep(3)
        tap([n for n in dump() if n['text'].lower() in label][0]); time.sleep(4)
        sh(f'input draganddrop {W // 2} {int(H * .45)} {W // 2} {int(H * .4)} 4000'); time.sleep(6); shot(f'after-drag-{size}')
    print('NOTE widgets', placed()[:8])
    print('NOTE log', sh("logcat -d | grep -iE 'AppWidget|InstallQueue|whaleradar|AddItem|Launcher.*(Model|Error)' | tail -25")[:3000].replace('\n', ' / '))

def job_ids(): return re.findall(rf'JOB #u0a\d+/(\d+):[^\n]*{PKG}', sh('dumpsys jobscheduler ' + PKG))
def run_periodic(): return sh(f'cmd jobscheduler run -f {PKG} 1')
def press(v): tap(v['_refresh'])

# ---------------- widget 1.7 ----------------
NO, QUIET = '資料不完整，無法判斷風險', '今天沒有新的風險警示'
FX = json.load(open('device-test/fx/ok/alerts.json')), json.load(open('device-test/fx/ok/list.json'))
LINE = FX[0]['line']['text']
def top(l): return [r for r in sorted(l['rows'], key=lambda r: r['place']) if r['held'] or r['place'] <= 10]
TOP = [r['name'] for r in top(FX[1])]
SUB = r'#\d+ · \S+( · 名單( \d+ 天|內))?$'
def heads(v): return len(v.get('name', [])) >= 4 and v['name'] == TOP[:len(v['name'])]
def all_rows():
    """Name and the line below it for every row, scrolling the list to its end."""
    out = {}; x0, y0, x1, y1 = box(node('list'))
    for _ in range(6):
        d = dump(); n = [x for x in d if x['resource-id'] == f'{PKG}:id/name']; u = [x for x in d if x['resource-id'] == f'{PKG}:id/sub']; before = len(out)
        for a in n:
            below = [b['text'] for b in u if 0 <= box(b)[1] - box(a)[1] < 120 and box(b)[1] >= box(a)[3] - 4]
            if below: out.setdefault(a['text'], below[0])
        if _ and len(out) == before: break
        sh(f'input swipe {(x0 + x1) // 2} {y1 - 60} {(x0 + x1) // 2} {(y0 + y1) // 2} 900'); time.sleep(2)
    for _ in range(4): sh(f'input swipe {(x0 + x1) // 2} {y0 + 60} {(x0 + x1) // 2} {y1 - 60} 300'); time.sleep(.5)
    return out
def curves():
    """For every row on screen: is a red or green line drawn between its name and its value?"""
    widget(); d = dump(); im = Image.open(io.BytesIO(subprocess.run(['adb', 'exec-out', 'screencap', '-p'], capture_output=True, timeout=60).stdout)).convert('RGB')
    at = lambda i: [box(x) for x in d if x['resource-id'] == f'{PKG}:id/{i}']
    lo = box(node('list')); out = []
    for s in at('sub'):
        v = [b for b in at('value') if abs(b[1] - s[1]) < 90]
        y0, y1 = s[1] - 50, s[3]
        if not v or y1 > lo[3] - 20: continue
        x1 = min(b[0] for b in v + [p for p in at('pill') if abs(p[1] - s[1]) < 90])
        px = im.crop((s[0] + (x1 - s[0]) // 2, y0, x1 - 6, y1))
        out.append(sum(max(p) - min(p) > 90 for p in px.getdata()) > 40)
    return out
def marked(l): return {r['name']: f"名單 {r['days']} 天" if r.get('days') else '名單內' for r in l['rows'] if r['held']}
def ten(l, got):
    want = [r['name'] for r in top(l)]; m = marked(l)
    return list(got) == want and all(got[n].endswith(m[n]) if n in m else '名單' not in got[n] for n in want) and all(re.match(SUB, x) for x in got.values())
PARTS = ['動作', '理由', '事實（台灣時間）', '推理步驟', '反對證據', '作廢條件', '資料時間']

def texts(): return [n['text'] for n in dump() if n['text'] and n['package'] == PKG]
def node(rid):
    for n in dump():
        if n['resource-id'] == f'{PKG}:id/{rid}': return n
def box(n): return list(map(int, re.findall(r'\d+', n['bounds'])))
def page_all(name, max_swipes=40):
    """Every text on a scrolling page, top to bottom; screenshots the first two screens."""
    seen = []; last = None
    for i in range(max_swipes):
        t = texts()
        if i < 2: shot(f'{name}-{i + 1}')
        if t == last: break
        seen += [x for x in t if x not in seen]; last = t
        sh(f'input swipe {W // 2} {int(H * .7)} {W // 2} {int(H * .45)} 900'); time.sleep(1.2)
    return seen

def incomplete():
    adb('install', '-r', '/tmp/bad.apk', check=True)
    add(('加入大尺寸', 'add large widget'), 6)
    v, s = wait(lambda v: one(v, 'risk') and not one(v, 'status_busy'), 120)
    check('資料不完整：小工具那一行只寫「資料不完整，無法判斷風險」', one(v, 'risk') == NO, [s, v.get('risk'), brief(v)]); shot('incomplete-widget')
    sh(f'am start -W -n {PKG}/.MainActivity'); time.sleep(3); t = texts(); shot('incomplete-help')
    # the same page again after going away and coming back, without restarting it
    sh('input keyevent HOME'); time.sleep(1); sh(f'am start -W -n {PKG}/.MainActivity'); time.sleep(2); t = texts()
    check('資料不完整：說明頁同一句', NO in t and QUIET not in ''.join(t), t[:6])
    tap([n for n in dump() if n['text'] == '看完整推理'][0]); time.sleep(3)
    t = page_all('incomplete-alerts')
    check('資料不完整：明細頁同一句，而且沒有「沒有新的風險警示」', NO in t and QUIET not in ''.join(t), t[:8])
    sh('input keyevent HOME')

def switched():
    adb('install', '-r', '/tmp/ok.apk', check=True); time.sleep(5)
    v = widget(); press(v)
    v, s = wait(lambda v: one(v, 'risk') == LINE and fresh(v), 150)
    check('那一行照 alerts.json 的字', one(v, 'risk') == LINE, [s, v.get('risk'), LINE])
    shot('zh-light'); got = all_rows(); shot('zh-light-back')
    check('列前 10 名，順序跟 list.json 一樣，只有名單內 6 人寫著名單幾天', ten(FX[1], got), [got, TOP])
    p = v.get('pill', []); check('另外還有幾個倉位：整排同一種寫法，「另 N 個」或放不下時的「+N」', bool(p) and any(all(re.fullmatch(r'做[多空] \S+' + m, x) for x in p) for m in (r'( 另 \d+ 個)?', r'( \+\d+)?')) and any(re.search(r'\d', x.split(' ', 2)[-1]) for x in p), p)
    for _ in range(8):
        seen = curves()
        if seen and all(seen): break
        time.sleep(8)
    check('每一列都畫得出 7 天曲線', len(seen) >= 4 and all(seen), seen)
    check('名字下面是名次和方向，沒有分數', all(re.match(SUB, x) for x in v.get('sub', [''])), v.get('sub'))
    r = node('risk'); n = node('name'); print('NOTE risk bounds', r['bounds'], 'first name', n['bounds'], 'screen', W, H)

def reasoning():
    widget(); tap(node('risk')); time.sleep(3)
    t = page_all('alerts'); j = '\n'.join(t)
    check('點那一行開明細頁，最上面是同一句', LINE in t, t[:5])
    check('明細頁有：動作、理由、事實、推理步驟、反對證據、作廢條件、資料時間', all(p in t for p in PARTS), [p for p in PARTS if p not in t])
    check('每張卡的反對證據和作廢條件都是檔案裡的字', all(all('· ' + x in j for x in c['against']) and c['drop'] in j for c in FX[0]['cards']), [c['coin'] for c in FX[0]['cards'] if c['drop'] not in j])
    cards = [c for c in FX[0]['cards']]
    check('每張卡的動作和理由都是檔案裡的字', all(c['act'] in j and c['why'] in j for c in cards), [c['coin'] for c in cards if c['act'] not in j or c['why'] not in j])
    check('明細頁有名單在哪一邊（原本頂部那一句移到這裡）', '名單內的人在哪一邊' in t and any(x.startswith('測試中的名單') for x in t), [x for x in t if '名單' in x][:3])
    sh('input keyevent HOME')

def trader():
    widget(); tap(node('name')); time.sleep(4)
    t = page_all('trader'); j = '\n'.join(t)
    check('個人明細是「他怎麼交易」，沒有評分', '他怎麼交易' in t and '評分明細' not in j and '評分依據' not in j and not re.search(r'\d 分', j), [x for x in t if '分' in x][:5])
    check('個人明細：24 小時內做了什麼，照名單檔寫', '24 小時內做了什麼' in t and '· 平掉 ETH 多單 $373萬' in t and '· 新開 BTC 多單 $467萬' in t, [x for x in t if '平掉' in x or '新開' in x or '24 小時' in x])
    check('明細頁寫最近每天的名次', any('最近 3 天的名次：3 → 2 → 1' in x for x in t), [x for x in t if '名次' in x])
    check('五項習慣都在', all(any(x.startswith('· ' + k) for x in t) for k in ('槓桿', '方向', '換手', '持倉時間', '集中度')), [x for x in t if x.startswith('· ')][:8])
    sh('input keyevent HOME')

# ---------------- 30-day follow page ----------------
def follow(name, title='30 天個人追蹤'):
    """Open the page from the help page, wait for it to load, return every text."""
    sh(f'am force-stop {PKG}; am start -W -n {PKG}/.MainActivity'); time.sleep(3)
    hit = [n for n in dump() if n['text'] == title and n['package'] == PKG]
    if not hit: raise RuntimeError('no follow card: ' + str(texts()))
    tap(hit[0])
    for _ in range(15):
        time.sleep(2)
        t = texts()
        if t and t[0] == title and len(t) > 2: break
    return page_all(name)
MONEY = re.compile(r'[+-]\d[\d.]*%|比一般好|BTC')

def follow_waiting():
    t = follow('follow-waiting')
    when = sh('date -d @1795960800 "+%m/%d %H:%M"')      # 2026-11-29T14:00Z in the phone's own time zone
    check('追蹤頁：還沒選人時寫在等哪個時間，沒有列人', f'等 {when} 的資料，讀到就選出 10 人' in t and '追這 10 人' not in t, t[:5])

def follow_running():
    fx = json.load(open('device-test/fx/ok/follow.json')); t = follow('follow-running'); j = '\n'.join(t); names = [r['name'] for r in fx['rows']]
    check('追蹤頁：第 4 天，10 人照開始的名次', '第 4 天，共 30 天' in t and [x for x in t if x in names] == names, t[:6])
    check('追蹤頁：沒追滿 30 天，沒有任何賺賠', not MONEY.search(j), MONEY.findall(j))
    check('追蹤頁：資料舊了有寫明，讀不到的時數有寫', any(x.startswith('資料停在 ') for x in t) and '有 5 小時讀不到' in t, t[:4])
    sh('input keyevent HOME')

def follow_done():
    t = follow('follow-done'); j = '\n'.join(t)
    check('追蹤頁：追滿後有結論、運氣範圍和每人結果', '30 天追完了' in t and '9 人裡有 5 人比一般好' in t and '+12.1%，比一般好 · 途中最多跌 -3.0%' in t and '讀不到的時間太多，不算結果' in t and '不能用來挑人' in j, t[:9])
    sh('input keyevent HOME')

def offline():
    v = widget(); names = v['name']
    sh('cmd connectivity airplane-mode enable; svc wifi disable; svc data disable'); time.sleep(6)
    press(v)
    v, s = wait(lambda v: one(v, 'status_failed') and not one(v, 'status_busy'), 100)
    r = one(v, 'risk')
    check('斷網：那一行保留舊的，後面標「舊」和資料時間', r.startswith(LINE + ' · 舊 ') and v.get('name') == names[:len(v.get('name', []))] and len(v.get('name', [])) >= 4, [s, r, brief(v)]); shot('offline')
    tap(node('risk')); time.sleep(3); t = texts(); shot('offline-alerts')
    check('斷網：明細頁寫明這是哪個時間的資料', any('這次沒讀到最新的檔案' in x for x in t), t[:6])
    t = follow('follow-offline')
    check('追蹤頁：斷網時沿用上次的並寫明', any('這次沒讀到最新的檔案' in x for x in t) and '第 4 天，共 30 天' in t, t[:4])
    sh('input keyevent HOME')
    sh('cmd connectivity airplane-mode disable; svc wifi enable; svc data enable'); time.sleep(15)
    press(widget()); v, s = wait(lambda v: fresh(v) and one(v, 'risk') == LINE, 90)
    check('恢復網路後那一行不再標舊', s is not None, [s, one(v, 'risk')])

def dark():
    sh('cmd uimode night yes'); time.sleep(4); widget(); shot('zh-dark')
    tap(node('risk')); time.sleep(3); shot('alerts-dark'); follow('follow-dark'); sh('input keyevent HOME')
    sh('cmd uimode night no'); time.sleep(2)

def switching():
    """The moment the list switches: before.apk reads the same list while it is not ready yet, ok.apk once it is."""
    adb('install', '-r', '/tmp/before.apk', check=True); time.sleep(5)
    press(widget())
    old, s = wait(lambda v: fresh(v) and all('分' in x for x in v.get('sub', [''])), 150)
    follow_done()
    check('切換前：同一份名單還沒 ready，小工具是原本的排名和分數', s is not None, [s, old.get('name'), old.get('sub')])
    adb('install', '-r', '/tmp/ok.apk', check=True); time.sleep(5)
    press(widget())
    frames = []; t = time.time()
    while time.time() - t < 150:
        v = widget()
        if v: frames.append([v.get('name'), v.get('value'), v.get('sub')])
        if heads(v) and fresh(v): break
        time.sleep(0.5)
    # every frame is either still the old ranking, or the six from the list with a number on every row
    bad = [f for f in frames if f[0] != old.get('name') and not (f[0] == TOP[:len(f[0] or [])] and f[1] and all(f[1]))]
    check('切換的那一刻：新的 6 人和他們的數字一起出現，沒有只有名字的畫面', bool(frames) and frames[-1][0] == TOP[:len(frames[-1][0] or [])] and not bad,
          {'frames': len(frames), 'bad': bad[:3], 'last': frames[-1] if frames else None}); shot('switched-again')

def dots():
    """Help page: are the numbered dots really cut, or only at the scrolling edge?"""
    sh(f'am force-stop {PKG}; am start -W -n {PKG}/.MainActivity'); time.sleep(3)
    bad = []; seen = 0
    for i in range(10):
        d = dump(); sc = [n for n in d if n['class'].endswith('ScrollView') and n['package'] == PKG]
        top, bottom = (box(sc[0])[1], box(sc[0])[3]) if sc else (0, H)
        for n in d:
            if n['package'] == PKG and re.fullmatch(r'\d', n['text']) and n['class'].endswith('TextView'):
                x0, y0, x1, y1 = box(n); seen += 1
                inside = y0 > top + 2 and y1 < bottom - 2
                if (x1 - x0) != (y1 - y0): bad.append([i, n['text'], x1 - x0, y1 - y0, 'inside' if inside else 'at the edge', [y0, y1], [top, bottom]])
        sh(f'input swipe {W // 2} {int(H * .7)} {W // 2} {int(H * .45)} 400'); time.sleep(1)
    real = [b for b in bad if b[4] == 'inside']
    check('說明頁的編號圓點：完全在畫面內的都是正圓', not real, {'dots seen': seen, 'not square, inside': real[:6], 'not square, at the edge': [b for b in bad if b[4] != 'inside'][:6]})
    sh('input keyevent HOME')

heads_any = lambda v: len(v.get('name', [])) >= 4
def release():
    """The APK in the repository, against the real live-data branch."""
    import urllib.request
    adb('uninstall', PKG); adb('install', 'device-test/v1.7.2.apk', check=True)
    add(('加入大尺寸', 'add large widget'), 6)
    v, s = wait(lambda v: one(v, 'risk') and fresh(v), 150)
    adb('install', '-r', 'android-widget/whale-radar-widget.apk', check=True); time.sleep(8)
    code = re.search(r'versionName=(\S+)', sh(f'dumpsys package {PKG}')); v = widget()
    check('1.7.2 直接蓋成 1.7.3：小工具還在，名單沒有消失', s is not None and code and code[1] == '1.7.3' and heads_any(v), [s, code and code[1], brief(v)])
    press(v)
    v, s = wait(lambda v: one(v, 'risk') and fresh(v), 150)
    a = json.load(urllib.request.urlopen('https://raw.githubusercontent.com/JasonYuYang/Whale-Radar/live-data/alerts.json'))
    l = json.load(urllib.request.urlopen('https://raw.githubusercontent.com/JasonYuYang/Whale-Radar/live-data/list.json'))
    ok = a['status'] == 'ok' and time.time() <= time.mktime(time.strptime(a['goodUntil'].replace('Z', 'UTC'), '%Y-%m-%dT%H:%M%Z')) - time.timezone
    want = a['line']['text'] if ok else NO
    check('repo 裡的 APK 讀真的 live-data：那一行和檔案一致', one(v, 'risk') in (want, NO, a['line']['text']) and bool(one(v, 'risk')), [s, one(v, 'risk'), want, a['dataTime'], a['goodUntil']])
    subs = v.get('sub', [])
    if l['ready']:
        shot('release-apk'); got = all_rows()
        check('repo 裡的 APK 讀真的名單：前 10 名和順序一樣，只標名單內 6 人', ten(l, got) and all(v.get('value', [''])), [got, [r['name'] for r in top(l)], v.get('value')])
    else:
        check('真的 list.json 還沒切換時，小工具維持原本的排名和分數', bool(subs) and all('分' in x for x in subs), subs)
    shot('release-apk-scrolled')
    f = json.load(urllib.request.urlopen('https://raw.githubusercontent.com/JasonYuYang/Whale-Radar/live-data/follow.json'))
    t = follow('release-follow')
    check('repo 裡的 APK 讀真的 follow.json：狀態和檔案一致，資料完整', (any('選出' in x for x in t) if f['rows'] is None else f"第 {f['hours'] // 24 + 1} 天，共 30 天" in t) and any(x.endswith('，完整') for x in t) == (a['health']['unread'] == 0 and not any(r['unread'] for r in f['rows'] or [])), [t[:4], f['hours'], f['dataTime']])

def english():
    sh('setprop persist.sys.locale en-US; setprop persist.sys.timezone Asia/Taipei'); adb('reboot'); time.sleep(15); booted()
    press(widget()); v, s = wait(lambda v: one(v, 'risk') and fresh(v), 120)
    cjk = re.search(r'[\u4e00-\u9fff]', json.dumps(v.get('risk', []) + v.get('sub', []), ensure_ascii=False))
    check('英文手機：那一行和名字下面那行是英文', s is not None and not cjk, [s, v.get('risk'), v.get('sub')]); shot('english')
    tap(node('risk')); time.sleep(3); t = texts(); shot('alerts-en')
    check('英文手機：明細頁說明推理內容是中文', any('written in Chinese' in x for x in t), t[:6])
    t = follow('follow-en', 'Ten people, 30 days')
    check('英文手機：追蹤頁沒有中文', not re.search(r'[\u4e00-\u9fff]', '\n'.join(t)), t[:5])
    sh('input keyevent HOME')

if __name__ == '__main__':
    booted()
    sh('setprop persist.sys.locale zh-TW; setprop persist.sys.timezone Asia/Taipei'); adb('reboot'); time.sleep(15); booted()
    W, H = map(int, re.search(r'(\d+)x(\d+)', sh('wm size')).groups())
    print('NOTE', sh('getprop ro.build.version.release'), sh('getprop persist.sys.locale'), W, H)
    sh('logcat -G 8M')
    for f in (incomplete, follow_waiting, switched, follow_running, reasoning, trader, offline, dark, switching, dots, release, english): step(f)
    crash = sh(f'logcat -d -b crash | grep -A12 {PKG} | head -40')
    check('整個過程沒有當機', not crash, crash)
    print(f'TOTAL {API} {sum(r[1] for r in results)}/{len(results)} passed')
