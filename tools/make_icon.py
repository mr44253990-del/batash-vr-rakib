#!/usr/bin/env python3
"""
বাতাস VR — original clean-room icon / logo generator (Team E).

Draws everything procedurally with PIL: deep blue-green gradient,
a white VR headset (rounded body, two lenses, head strap) and
mint wind swirls around it. No external artwork, no text in the icon.

Outputs (relative to repo root):
  app/src/main/res/mipmap-{mdpi,hdpi,xhdpi,xxhdpi,xxxhdpi}/ic_launcher.png
  app/src/main/res/mipmap-{...}/ic_launcher_round.png
  app/src/main/res/mipmap-anydpi-v26/ic_launcher.xml
  app/src/main/res/mipmap-anydpi-v26/ic_launcher_round.xml
  app/src/main/res/drawable/ic_launcher_background.xml
  app/src/main/res/drawable/ic_launcher_foreground.png   (432x432, adaptive)
  app/src/main/res/drawable/logo.png                     (1024x1024, in-app)

Run:  python3 tools/make_icon.py
"""
from __future__ import annotations

import functools
import math
import os
import subprocess
from pathlib import Path

from PIL import Image, ImageDraw, ImageFilter, ImageFont

ROOT = Path(__file__).resolve().parent.parent
RES = ROOT / "app" / "src" / "main" / "res"

# ---------------------------------------------------------------- palette
BG_TOP = (4, 47, 74)        # deep navy  #042F4A
BG_MID = (7, 90, 110)       # teal       #075A6E
BG_BOT = (13, 148, 120)     # emerald    #0D9478
MINT = (143, 245, 210)      # wind swirl
MINT_DEEP = (46, 230, 168)  # accent
WHITE = (255, 255, 255)
BODY_TOP = (255, 255, 255)
BODY_BOT = (199, 231, 226)
PANEL_TOP = (10, 46, 68)
PANEL_BOT = (13, 79, 94)
STRAP = (214, 242, 236)
STRAP_SIDE = (11, 85, 99)
INK = (6, 40, 58)

SS = 3  # supersampling factor for the 1024-unit design space


# ---------------------------------------------------------------- helpers
def _lerp(a, b, t):
    return tuple(int(round(a[i] + (b[i] - a[i]) * t)) for i in range(3))


def diagonal_gradient(w: int, h: int, c0=BG_TOP, c1=BG_MID, c2=BG_BOT) -> Image.Image:
    """Diagonal (top-left -> bottom-right) 3-stop gradient."""
    small = 256
    img = Image.new("RGB", (small, small))
    px = img.load()
    for y in range(small):
        for x in range(small):
            t = (x + y) / (2 * (small - 1))
            px[x, y] = _lerp(c0, c1, t * 2) if t < 0.5 else _lerp(c1, c2, (t - 0.5) * 2)
    return img.resize((w, h), Image.BICUBIC).convert("RGBA")


def vertical_gradient(w: int, h: int, c0, c1) -> Image.Image:
    img = Image.new("RGB", (1, 256))
    px = img.load()
    for y in range(256):
        px[0, y] = _lerp(c0, c1, y / 255)
    return img.resize((w, h), Image.BICUBIC).convert("RGBA")


def radial_disc(size: int, c_center, c_mid, c_edge) -> Image.Image:
    """Radial-gradient disc (for lenses), transparent outside the circle."""
    small = 256
    img = Image.new("RGBA", (small, small), (0, 0, 0, 0))
    px = img.load()
    c = (small - 1) / 2
    for y in range(small):
        for x in range(small):
            d = math.hypot(x - c, y - c) / c
            if d <= 1.0:
                col = _lerp(c_center, c_mid, d * 1.6) if d < 0.625 else _lerp(c_mid, c_edge, (d - 0.625) / 0.375)
                px[x, y] = col + (255,)
    return img.resize((size, size), Image.BICUBIC)


def rounded_mask(w: int, h: int, radius: int) -> Image.Image:
    m = Image.new("L", (w, h), 0)
    ImageDraw.Draw(m).rounded_rectangle([0, 0, w - 1, h - 1], radius, fill=255)
    return m


