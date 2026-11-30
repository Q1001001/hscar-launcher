#!/usr/bin/env python3
"""Экран загрузки HSCar Launcher → bootanimation.zip (1920×1080, без сжатия, как требует прошивка).

part0 — плавное проявление надписей (играется один раз), part1 — финальный кадр до конца загрузки.
Установка: adb push bootanimation.zip /data/bootanimation.zip  (прошивка читает /data раньше /system).
Откат: adb shell rm /data/bootanimation.zip
"""
import os, sys, zipfile, io
from PIL import Image, ImageDraw, ImageFont

W, H, FPS = 1920, 1080, 30
FADE = 30                                   # 1 с проявления
TITLE_COLOR = (214, 217, 223)               # светлый, но не ярко-белый
SUB_COLOR = (150, 155, 164)
# Шрифт Inter (SIL OFL 1.1, https://rsms.me/inter) — свободная лицензия, можно в логотипе и экране загрузки.
# Путь: переменная INTER_DIR или шрифты из Android Studio (JBR).
INTER_DIR = os.environ.get("INTER_DIR", "/Applications/Android Studio.app/Contents/jbr/Contents/Home/lib/fonts")

def font(name, size):
    path = os.path.join(INTER_DIR, "Inter-" + name.replace(" ", "") + ".otf")
    if not os.path.exists(path):
        raise SystemExit("нет шрифта " + path + " — укажите папку с Inter в INTER_DIR")
    return ImageFont.truetype(path, size)

bold, light, sub = font("SemiBold", 112), font("Regular", 112), font("Regular", 30)

def frame(alpha):
    im = Image.new("RGB", (W, H), (0, 0, 0))
    d = ImageDraw.Draw(im)
    a, b = "HSCar", " Launcher"
    wa, wb = d.textlength(a, font=bold), d.textlength(b, font=light)
    x = (W - wa - wb) / 2
    asc, desc = bold.getmetrics()
    y = H / 2 - (asc + desc) / 2 - 20
    k = lambda c: tuple(int(v * alpha) for v in c)
    d.text((x, y), a, font=bold, fill=k(TITLE_COLOR))
    d.text((x + wa, y), b, font=light, fill=k(tuple(int(v * 0.86) for v in TITLE_COLOR)))
    s = "Designed by Andrey Sazonov"
    ws = d.textlength(s, font=sub)
    d.text(((W - ws) / 2, H - 96), s, font=sub, fill=k(SUB_COLOR))
    return im

out = sys.argv[1] if len(sys.argv) > 1 else "bootanimation.zip"
with zipfile.ZipFile(out, "w", zipfile.ZIP_STORED) as z:
    z.writestr("desc.txt", f"{W} {H} {FPS}\np 1 0 part0\np 0 0 part1\n")
    for i in range(FADE):
        t = (i + 1) / FADE
        buf = io.BytesIO(); frame(t * t * (3 - 2 * t)).save(buf, "PNG", optimize=True)
        z.writestr(f"part0/{i:03d}.png", buf.getvalue())
    buf = io.BytesIO(); last = frame(1.0); last.save(buf, "PNG", optimize=True)
    z.writestr("part1/000.png", buf.getvalue())
    last.save(os.path.splitext(out)[0] + "_preview.png")
# Тот же кадр — заставка главной HSCar до разблокировки хранилища (вместо «Запуск телефона…» прошивки).
SPLASH = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "LiteLauncher/app/src/main/res/drawable-nodpi/boot_splash.png")
if os.path.isdir(os.path.dirname(SPLASH)): last.save(SPLASH, "PNG", optimize=True)
print(out, os.path.getsize(out), "байт")
