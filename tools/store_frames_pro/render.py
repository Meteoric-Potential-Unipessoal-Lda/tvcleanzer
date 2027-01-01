"""Store pictures of TVCleanzer Pro: python3 render.py <raw dir> <tv dir> <out dir>.
raw: <lang>_{copies,apply,scan,remote}.png (1320x2868), tv: tv_<lang>.png (1920x1080)."""
import sys, os, base64
from playwright.sync_api import sync_playwright
RAW, TV, OUT = sys.argv[1:4]
ROOT = os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
CAP = {
 '1_tv': {'ru': ('Телевизор,<br>каким он должен быть', 'Большая картинка, спокойный фон, ничего лишнего'), 'en': ('Your TV,<br>the way it should be', 'Large artwork, a calm background, nothing extra')},
 '2_copies': {'ru': ('Вечер. Дети. Дача.<br>В одно нажатие', 'Все настройки лаунчера под одним именем'), 'en': ('Evening. Kids. Cabin.<br>One tap', 'All launcher settings under one name')},
 '3_look': {'ru': ('Премиум-вид<br>без долгой настройки', 'Прежний вид сохраняется и возвращается сразу'), 'en': ('The premium look,<br>no fiddling', 'Your previous setup is saved and comes right back')},
 '4_scan': {'ru': ('Уберёт слежку<br>и рекламные службы', 'Сверка с 472 проверенными списками, всё можно вернуть'), 'en': ('Removes tracking<br>and ad services', 'Checked against 472 tested lists, everything can be undone')},
 '5_remote': {'ru': ('Пульт, который<br>не теряется', 'Кнопки, панель и мышь по Wi-Fi'), 'en': ('A remote<br>you never lose', 'Buttons, touchpad and mouse over Wi-Fi')},
}
SRC = {'2_copies': 'copies', '3_look': 'apply', '4_scan': 'scan', '5_remote': 'remote'}
uri = lambda p, m='image/png': f'data:{m};base64,' + base64.b64encode(open(p, 'rb').read()).decode()
font = lambda w: uri(f'{ROOT}/assets/fonts/Inter-{w}.ttf', 'font/ttf')
CSS = f"""@font-face{{font-family:I;font-weight:800;src:url({font(800)})}}@font-face{{font-family:I;font-weight:500;src:url({font(500)})}}
*{{box-sizing:border-box;margin:0}}body{{background:#08090C;font-family:I;color:#F4F2EE;width:var(--w);height:var(--h);overflow:hidden;position:relative}}
.g{{position:absolute;inset:0;background:radial-gradient(70% 38% at 50% 0,rgba(227,196,141,.20),transparent),radial-gradient(60% 30% at 50% 100%,rgba(227,196,141,.08),transparent)}}
.c{{position:absolute;top:calc(6*var(--u));left:calc(5*var(--u));right:calc(5*var(--u));text-align:center}}
h1{{font-weight:800;font-size:calc(7.4*var(--u));line-height:1.08;letter-spacing:-.03em}}p{{margin-top:calc(2.6*var(--u));font-weight:500;font-size:calc(3.3*var(--u));line-height:1.35;color:#ABAEB8}}
.ph{{position:absolute;left:50%;transform:translateX(-50%);top:calc(var(--pt)*var(--u));width:calc(var(--pw)*var(--u));border-radius:calc(9*var(--u));padding:calc(1.4*var(--u));background:linear-gradient(160deg,#4a4438,#1b1c21 40%,#2a2824);box-shadow:0 calc(4*var(--u)) calc(14*var(--u)) #000}}
.ph img{{display:block;width:100%;border-radius:calc(7.6*var(--u))}}
.isl{{position:absolute;left:50%;transform:translateX(-50%);top:calc(3.2*var(--u));width:27%;height:calc(4.6*var(--u));border-radius:99px;background:#000}}
.tv{{position:absolute;left:50%;transform:translateX(-50%);border-radius:calc(1.6*var(--u));padding:calc(1*var(--u));background:#1b1c21;box-shadow:0 0 calc(22*var(--u)) rgba(200,80,160,.28),0 calc(4*var(--u)) calc(12*var(--u)) #000}}.tv img{{display:block;width:100%;border-radius:calc(.8*var(--u))}}
.leg{{position:absolute;left:50%;transform:translateX(-50%);height:calc(.9*var(--u));border-radius:9px;background:#2a2824}}"""
def page(w, h, body, **v):
    vs = ';'.join(f'--{k}:{x}' for k, x in {'w': f'{w}px', 'h': f'{h}px', 'u': f'{w/100}px', **v}.items())
    return f'<!doctype html><meta charset=utf-8><style>:root{{{vs}}}{CSS}</style><div class=g></div>{body}'
with sync_playwright() as p:
    b = p.chromium.launch()
    def snap(html, w, h, path):
        os.makedirs(os.path.dirname(path), exist_ok=True)
        pg = b.new_page(viewport={'width': w, 'height': h}); pg.set_content(html); pg.evaluate('document.fonts.ready'); pg.wait_for_timeout(150)
        pg.screenshot(path=path, type='jpeg', quality=94) if path.endswith('jpg') else pg.screenshot(path=path); pg.close()
    for lang in ('ru', 'en'):
        tv = uri(f'{TV}/tv_{lang}.png')
        for store, (w, h, pt, pw) in {'apple': (1320, 2868, 42, 78), 'play': (1080, 1920, 37, 68)}.items():
            for k, c in CAP.items():
                t, s = c[lang]
                cap = f'<div class=c><h1>{t}</h1><p>{s}</p></div>'
                if k == '1_tv':
                    top = h / w * 100 * .40
                    body = cap + f'<div class=tv style="top:calc({top}*var(--u));width:calc(94*var(--u))"><img src="{tv}"></div><div class=leg style="top:calc({top+54.6}*var(--u));width:calc(34*var(--u))"></div>'
                else:
                    body = cap + f'<div class=ph><img src="{uri(f"{RAW}/{lang}_{SRC[k]}.png")}"><div class=isl></div></div>'
                snap(page(w, h, body, pt=pt, pw=pw), w, h, f'{OUT}/{store}/{lang}/{k}.jpg')
        t = {'ru': 'Премиум-лаунчер<br>для Android TV', 'en': 'A premium launcher<br>for Android TV'}[lang]
        icon = uri(f'{ROOT}/assets/icon/icon_pro.png')
        body = f'<div style="position:absolute;left:52px;top:120px;width:420px"><img src="{icon}" style="width:84px;border-radius:20px"><h1 style="font-size:40px;margin-top:26px">TVCleanzer <span style="color:#E3C48D">Pro</span></h1><p style="font-size:25px;margin-top:14px">{t}</p></div><div class=tv style="left:auto;right:-60px;top:84px;width:600px;transform:none"><img src="{tv}"></div>'
        snap(page(1024, 500, body), 1024, 500, f'{OUT}/play/{lang}/feature.jpg')
    b.close()