def cubic(p0, p1, p2, p3, steps=90):
    pts = []
    for i in range(steps + 1):
        t = i / steps
        u = 1 - t
        x = u**3 * p0[0] + 3 * u * u * t * p1[0] + 3 * u * t * t * p2[0] + t**3 * p3[0]
        y = u**3 * p0[1] + 3 * u * u * t * p1[1] + 3 * u * t * t * p2[1] + t**3 * p3[1]
        pts.append((x, y))
    return pts


def tapered_line(base: Image.Image, pts, max_width, rgb, alpha=220):
    """Draw a smooth line tapering to a point at both ends (wind stroke)."""
    overlay = Image.new("RGBA", base.size, (0, 0, 0, 0))
    d = ImageDraw.Draw(overlay)
    n = len(pts)
    for i in range(n - 1):
        t = i / (n - 1)
        w = max(1.0, max_width * math.sin(math.pi * min(1.0, 0.12 + 0.88 * t)) ** 0.7)
        # head (start) stays fairly thick, tail (end) tapers to a point
        w *= 1.0 - 0.85 * max(0.0, (t - 0.55) / 0.45) ** 2
        d.line([pts[i], pts[i + 1]], fill=rgb + (alpha,), width=int(round(w)))
        r = w / 2
        d.ellipse([pts[i][0] - r, pts[i][1] - r, pts[i][0] + r, pts[i][1] + r],
                  fill=rgb + (alpha,))
    base.alpha_composite(overlay)


def spiral(center, r0, r1, a0_deg, sweep_deg, steps=70):
    pts = []
    for i in range(steps + 1):
        t = i / steps
        a = math.radians(a0_deg + sweep_deg * t)
        r = r0 + (r1 - r0) * t
        pts.append((center[0] + r * math.cos(a), center[1] + r * math.sin(a)))
    return pts


# ---------------------------------------------------------------- fonts
_BENGALI_CANDIDATES = {
    True: [
        "/usr/share/fonts/truetype/noto/NotoSansBengali-Bold.ttf",
        "/usr/share/fonts/truetype/noto/NotoSansBengali-ExtraBold.ttf",
        "/usr/share/fonts/truetype/noto/NotoSerifBengali-Bold.ttf",
    ],
    False: [
        "/usr/share/fonts/truetype/noto/NotoSansBengali-Regular.ttf",
        "/usr/share/fonts/truetype/noto/NotoSansBengali-Medium.ttf",
        "/usr/share/fonts/truetype/noto/NotoSerifBengali-Regular.ttf",
    ],
}
_LATIN_CANDIDATES = {
    True: [
        "/usr/share/fonts/truetype/dejavu/DejaVuSans-Bold.ttf",
        "/usr/share/fonts/truetype/noto/NotoSans-Bold.ttf",
    ],
    False: [
        "/usr/share/fonts/truetype/dejavu/DejaVuSans.ttf",
        "/usr/share/fonts/truetype/noto/NotoSans-Regular.ttf",
    ],
}


def _fc_match(pattern: str):
    try:
        out = subprocess.run(["fc-match", "-f", "%{file}", pattern],
                             capture_output=True, text=True, timeout=10)
        p = out.stdout.strip()
        return p if p and os.path.exists(p) else None
    except Exception:
        return None


def bengali_font(size: int, bold: bool = True):
    """Return (font, path) or (None, None) if no Bengali font exists."""
    for p in _BENGALI_CANDIDATES[bold]:
        if os.path.exists(p):
            return ImageFont.truetype(p, size), p
    p = _fc_match("Noto Sans Bengali:bold" if bold else "Noto Sans Bengali")
    if p and "Bengali" in p:
        return ImageFont.truetype(p, size), p
    return None, None


def latin_font(size: int, bold: bool = True):
    for p in _LATIN_CANDIDATES[bold]:
        if os.path.exists(p):
            return ImageFont.truetype(p, size)
    p = _fc_match("DejaVu Sans:bold" if bold else "DejaVu Sans")
    return ImageFont.truetype(p, size) if p else ImageFont.load_default()


def draw_mixed(draw: ImageDraw.ImageDraw, cx: float, baseline_y: float, segments):
    """Draw [(text, font, fill), ...] centred at cx, sharing one baseline.

    Bengali and Latin are drawn with their own fonts so neither can turn
    into tofu boxes. Returns total width in px.
    """
    widths = [draw.textlength(t, font=f) for t, f, _ in segments]
    x = cx - sum(widths) / 2
    for (text, font, fill), w in zip(segments, widths):
        draw.text((x, baseline_y), text, font=font, fill=fill, anchor="ls")
        x += w
    return sum(widths)


