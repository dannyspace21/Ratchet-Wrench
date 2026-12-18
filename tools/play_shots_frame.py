#!/usr/bin/env python3
"""play_shots_frame.py — turns the app screens from PlayScreenshots.kt into Google Play phone screenshots: adds an Android
status bar (time, signal, Wi-Fi, battery) and the gesture bar, and makes each exactly 1080 x 1920 (9:16).
Usage: python3 tools/play_shots_frame.py <in-dir> <out-dir>"""
import sys
from pathlib import Path
from PIL import Image, ImageDraw, ImageFont

W, H = 1080, 1920
D = W / 411              # pixels per dp (the screens are 411 dp wide)
TOP = round(24 * D)      # status bar
BOT = round(16 * D)      # gesture bar
INK = (31, 31, 31)
FONT = "/usr/share/fonts/opentype/inter/Inter-Medium.otf"


def status_bar(img: Image.Image, bg) -> None:
    d = ImageDraw.Draw(img)
    d.rectangle([0, 0, W, TOP], fill=bg)
    f = ImageFont.truetype(FONT, round(14 * D))
    d.text((round(22 * D), TOP / 2), "9:41", font=f, fill=INK, anchor="lm")
    cy, s = TOP / 2, D
    x = W - round(20 * s)
    # battery
    bw, bh = 22 * s, 11 * s
    d.rounded_rectangle([x - bw, cy - bh / 2, x, cy + bh / 2], radius=2.5 * s, outline=INK, width=round(1.4 * s))
    d.rectangle([x, cy - 2.5 * s, x + 1.8 * s, cy + 2.5 * s], fill=INK)
    d.rounded_rectangle([x - bw + 2.2 * s, cy - bh / 2 + 2.2 * s, x - bw + 2.2 * s + (bw - 4.4 * s) * 0.8, cy + bh / 2 - 2.2 * s], radius=1 * s, fill=INK)
    x -= bw + 7 * s
    # signal (triangle)
    sz = 13 * s
    d.polygon([(x, cy + sz / 2), (x, cy - sz / 2), (x - sz, cy + sz / 2)], fill=INK)
    x -= sz + 7 * s
    # Wi-Fi (fan)
    r = 9 * s
    d.pieslice([x - 2 * r, cy - r + 2 * s, x, cy + r + 2 * s], start=225, end=315, fill=INK)


def gesture_bar(img: Image.Image, bg) -> None:
    d = ImageDraw.Draw(img)
    d.rectangle([0, H - BOT, W, H], fill=bg)
    pw, ph = 108 * D / 1.5, 4 * D
    d.rounded_rectangle([(W - pw) / 2, H - BOT / 2 - ph / 2, (W + pw) / 2, H - BOT / 2 + ph / 2], radius=ph / 2, fill=INK)


def frame(src: Path, dst: Path) -> None:
    app = Image.open(src).convert("RGB").resize((W, H - TOP - BOT), Image.LANCZOS)
    out = Image.new("RGB", (W, H))
    out.paste(app, (0, TOP))
    status_bar(out, app.getpixel((W // 2, 2)))
    gesture_bar(out, app.getpixel((W // 2, app.height - 2)))
    out.save(dst, optimize=True)


if __name__ == "__main__":
    a, b = Path(sys.argv[1]), Path(sys.argv[2])
    b.mkdir(parents=True, exist_ok=True)
    for p in sorted(a.glob("*.png")):
        frame(p, b / p.name)
        print(b / p.name)
