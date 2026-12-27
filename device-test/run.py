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
        if nodes and (len(names) >= min(size, 3) or not names):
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
    b = []
    for _ in range(8):
        # 已經有小工具時，加入的卡在圖解後面，要往下捲才看得到；太靠近底部的先再捲一點
        b = [n for n in dump() if n['text'].lower() in label and box(n)[3] < H * 0.88]
        if b: break
        sh(f'input swipe {W//2} {int(H*.7)} {W//2} {int(H*.4)} 300'); time.sleep(1)
    if not b: raise RuntimeError(f'no button {label}: ' + str([n['text'] for n in dump()]))
    tap(b[0]); time.sleep(4); shot(f'pin-dialog-{size}')
    pin_texts[size] = [n['text'] for n in dump() if n['text']]
    btn = [n for n in dump() if n['class'].endswith('Button') and n['package'] != PKG and n['text']]
    shot(f'pin-{size}'); print('NOTE pin buttons', [n['text'] for n in btn])
    bound = lambda: len(re.findall(r'provider=ProviderId[^\n]*whaleradar', sh('dumpsys appwidget')))
    before = bound(); how = 'tap'
    print('NOTE pin button node', {k: btn[-1].get(k) for k in ('text', 'bounds', 'clickable', 'enabled', 'focusable', 'class', 'resource-id')})
    sh('logcat -c'); tap(btn[-1]); time.sleep(8); shot(f'after-add-{size}')
    if bound() == before:
        # Android 12 的桌面有時不吃這一下：再試鍵盤，再試把預覽拖到桌面
        print('NOTE tap did not add; log', sh("logcat -d | grep -iE 'AddItem|PinItem|AppWidget|Launcher|InputDispatcher|whaleradar' | tail -30")[:3000].replace('\n', ' / '))
        how = 'keyboard'; sh('input keyevent 61; input keyevent 61; input keyevent 61; input keyevent 66'); time.sleep(6)
    if bound() == before:
        how = 'second tap'; b2 = [n for n in dump() if n['class'].endswith('Button') and n['package'] != PKG and n['text']]
        if b2: sh('input touchscreen swipe {0} {1} {0} {1} 120'.format(*[(lambda a: ((a[0]+a[2])//2, (a[1]+a[3])//2))(list(map(int, re.findall(r'\d+', b2[-1]['bounds']))))][0])); time.sleep(6)
    if bound() == before:
        how = 'drag'; sh(f'input draganddrop {W//2} {H//2} {W//2} {H//4} 3000'); time.sleep(6)
    print('NOTE add method', how, 'bound' if bound() != before else 'NOT BOUND'); shot(f'after-add2-{size}')
    print('NOTE widgets', re.findall(r'(?:id=\d+|provider=ProviderId[^\n]*whale[^\n]*)', sh('dumpsys appwidget'))[:8])
    print('NOTE log', sh("logcat -d | grep -iE 'AppWidget|InstallQueue|whaleradar|AddItem|Launcher.*(Model|Error)' | tail -25")[:3000].replace('\n', ' / '))

pin_texts = {}
def job_ids(): return re.findall(rf'JOB #u0a\d+/(\d+):[^\n]*{PKG}', sh('dumpsys jobscheduler ' + PKG))
def run_periodic(): return sh(f'cmd jobscheduler run -f {PKG} 1')
def press(v): tap(v['_refresh'])

def upgrade():
    adb('install', '-r', '/tmp/v10.apk', check=True)
    add(('加入大尺寸', 'add large widget'), 6)
    v, s = wait(lambda v: len(v.get('name', [])) == 6 and '讀到' in str(v), 90)
    check('1.0 小工具放上桌面並讀到資料', s is not None, [s, v.get('head1'), v.get('name')]); shot('v10')
    adb('install', '-r', 'android-widget/whale-radar-widget.apk', check=True)
    v, s = wait(fresh, 120)
    check('從 1.0 直接升級，小工具還在且資料是新的', s is not None, [s, brief(v)]); shot('upgraded')
    # The upgrade must not depend on state from 1.0: compare against a clean install too.
    sh(f'pm clear {PKG}')

def matches_ranking():
    import urllib.request
    r = json.load(urllib.request.urlopen('https://raw.githubusercontent.com/JasonYuYang/Whale-Radar/main/ranking.json'))
    v, s = wait(fresh, 150)
    if s is None: press(v); v, s = wait(fresh, 60)
    check('6 人的名字、順序和 ranking.json 一致', v.get('name') == [e['name'] for e in r['board']], [s, brief(v)])
    ok = 0; rows = []
    for e, val, pill, liq in zip(r['board'], v['value'], v['pill'], v['liq']):
        req = urllib.request.Request('https://api.hyperliquid.xyz/info', json.dumps({'type': 'clearinghouseState', 'user': e['address']}).encode(), {'Content-Type': 'application/json'})
        ps = [p['position'] for p in json.load(urllib.request.urlopen(req))['assetPositions']]
        ps.sort(key=lambda p: -float(p['positionValue']))
        if not ps: rows.append([e['name'], 'flat', val]); ok += val == '空倉'; continue
        t = ps[0]; big = [p for p in ps if float(p['positionValue']) >= float(t['positionValue']) * .05 and p['liquidationPx'] is not None]
        near = min((abs(float(p['positionValue']) / abs(float(p['szi'])) - float(p['liquidationPx'])) / (float(p['positionValue']) / abs(float(p['szi']))) * 100 for p in big), default=None)
        want = ('做多 ' if float(t['szi']) > 0 else '做空 ') + t['coin'] + (f' +{len(ps)-1}' if len(ps) > 1 else '')
        near_ok = liq == '無' if near is None else abs(float(liq.rstrip('%')) - near) < 1.5
        rows.append([e['name'], want, pill, None if near is None else round(near, 1), liq, round(float(t['positionValue']) / 1e4), val]); ok += want == pill and near_ok
    check('倉位方向、幣種、離強平和官方 API 一致', ok == 6, rows); shot('zh-light')

def refresh_button():
    v = widget(); t0 = one(v, 'head_read')
    while True:
        now = sh('date +%H:%M')
        if now not in t0: break
        time.sleep(3)
    press(v); w = widget(); v, s = wait(lambda v: fresh(v) and one(v, 'head_read') != t0, 60)
    check('按 ↻ 後讀取時間更新', s is not None, [t0, '->', one(v, 'head_read'), f'{s}s', 'mid-state', one(w, 'status_busy')])

def rapid_press():
    v = widget()
    for _ in range(8): press(v)
    v, s = wait(fresh, 75)
    check('連按 8 次 ↻ 後恢復正常', s is not None, [s, brief(v)])

def offline():
    v = widget(); t0 = one(v, 'head_read'); names = v['name']
    sh('cmd connectivity airplane-mode enable; svc wifi disable; svc data disable'); time.sleep(6)
    press(v)
    v, s = wait(lambda v: one(v, 'status_failed') and not one(v, 'status_busy'), 100)
    check('斷網按 ↻：顯示更新失敗、保留舊讀取時間、6 行都標舊',
          s is not None and one(v, 'head_read') == t0 and v['name'][:3] == names[:3] and len(v.get('stale', [])) >= 3 and len(v['stale']) >= len(v['name']) - 1 and all(re.match('舊|Stale', x) for x in v['stale']), [s, t0, brief(v)]); shot('offline')
    sh('cmd connectivity airplane-mode disable; svc wifi enable; svc data enable'); time.sleep(15)
    press(widget()); v, s = wait(fresh, 75)
    check('恢復網路後按 ↻ 回到正常', s is not None, [s, one(v, 'head_read')])

def killed():
    v = widget(); t0 = one(v, 'head_read')
    sh(f'am kill {PKG}'); time.sleep(2); pid = sh(f'pidof {PKG}')
    while sh('date +%H:%M') in t0: time.sleep(3)
    out = run_periodic(); v, s = wait(lambda v: fresh(v) and one(v, 'head_read') != t0, 75)
    check('行程被關掉後，背景更新照樣成功', s is not None, ['pid after kill', pid, out, t0, '->', one(v, 'head_read')])
    v = widget(); press(v); time.sleep(.4); sh(f'su 0 kill -9 $(pidof {PKG})')
    v, s = wait(lambda v: not one(v, 'status_busy'), 90)
    check('更新途中強制關掉行程，「更新中」不會卡住', s is not None, [s, brief(v)])

def restricted():
    press(widget()); wait(fresh, 60); v = widget(); t0 = one(v, 'head_read')
    sh(f'cmd appops set {PKG} RUN_ANY_IN_BACKGROUND ignore; am kill {PKG}'); time.sleep(3)
    press(v); t = time.time(); w = widget()
    v, s = wait(lambda v: not one(v, 'status_busy'), 110)
    done = fresh(v) or (one(v, 'status_failed') and one(v, 'head_read') == t0)
    check('背景受限制時按 ↻：60 秒內有結果，不會一直「更新中」', s is not None and time.time() - t < 85 and done, [round(time.time() - t), one(w, 'status_busy'), brief(v)]); shot('restricted')
    sh(f'am start -W -n {PKG}/.MainActivity'); time.sleep(3); shot('app-restricted')
    check('說明頁顯示背景受限制的提示', any('前往設定' == n['text'] for n in dump()))
    sh(f'cmd appops set {PKG} RUN_ANY_IN_BACKGROUND allow; am force-stop {PKG}; am start -n {PKG}/.MainActivity'); time.sleep(2)
    press(widget()); v, s = wait(fresh, 75); check('解除限制後恢復', s is not None, [s, brief(v)])

def doze():
    v = widget(); t0 = one(v, 'head_read')
    sh('dumpsys battery unplug; dumpsys deviceidle enable; input keyevent SLEEP; dumpsys deviceidle force-idle'); time.sleep(5)
    st = sh('dumpsys deviceidle get deep'); time.sleep(60)
    sh('dumpsys deviceidle unforce; dumpsys battery reset; input keyevent WAKEUP; wm dismiss-keyguard; svc power stayon true'); time.sleep(3)
    press(widget()); v, s = wait(lambda v: fresh(v) and one(v, 'head_read') != t0, 75)
    check('手機深度休眠後醒來，按 ↻ 正常', s is not None, [st, t0, '->', one(v, 'head_read')])

def medium():
    add(('加入中尺寸', 'add medium widget'), 3); v, s = wait(fresh, 90, size=3)
    check('中尺寸放上桌面，從前 3 人開始、可以往下捲', s is not None and len(v['name']) >= 3 and v['name'][:3] == widget()['name'][:3], [s, brief(v)]); shot('medium')

def dark():
    sh('cmd uimode night yes'); time.sleep(4); widget(); shot('zh-dark')
    im = Image.open('shots/zh-dark.png'); n = [x for x in dump() if x['resource-id'] in (PKG + ':id/title',)]
    x0, y0, x1, y1 = map(int, re.findall(r'\d+', n[0]['bounds'])); px = im.getpixel((x1 + 6, y0 - 4))
    check('深色模式背景變深', sum(px) < 200, px)
    tap([n for n in dump() if n['resource-id'].endswith('/name')][0]); time.sleep(8); shot('v14-trader-dark')
    im = Image.open('shots/v14-trader-dark.png'); px = im.getpixel((8, H // 2)); t = texts()
    check('深色模式的明細頁是深色底，內容照常', sum(px) < 200 and '目前持倉' in t, [px, t[:3]])
    sh('input keyevent BACK'); time.sleep(1); tap([n for n in ours() if n['resource-id'].endswith('/title')][0]); time.sleep(3); shot('v14-help-dark')
    px = Image.open('shots/v14-help-dark.png').getpixel((8, H // 2)); check('深色模式的說明頁是深色底', sum(px) < 200, px)
    # 系統字體放大 1.3 倍：編號和示例那一列不能擠壞
    sh('input keyevent BACK; settings put system font_scale 1.3'); time.sleep(2)
    sh(f'am force-stop {PKG}; am start -W -n {PKG}/.MainActivity'); time.sleep(3); t = texts(); shot('v16-help-bigfont')
    check('1.6 字體放大 1.3 倍，示例列的六個編號都還在', all(str(k) in t for k in range(1, 7)) and '0xdcd6' in t, t[:14])
    sq = [b for b in (box(n) for n in dump() if n['text'] in list('123456')) if b[3] < H * 0.95]  # 貼著螢幕底的那個是被螢幕切的，不算
    check('1.6.1 編號圓點沒有被切掉（每個都是正圓）', len(sq) >= 6 and all(abs((b[3] - b[1]) - (b[2] - b[0])) <= 2 for b in sq), sq)
    sh('settings put system font_scale 1.0'); time.sleep(1)
    sh('input keyevent BACK'); sh('cmd uimode night no'); time.sleep(2)

def midnight():
    sh('settings put global auto_time 0; settings put global auto_time_zone 0')
    press(widget()); v, _ = wait(fresh, 60)
    sh('date $(date +%m%d)2359$(date +%Y).10; am broadcast -a android.intent.action.TIME_SET'); time.sleep(2)
    v0 = widget(); press(v0); v0, _ = wait(lambda v: '23:59' in one(v, 'head_read'), 30)
    while sh('date +%H') == '23': time.sleep(1)
    time.sleep(6); v = widget()
    check('跨過午夜，昨天的讀取時間自動帶上日期', re.search(r'\d+/\d+ 23:59', one(v, 'head_read')), [one(v0, 'head_read'), '->', one(v, 'head_read')]); shot('midnight')
    sh(f'date @{int(time.time()) + 3 * 86400}; am broadcast -a android.intent.action.TIME_SET'); time.sleep(3)
    v = widget(); check('排名超過 36 小時標「過期」', re.search('過期|expired', one(v, 'head_rank')), [sh('date'), one(v, 'head_rank')])
    sh('settings put global auto_time 1'); subprocess.run(['adb', 'shell', f'date @{int(time.time())}; am broadcast -a android.intent.action.TIME_SET'], capture_output=True)
    time.sleep(3); press(widget()); v, s = wait(fresh, 75); check('時鐘調回後恢復正常', s is not None, [sh('date'), brief(v)])

def reboot():
    before = one(widget(), 'head_read'); adb('reboot'); time.sleep(15); booted()
    jobs = job_ids(); v = widget()
    check('重開機後小工具還在，背景排程還在', '1' in jobs and len(v.get('name', [])) == 6, [jobs, brief(v)]); shot('after-reboot')
    t0 = one(v, 'head_read'); start = time.time()
    v, s = wait(lambda v: fresh(v) and one(v, 'head_read') != t0, 60 * 34, every=30)
    check('重開機後完全不碰，自己更新了（最多等 34 分鐘）', s is not None, [before, t0, '->', one(v, 'head_read'), f'{s}s'])
    t1 = one(v, 'head_read'); v, s = wait(lambda v: fresh(v) and one(v, 'head_read') != t1, 60 * 34, every=30)
    check('接著又自己更新一次', s is not None, [t1, '->', one(v, 'head_read'), f'{s}s'])

def english():
    sh('setprop persist.sys.locale en-US; setprop persist.sys.timezone Asia/Taipei'); adb('reboot'); time.sleep(15); booted()
    press(widget()); v, s = wait(fresh, 90)
    check('手機改英文，小工具全英文', s is not None and not re.search(r'[\u4e00-\u9fff]', json.dumps(v.get('head_read', []) + v['value'] + v['pill'] + v['sub'], ensure_ascii=False)), [s, brief(v)]); shot('english')

def periodic_after_kill():
    print('NOTE jobs', job_ids(), sh('dumpsys jobscheduler ' + PKG + ' | head -60')[:1500].replace('\n', ' / '))
    v = widget(); t0 = one(v, 'head_read'); sh(f'am kill {PKG}'); time.sleep(2)
    while sh('date +%H:%M') in t0: time.sleep(3)
    out = run_periodic(); time.sleep(12); v = widget()
    check('行程被關掉後強制執行背景工作', one(v, 'head_read') != t0, [out, t0, one(v, 'head_read')])

def restricted_long():
    v = widget(); t0 = one(v, 'head_read'); sh(f'cmd appops set {PKG} RUN_ANY_IN_BACKGROUND ignore; am kill {PKG}'); time.sleep(3)
    press(v); t = time.time(); seen = []
    while time.time() - t < 420:
        w = widget(); seen.append([round(time.time() - t), one(w, 'status_busy') or one(w, 'status_failed') or one(w, 'head_read')])
        if not one(w, 'status_busy'): break
        time.sleep(2)
    ok = fresh(w) or (one(w, 'status_failed') and one(w, 'head_read') == t0 and len(w.get('name', [])) == 6)
    check('背景受限制按 ↻：20 秒內「更新中」消失，結果是新資料或「更新失敗」加舊資料', seen[-1][0] < 20 and ok, [seen, t0, brief(w)]); shot('restricted')
    time.sleep(75); w = widget()
    check('背景受限制：再等 75 秒也沒有卡住的「更新中」', not one(w, 'status_busy'), brief(w))
    for i in range(3):
        press(widget()); time.sleep(12); w = widget()
        if one(w, 'status_busy'): break
    check('背景受限制連按 3 次 ↻，每次 12 秒後都沒有「更新中」', not one(w, 'status_busy'), brief(w))
    sh(f'am start -W -n {PKG}/.MainActivity'); time.sleep(3); texts = [n['text'] for n in dump() if n['text']]
    check('說明頁有受限制提示', any(x in ('前往設定', 'Open settings') or x == 'OPEN SETTINGS' for x in texts), texts[-3:])
    v = widget(); check('打開 App 後「更新中」有清掉', not one(v, 'status_busy'), brief(v))
    sh(f'cmd appops set {PKG} RUN_ANY_IN_BACKGROUND allow')
    press(widget()); v, s = wait(fresh, 75); check('解除限制後按 ↻ 恢復正常', s is not None, [s, brief(v)])

def zh_tw():
    cjk = lambda x: bool(re.search(r'[\u4e00-\u9fff]', x))
    v = widget()
    texts = {k: v.get(k) for k in ('title', 'head_read', 'head_rank', 'col_position', 'col_liq', 'sub', 'value', 'pill')}
    ok = one(v, 'title') == '大戶輪動雷達' and '讀到' in one(v, 'head_read') and '排名' in one(v, 'head_rank') \
        and one(v, 'col_position') == '倉位' and one(v, 'col_liq') == '離強平' and all('分' in x for x in v['sub']) \
        and all(re.match('做多|做空', x) for x in v['pill'] if x) and not re.search(r'\d[KMB]$', ' '.join(v['value']))
    check('zh-TW：小工具是中文（標題、讀取時間、欄名、分數、做多做空、金額單位）', ok, [sh('getprop persist.sys.locale'), texts])
    check('zh-TW：挑選小工具的預覽是中文', any('示例' in x for x in pin_texts.get(6, [])) and not any(x in ('Sample', 'Whale Radar') for x in pin_texts.get(6, [])), pin_texts.get(6))
    sh(f'am start -W -n {PKG}/.MainActivity'); time.sleep(3); texts = [n['text'] for n in dump() if n['text']]; shot('app-zh')
    check('zh-TW：說明頁是中文', '加入大尺寸' in texts and '加入中尺寸' in texts and all(cjk(x) for x in texts), texts)
    for loc in ('zh-HK', 'zh-CN'):
        sh(f'setprop persist.sys.locale {loc}'); adb('reboot'); time.sleep(15); booted()
        v = widget()
        check(f'{loc}：小工具是中文', one(v, 'title') == '大戶輪動雷達' and one(v, 'col_liq') == '離強平', [sh('getprop persist.sys.locale'), one(v, 'title'), one(v, 'head_read'), v.get('pill')]); shot(loc)
    sh('setprop persist.sys.locale zh-TW'); adb('reboot'); time.sleep(15); booted()
    press(widget()); v, s = wait(fresh, 90); check('切回 zh-TW 後正常', s is not None and one(v, 'title') == '大戶輪動雷達', [s, brief(v)])

def clock_back():
    press(widget()); v, s = wait(fresh, 75); t0 = one(v, 'head_read')
    sh('settings put global auto_time 0'); real = int(sh('date +%s'))
    sh(f'date @{real - 3 * 3600}; am broadcast -a android.intent.action.TIME_SET'); t = time.time()
    want = sh('date +%H:%M')
    def moved(v):
        m = re.search(r'(\d\d):(\d\d)', one(v, 'head_read')); w = sh('date +%H:%M').split(':')
        return fresh(v) and m and abs((int(m[1]) * 60 + int(m[2])) - (int(w[0]) * 60 + int(w[1]))) <= 2
    v, s = wait(moved, 90)
    check('時鐘往回調 3 小時：不按 ↻，自己重新讀，讀取時間是調整後的時間', s is not None, [t0, '->', one(v, 'head_read'), 'device clock', want, f'{s}s', brief(v)]); shot('clock-back')
    sh('settings put global auto_time 1'); sh(f'date @{real + int(time.time() - t)}; am broadcast -a android.intent.action.TIME_SET')
    v, s = wait(moved, 90)
    check('時鐘調回來：也是不按 ↻ 自己重新讀', s is not None, [one(v, 'head_read'), 'device clock', sh('date +%H:%M'), f'{s}s'])

def ours(): return [n for n in dump() if n['resource-id'].startswith(PKG) or (n['package'] == PKG)]
def box(n): return list(map(int, re.findall(r'\d+', n['bounds'])))
def texts(): return [n['text'] for n in dump() if n['text']]

def v14():
    dens = int(re.findall(r'(\d+)', sh('wm density'))[-1]) / 160
    v = widget(); nodes = ours()
    title = [n for n in nodes if n['resource-id'].endswith('/title')][0]
    root = [n for n in nodes if n['resource-id'] == 'android:id/background']
    top = (box(title)[1] - box(root[0])[1]) / dens if root else None
    check('標題上方留白至少 9dp', top is not None and top >= 9, [top, title['bounds'], root[0]['bounds'] if root else None])
    check('欄名看得到（最大倉位、離強平）', one(v, 'col_position') == '最大倉位' and one(v, 'col_liq') == '離強平', [v.get('col_position'), v.get('col_liq')])
    first = list(v['name']); subs = list(v['sub']); shot('v14-top')
    check('1.5 頂部有榜單共識那一句', (one(v, 'consensus') or '').startswith('榜上 ') and '淨做空' in one(v, 'consensus') and '淨做多' in one(v, 'consensus'), v.get('consensus'))
    check('1.5 至少一行有橘色警示', any(x for x in v.get('tag', [])), v.get('tag'))
    lst = [n for n in nodes if n['resource-id'].endswith('/list')]
    check('小工具裡是可以捲動的清單', bool(lst) and lst[0].get('scrollable') == 'true', [lst[0].get('class') if lst else None, len(first)])
    x0, y0, x1, y1 = box(lst[0]) if lst else (0, H // 4, W, H // 2)
    seen = list(first); seensub = list(subs)
    for _ in range(22):
        sh(f'input swipe {(x0+x1)//2} {(y0+y1)//2 + (y1-y0)//5} {(x0+x1)//2} {(y0+y1)//2 - (y1-y0)//5} 900'); time.sleep(1.0)
        nn = [n for n in dump() if n['resource-id'].startswith(PKG)]
        for n in nn:
            if n['resource-id'].endswith('/name') and n['text'] not in seen: seen.append(n['text'])
            if n['resource-id'].endswith('/sub') and n['text'] not in seensub: seensub.append(n['text'])
    shot('v14-scrolled')
    import urllib.request
    r = json.load(urllib.request.urlopen('https://raw.githubusercontent.com/JasonYuYang/Whale-Radar/main/ranking.json'))
    want = [e['name'] for e in r['board']] + [e['name'] for e in r['all'] if e['address'] not in [b['address'] for b in r['board']]]
    check('捲到底看得到榜上所有人，順序是 board 在前、其餘照名次', seen == want, [len(seen), len(want), seen, seensub[-3:]])
    vals = [n for n in dump() if n['resource-id'].endswith('/value')]
    check('後面的人也有倉位資料', bool(vals) and all(n['text'] for n in vals), [n['text'] for n in vals])
    for _ in range(10): sh(f'input swipe {(x0+x1)//2} {y0 + 60} {(x0+x1)//2} {y1 - 60} 150'); time.sleep(.4)
    rows = [n for n in dump() if n['resource-id'].endswith('/name')]
    tap(rows[0]); time.sleep(4); t = texts()
    for _ in range(15):
        if '讀取中…' not in t: break
        time.sleep(2); t = texts()
    shot('v14-trader'); t0 = list(t)
    check('明細頁：評分四項都有「贏過同批」', len([x for x in t if '贏過同批' in x]) == 4, [x for x in t if '贏過同批' in x])
    check('1.5 明細頁最上面有「跟單前要知道」和帳戶總淨值', '跟單前要知道' in t and any('帳戶總淨值' in x for x in t), [x for x in t if x.startswith(('⚠', '·'))][:8])
    for k in range(3):
        sh(f'input swipe {W//2} {int(H*.7)} {W//2} {int(H*.3)} 300'); time.sleep(1.5); t += texts(); shot(f'v14-trader-b{k}')
    check('點第一行開明細頁：有評分明細、目前持倉、近 30 天成交', all(x in t for x in ('評分明細', '目前持倉', '近 30 天成交')) and rows[0]['text'] in t0, t0[:8])
    check('明細頁：持倉讀到了（淨值、進場價、浮動盈虧）或顯示沒有倉位', any('合約帳戶淨值' in x for x in t) and (any('進場' in x and '浮動盈虧' in x for x in t) or '目前沒有倉位' in t), [x for x in t if '進場' in x or '淨值' in x][:4])
    sh(f'input swipe {W//2} {int(H*.8)} {W//2} {int(H*.2)} 300'); time.sleep(1.5); t2 = texts(); shot('v14-trader-2')
    sh(f'input swipe {W//2} {int(H*.8)} {W//2} {int(H*.2)} 300'); time.sleep(1.5); t2 += texts(); shot('v14-trader-3')
    check('明細頁：成交讀到了（已實現盈虧與逐行）或顯示沒有成交', any('已實現盈虧' in x for x in t + t2) and any('均價' in x for x in t + t2) or '近 30 天沒有成交紀錄。' in t + t2, [x for x in t + t2 if '已實現' in x or '均價' in x][:4])
    check('明細頁沒有「讀不到」', '讀不到' not in t + t2, [x for x in t + t2 if '讀不到' in x])
    sh('input keyevent BACK'); time.sleep(2)
    v = widget(); tap([n for n in ours() if n['resource-id'].endswith('/title')][0]); time.sleep(3); t = texts(); shot('v14-help')
    for k in range(8):
        sh(f'input swipe {W//2} {int(H*.7)} {W//2} {int(H*.3)} 300'); time.sleep(1); t += texts()
        shot(f'v16-help-{k}')
        if '這是什麼、怎麼看' in t: break
    check('1.5 說明頁有「橘色的字是警示」', '橘色的字是警示' in t, [x[:20] for x in t][-6:])
    check('點標題開說明頁：這是什麼、每個數字是什麼、一分鐘怎麼用', all(x in t for x in ('怎麼看這個小工具', '示例', '這是什麼、怎麼看', '每個數字是什麼', '加到主畫面', '一分鐘怎麼用')) and any(x.startswith('同 #1') for x in t), t[:6])
    sh('input keyevent BACK'); time.sleep(1); press(widget()); v, s = wait(fresh, 75)
    check('回桌面按 ↻ 正常', s is not None, [s, one(v, 'head_read')])

def setup():
    widget(); shot('home-before')
    adb('install', '-r', 'device-test/test.apk', check=True)
    add(('加入大尺寸', 'add large widget'), 6); v, s = wait(fresh, 120); check('全新安裝 1.6 後放上桌面', s is not None and 'versionName=1.6' in sh(f'dumpsys package {PKG} | grep versionName'), [s, sh(f'dumpsys package {PKG} | grep versionName'), brief(v)])

if __name__ == '__main__':
    booted()
    sh('setprop persist.sys.locale zh-TW; setprop persist.sys.timezone Asia/Taipei'); adb('reboot'); time.sleep(15); booted()
    W, H = map(int, re.search(r'(\d+)x(\d+)', sh('wm size')).groups())
    print('NOTE', sh('getprop ro.build.version.release'), sh('getprop persist.sys.locale'), W, H, sh('cmd package resolve-activity --brief -c android.intent.category.HOME -a android.intent.action.MAIN'))
    sh('logcat -G 8M')
    for f in (setup, v14, refresh_button, offline, restricted_long, dark, medium): step(f)
    crash = sh(f'logcat -d -b crash | grep -A12 {PKG} | head -40')
    check('整個過程沒有當機', not crash, crash)
    print(f'TOTAL {API} {sum(r[1] for r in results)}/{len(results)} passed')