# ---------------------------------------------------------------- motif
@functools.lru_cache(maxsize=8)
def draw_motif(size: int = 1024) -> Image.Image:
    """Headset + wind swirls on transparency, in a square canvas.

    Design space is 1024 units; the motif spans roughly x 60..964,
    y 150..760 so it stays readable when shrunk to 48 px.
    """
    S = SS
    W = 1024 * S
    img = Image.new("RGBA", (W, W), (0, 0, 0, 0))

    def P(x, y):
        return (x * S, y * S)

    def box(x0, y0, x1, y1):
        return [x0 * S, y0 * S, x1 * S, y1 * S]

    # ---- wind swirls (behind the headset) -------------------------------
    # upper-left swoosh ending in a curl
    tapered_line(img, cubic(P(70, 392), P(210, 268), P(420, 238), P(600, 300)),
                 30 * S, MINT, alpha=205)
    tapered_line(img, spiral(P(118, 452), 62 * S, 14 * S, -95, 300),
                 24 * S, MINT, alpha=190)
    # lower-right swoosh + curl
    tapered_line(img, cubic(P(954, 640), P(820, 756), P(600, 792), P(424, 728)),
                 30 * S, MINT, alpha=205)
    tapered_line(img, spiral(P(908, 578), 58 * S, 13 * S, 95, 300),
                 24 * S, (255, 255, 255), alpha=175)
    # short white streaks for speed
    tapered_line(img, cubic(P(96, 610), P(210, 648), P(300, 650), P(392, 622)),
                 17 * S, (255, 255, 255), alpha=150)
    tapered_line(img, cubic(P(928, 420), P(820, 382), P(728, 380), P(638, 406)),
                 17 * S, (255, 255, 255), alpha=150)
    # a few air particles
    d = ImageDraw.Draw(img)
    for (x, y, r, a) in [(238, 196, 13, 200), (792, 214, 10, 180), (866, 726, 12, 190),
                         (168, 724, 9, 170), (690, 158, 8, 160), (330, 820, 10, 150)]:
        d.ellipse(box(x - r, y - r, x + r, y + r), fill=MINT + (a,))

    # ---- soft shadow under the headset ----------------------------------
    shadow = Image.new("RGBA", (W, W), (0, 0, 0, 0))
    ImageDraw.Draw(shadow).ellipse(box(252, 618, 772, 712), fill=(2, 26, 40, 130))
    img.alpha_composite(shadow.filter(ImageFilter.GaussianBlur(26 * S)))

    # ---- head strap (band over the top, ends hidden behind body) --------
    d = ImageDraw.Draw(img)
    d.arc(box(272, 196, 752, 596), start=178, end=362, fill=STRAP + (255,), width=54 * S)
    d.arc(box(272, 196, 752, 596), start=178, end=362, fill=(255, 255, 255, 90), width=16 * S)

    # ---- side straps -----------------------------------------------------
    d.rounded_rectangle(box(118, 452, 246, 578), 44 * S, fill=STRAP_SIDE + (255,))
    d.rounded_rectangle(box(778, 452, 906, 578), 44 * S, fill=STRAP_SIDE + (255,))
    d.rounded_rectangle(box(140, 486, 214, 544), 28 * S, fill=MINT_DEEP + (255,))
    d.rounded_rectangle(box(810, 486, 884, 544), 28 * S, fill=MINT_DEEP + (255,))

    # ---- headset body (own layer so the nose notch can be punched) ------
    body = Image.new("RGBA", (W, W), (0, 0, 0, 0))
    grad = vertical_gradient(600 * S, 282 * S, BODY_TOP, BODY_BOT)
    grad.putalpha(rounded_mask(600 * S, 282 * S, 112 * S))
    body.alpha_composite(grad, (212 * S, 370 * S))
    bd = ImageDraw.Draw(body)
    bd.rounded_rectangle(box(212, 370, 812, 652), 112 * S, outline=INK + (255,), width=9 * S)
    # glossy highlight along the top of the shell
    hl = Image.new("RGBA", (W, W), (0, 0, 0, 0))
    ImageDraw.Draw(hl).rounded_rectangle(box(262, 392, 762, 452), 30 * S,
                                         fill=(255, 255, 255, 110))
    body.alpha_composite(hl.filter(ImageFilter.GaussianBlur(14 * S)))

    # front dark panel
    panel = vertical_gradient(520 * S, 202 * S, PANEL_TOP, PANEL_BOT)
    panel.putalpha(rounded_mask(520 * S, 202 * S, 86 * S))
    body.alpha_composite(panel, (252 * S, 410 * S))
    bd = ImageDraw.Draw(body)
    bd.rounded_rectangle(box(252, 410, 772, 612), 86 * S,
                         outline=(127, 231, 210, 255), width=6 * S)

    # lenses
    for cx in (392, 632):
        disc = radial_disc(164 * S, (191, 247, 255), (20, 153, 184), (6, 59, 92))
        body.alpha_composite(disc, ((cx - 82) * S, (511 - 82) * S))
        bd.ellipse(box(cx - 82, 429, cx + 82, 593), outline=MINT + (255,), width=11 * S)
        bd.ellipse(box(cx - 46, 465, cx + 46, 557), outline=(255, 255, 255, 70), width=5 * S)
        # specular highlights
        bd.ellipse(box(cx - 44, 452, cx - 8, 488), fill=(255, 255, 255, 235))
        bd.ellipse(box(cx + 22, 534, cx + 40, 552), fill=(255, 255, 255, 150))

    # bridge + top accent pill + sensor dot
    bd.rounded_rectangle(box(486, 486, 538, 536), 22 * S, fill=(127, 231, 210, 255))
    bd.rounded_rectangle(box(462, 382, 562, 406), 12 * S, fill=MINT_DEEP + (255,))
    bd.ellipse(box(503, 620, 521, 638), fill=INK + (160,))

    # nose notch: punch a circle out of the bottom-centre of the body
    alpha = body.split()[3]
    ImageDraw.Draw(alpha).ellipse(box(512 - 60, 652 - 60, 512 + 60, 652 + 60), fill=0)
    body.putalpha(alpha)
    # re-stroke the notch rim so the cut reads as a moulded edge
    bd = ImageDraw.Draw(body)
    bd.arc(box(512 - 60, 652 - 60, 512 + 60, 652 + 60), start=180, end=360,
           fill=INK + (255,), width=8 * S)

    img.alpha_composite(body)
    return img.resize((size, size), Image.LANCZOS)


