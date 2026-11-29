#!/usr/bin/env python3
"""Обои HSCar в стиле экрана загрузки: тёмные и светлые (1920×1080, шрифт Inter, SIL OFL 1.1).
Кладутся в ресурсы лаунчера: res/drawable-nodpi/wallpaper_dark.png и wallpaper_light.png.
HSCar ставит их системными обоями и меняет вместе с темой (видны на экранах настройки виджетов
и в полупрозрачных окнах других приложений)."""
import os, sys
from PIL import Image, ImageDraw, ImageFont

W, H = 1920, 1080
INTER_DIR = os.environ.get("INTER_DIR", "/Applications/Android Studio.app/Contents/jbr/Contents/Home/lib/fonts")
OUT = sys.argv[1] if len(sys.argv) > 1 else os.path.join(os.path.dirname(__file__), "..",
        "LiteLauncher", "app", "src", "main", "res", "drawable-nodpi")

def font(name, size):
    return ImageFont.truetype(os.path.join(INTER_DIR, "Inter-" + name + ".otf"), size)

# Цвета — как фон главной и текст в темах HSCar (Theme.DEF_DARK / DEF_LIGHT) и на экране загрузки.
THEMES = {
    "dark":  dict(bg=(11, 11, 15),    title=(214, 217, 223), sub=(150, 155, 164)),
    "light": dict(bg=(217, 220, 226), title=(51, 54, 61),    sub=(118, 122, 130)),
}

def mix(a, b, k): return tuple(int(x * k + y * (1 - k)) for x, y in zip(a, b))

def render(c):
    im = Image.new("RGB", (W, H), c["bg"])
    d = ImageDraw.Draw(im)
    bold, light, sub = font("SemiBold", 112), font("Regular", 112), font("Regular", 30)
    a, b = "HSCar", " Launcher"
    wa, wb = d.textlength(a, font=bold), d.textlength(b, font=light)
    x = (W - wa - wb) / 2
    asc, desc = bold.getmetrics()
    y = H / 2 - (asc + desc) / 2 - 20
    d.text((x, y), a, font=bold, fill=c["title"])
    d.text((x + wa, y), b, font=light, fill=mix(c["title"], c["bg"], 0.86))
    s = "Designed by Andrey Sazonov"
    d.text(((W - d.textlength(s, font=sub)) / 2, H - 96), s, font=sub, fill=c["sub"])
    return im

os.makedirs(OUT, exist_ok=True)
for name, c in THEMES.items():
    p = os.path.join(OUT, f"wallpaper_{name}.png")
    render(c).save(p, optimize=True)
    print(p, os.path.getsize(p), "байт")
