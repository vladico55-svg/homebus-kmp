"""Проходит программу в эмуляторе как человек: открыть, указать дом, найти маршрут, поехать.
Нажимает по надписям на экране, на каждом шаге делает снимок. Падение или пустой экран — ошибка."""
import subprocess, time, re, os, sys, html
PKG = 'com.vladico.homebus.kmp'
OUT = 'device-out'; os.makedirs(OUT, exist_ok=True)
n = 0
def adb(*a, binary=False, timeout=60):
    r = subprocess.run(['adb', *a], capture_output=True, timeout=timeout)
    return r.stdout if binary else r.stdout.decode(errors='replace')
def shot(name):
    global n; n += 1
    open(f'{OUT}/{n:02d}-{name}.png', 'wb').write(adb('exec-out', 'screencap', '-p', binary=True))
def nodes():
    for _ in range(4):
        adb('shell', 'uiautomator', 'dump', '/sdcard/ui.xml')
        x = adb('exec-out', 'cat', '/sdcard/ui.xml')
        if '<hierarchy' in x: break
        time.sleep(1)
    out = []
    for m in re.finditer(r'<node [^>]*>', x):
        t = m[0]; g = lambda k: html.unescape(re.search(k + r'="([^"]*)"', t)[1])
        b = list(map(int, re.findall(r'\d+', g('bounds'))))
        out.append((g('text') or g('content-desc'), b))
    return out
def find(text, wait=25):
    end = time.time() + wait
    while time.time() < end:
        seen = nodes()
        # Окна самого эмулятора («Pixel Launcher не отвечает») закрываем, это не наша ошибка
        if any("isn't responding" in t and 'автобус' not in t for t, _ in seen):
            b = next(b for t, b in seen if t in ('Wait', 'Close app')); adb('shell', 'input', 'tap', str((b[0] + b[2]) // 2), str((b[1] + b[3]) // 2))
        for t, b in seen:
            if text.lower() in t.lower(): return b
        time.sleep(1)
    shot('НЕ-НАШЁЛ'); alive()
    print('На экране:', [t for t, _ in nodes() if t]); fail(f'нет надписи «{text}»')
def tap(text, wait=25):
    b = find(text, wait); adb('shell', 'input', 'tap', str((b[0] + b[2]) // 2), str((b[1] + b[3]) // 2)); print('нажал', text); time.sleep(1.5)
def fail(why):
    open(f'{OUT}/log.txt', 'w').write(adb('logcat', '-d')); print('ОШИБКА:', why); sys.exit(1)
def alive():
    crash = adb('logcat', '-d', '-b', 'crash')
    if PKG in crash or 'homebus' in crash: print(crash[-4000:]); fail('программа упала')
def geo(lat, lon): adb('emu', 'geo', 'fix', str(lon), str(lat))

adb('shell', 'settings', 'put', 'global', 'hide_error_dialogs', '1')
adb('shell', 'settings', 'put', 'global', 'auto_time_zone', '0')
time.sleep(25)
adb('shell', 'service', 'call', 'alarm', '3', 's16', 'Asia/Jerusalem')
adb('install', '-r', 'androidApp/build/outputs/apk/release/androidApp-release.apk', timeout=180)
geo(31.8867, 34.8045)
adb('logcat', '-c')
adb('shell', 'am', 'start', '-n', f'{PKG}/homebus.android.MainActivity')
find('Дорога домой', 120); shot('знакомство')
tap('Разрешить геолокацию')
for _ in range(2):
    time.sleep(2)
    for t, b in nodes():
        if t in ('While using the app', 'Allow', 'Only this time'):
            adb('shell', 'input', 'tap', str((b[0] + b[2]) // 2), str((b[1] + b[3]) // 2)); time.sleep(1.5); break
for _ in range(5): geo(31.8867, 34.8045); time.sleep(1)
find('Где твой дом'); shot('дом')
tap('Я сейчас дома')
find('Где работа'); shot('работа')
tap('Найти адрес'); time.sleep(2)
adb('shell', 'input', 'text', 'Holon'); time.sleep(3); shot('поиск-клавиатура'); find('Холон', 10)  # буквы не путаются, город найден
tap('Стереть')
tap('Указать на карте'); time.sleep(4); shot('точка-на-карте')
tap('Закрыть'); tap('Закрыть'); tap('Пропустить')
find('Домой'); time.sleep(12); shot('главный'); alive()
# Теперь человек в Бней-Браке и хочет домой
for i in range(6): geo(32.0935, 34.8245); time.sleep(1)
tap('Где я'); time.sleep(8); shot('главный-далеко')
tap('Домой')
find('В путь', 90); time.sleep(25); shot('маршрут'); alive()
LIVE = ('Вовремя', 'На старте', '+', '−')
print('Живые автобусы на экране:', [t for t, _ in nodes() if t == LIVE[0] or t == LIVE[1] or (t[:1] in LIVE[2:] and 'мин' in t)])
for t, b in nodes():
    if t.startswith(('Автобус', 'Трамвай')):
        adb('shell', 'input', 'tap', str((b[0] + b[2]) // 2), str((b[1] + b[3]) // 2)); time.sleep(4); shot('живой-автобус'); alive()
        adb('shell', 'input', 'keyevent', 'BACK'); time.sleep(1); break
tap('Следующий вариант'); time.sleep(3); shot('другой-вариант')
tap('Пешком'); time.sleep(3); shot('шаг'); adb('shell', 'input', 'keyevent', 'BACK'); time.sleep(1)
tap('В путь'); time.sleep(6); shot('в-пути'); alive()
find('Закончить поездку')
adb('shell', 'cmd', 'statusbar', 'expand-notifications'); time.sleep(2); shot('уведомление')
adb('shell', 'cmd', 'statusbar', 'collapse'); time.sleep(1)
adb('shell', 'cmd', 'uimode', 'night', 'yes'); time.sleep(5); shot('темная'); alive()
adb('shell', 'settings', 'put', 'system', 'font_scale', '1.5'); time.sleep(4); shot('крупный-шрифт'); alive()
tap('Закончить поездку'); find('Домой'); shot('конец'); alive()
mem = re.search(r'TOTAL PSS:\s+(\d+)', adb('shell', 'dumpsys', 'meminfo', PKG)); print('Память, МБ:', int(mem[1]) // 1024 if mem else '?')
open(f'{OUT}/log.txt', 'w').write(adb('logcat', '-d')); print('Прошёл весь путь')