@functools.lru_cache(maxsize=1)
def _icon_master() -> Image.Image:
    big = 1024
    img = diagonal_gradient(big, big)
    glow = Image.new("RGBA", (big, big), (0, 0, 0, 0))
    ImageDraw.Draw(glow).ellipse([172, 172, 852, 852], fill=(120, 240, 210, 70))
    img.alpha_composite(glow.filter(ImageFilter.GaussianBlur(90)))
    motif = draw_motif(big)
    # motif design space already leaves margins; scale up a touch to fill
    m = int(big * 1.04)
    img.alpha_composite(motif.resize((m, m), Image.LANCZOS), ((big - m) // 2, (big - m) // 2 - 8))
    return img


def icon_image(size: int, round_icon: bool = False) -> Image.Image:
    """Full-bleed launcher icon at `size` px (rounded-square or circle)."""
    big = 1024
    img = _icon_master().copy()
    # soft glow behind the headset
    if round_icon:
        mask = Image.new("L", (big, big), 0)
        ImageDraw.Draw(mask).ellipse([0, 0, big - 1, big - 1], fill=255)
    else:
        mask = rounded_mask(big, big, int(big * 0.225))
    img.putalpha(mask)
    return img.resize((size, size), Image.LANCZOS)


def foreground_image(size: int = 432) -> Image.Image:
    """Adaptive-icon foreground: transparent, motif inside the safe zone.

    Android crops adaptive icons to a shape and only guarantees the centre
    66dp of the 108dp canvas, so the motif is kept within ~64% width.
    """
    canvas = Image.new("RGBA", (size, size), (0, 0, 0, 0))
    motif_px = int(size * 0.70)  # motif art itself has ~12% internal margin
    motif = draw_motif(motif_px)
    canvas.alpha_composite(motif, ((size - motif_px) // 2, (size - motif_px) // 2))
    return canvas


def logo_image(size: int = 1024) -> Image.Image:
    """In-app logo: gradient badge + motif + 'বাতাস VR' (if a Bengali
    font is available; otherwise motif only — never broken text)."""
    img = diagonal_gradient(size, size)
    glow = Image.new("RGBA", (size, size), (0, 0, 0, 0))
    ImageDraw.Draw(glow).ellipse([120, 60, 904, 760], fill=(120, 240, 210, 66))
    img.alpha_composite(glow.filter(ImageFilter.GaussianBlur(100)))

    font_bn, font_path = bengali_font(150, bold=True)
    motif_px = 800 if font_bn else 920
    motif = draw_motif(motif_px)
    img.alpha_composite(motif, ((size - motif_px) // 2, 36 if font_bn else 52))

    if font_bn:
        d = ImageDraw.Draw(img)
        font_vr = latin_font(138, bold=True)
        # soft shadow, then the name
        draw_mixed(d, size / 2 + 3, 916 + 4,
                   [("বাতাস", font_bn, (3, 32, 48, 160)), (" VR", font_vr, (3, 32, 48, 160))])
        draw_mixed(d, size / 2, 916,
                   [("বাতাস", font_bn, WHITE + (255,)), (" VR", font_vr, MINT + (255,))])
        # mint underline swoosh
        tapered_line(img, cubic((352, 958), (460, 982), (564, 982), (672, 958)),
                     13, MINT_DEEP, alpha=235)

    img.putalpha(rounded_mask(size, size, int(size * 0.19)))
    return img


# ---------------------------------------------------------------- xml
ADAPTIVE_XML = """<?xml version="1.0" encoding="utf-8"?>
<!-- বাতাস VR adaptive icon (Team E, generated by tools/make_icon.py) -->
<adaptive-icon xmlns:android="http://schemas.android.com/apk/res/android">
    <background android:drawable="@drawable/ic_launcher_background" />
    <foreground android:drawable="@drawable/ic_launcher_foreground" />
</adaptive-icon>
"""

BACKGROUND_XML = """<?xml version="1.0" encoding="utf-8"?>
<!-- বাতাস VR adaptive-icon background: deep blue-green gradient.
     Matches the PNG launcher icons (tools/make_icon.py). -->
<shape xmlns:android="http://schemas.android.com/apk/res/android"
    android:shape="rectangle">
    <gradient
        android:type="linear"
        android:angle="315"
        android:startColor="#042F4A"
        android:centerColor="#075A6E"
        android:endColor="#0D9478" />
</shape>
"""

DENSITIES = {"mdpi": 48, "hdpi": 72, "xhdpi": 96, "xxhdpi": 144, "xxxhdpi": 192}


def main() -> None:
    written = []
    for density, px in DENSITIES.items():
        folder = RES / f"mipmap-{density}"
        folder.mkdir(parents=True, exist_ok=True)
        for name, rnd in (("ic_launcher.png", False), ("ic_launcher_round.png", True)):
            icon_image(px, round_icon=rnd).save(folder / name)
            written.append(folder / name)

    anydpi = RES / "mipmap-anydpi-v26"
    anydpi.mkdir(parents=True, exist_ok=True)
    for name in ("ic_launcher.xml", "ic_launcher_round.xml"):
        (anydpi / name).write_text(ADAPTIVE_XML, encoding="utf-8")
        written.append(anydpi / name)

    drawable = RES / "drawable"
    drawable.mkdir(parents=True, exist_ok=True)
    (drawable / "ic_launcher_background.xml").write_text(BACKGROUND_XML, encoding="utf-8")
    written.append(drawable / "ic_launcher_background.xml")
    foreground_image(432).save(drawable / "ic_launcher_foreground.png")
    written.append(drawable / "ic_launcher_foreground.png")
    logo_image(1024).save(drawable / "logo.png")
    written.append(drawable / "logo.png")

    _, font_path = bengali_font(32, bold=True)
    print(f"Bengali font: {font_path or 'NOT FOUND (logo has motif only)'}")
    for p in written:
        print(f"  {p.relative_to(ROOT)}  ({p.stat().st_size} bytes)")


if __name__ == "__main__":
    main()
