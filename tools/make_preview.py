#!/usr/bin/env python3
"""
বাতাস VR — preview.png (1280x720) generator (Team E).

Left: logo + name + Bengali tagline. Right: a hand-drawn mock of the
stereo VR view (two lens circles, floating panels, gaze cursor).
The picture is clearly labelled as a preview, not an in-game screenshot.

Run:  python3 tools/make_preview.py     (writes <repo root>/preview.png)
"""
from __future__ import annotations

import math
import sys
from pathlib import Path

from PIL import Image, ImageDraw, ImageFilter

sys.path.insert(0, str(Path(__file__).resolve().parent))
from make_icon import (  # noqa: E402
    BG_BOT, BG_MID, BG_TOP, MINT, MINT_DEEP, ROOT, WHITE,
    bengali_font, cubic, diagonal_gradient, draw_mixed, draw_motif,
    icon_image, latin_font, rounded_mask, tapered_line, vertical_gradient,
)

W, H = 1280, 720
SS = 2  # supersample, downscale at the end


def lens_view(size: int, eye_offset: int, labels) -> Image.Image:
    """One circular lens view: sky, ground grid, floating panels, cursor."""
    img = vertical_gradient(size, size, (6, 52, 84), (16, 130, 116))
    d = ImageDraw.Draw(img)
    horizon = int(size * 0.62)
    # sun / glow
    glow = Image.new("RGBA", (size, size), (0, 0, 0, 0))
    ImageDraw.Draw(glow).ellipse([size * 0.30, size * 0.08, size * 0.70, size * 0.48],
                                 fill=(140, 245, 215, 90))
    img.alpha_composite(glow.filter(ImageFilter.GaussianBlur(size // 14)))
    d = ImageDraw.Draw(img)
    # ground
    d.rectangle([0, horizon, size, size], fill=(5, 44, 58, 255))
    # perspective grid
    cx = size / 2 + eye_offset
    for i in range(-6, 7):
        d.line([(cx + i * size * 0.045, horizon), (cx + i * size * 0.22, size)],
               fill=(70, 220, 190, 130), width=max(2, size // 170))
    for j in range(1, 6):
        y = horizon + (size - horizon) * (j / 5) ** 1.7
        d.line([(0, y), (size, y)], fill=(70, 220, 190, 110), width=max(2, size // 190))
    d.line([(0, horizon), (size, horizon)], fill=MINT + (220,), width=max(2, size // 130))
    # air particles
    for (fx, fy, r) in [(0.18, 0.22, 4), (0.80, 0.18, 5), (0.68, 0.34, 3),
                        (0.28, 0.42, 3), (0.88, 0.46, 4), (0.12, 0.52, 3)]:
        x, y = fx * size + eye_offset, fy * size
        d.ellipse([x - r, y - r, x + r, y + r], fill=MINT + (200,))

    # floating panels (centre one highlighted = gaze hover)
    font = bengali_font(int(size * 0.078), bold=True)[0]
    panels = [(-0.27, 0.41, 0.27, labels[0], False),
              (0.0, 0.35, 0.33, labels[1], True),
              (0.27, 0.41, 0.27, labels[2], False)]
    for fx, fy, fw, label, hot in panels:
        pw, ph = fw * size, fw * size * 0.62
        x0 = size / 2 + fx * size + eye_offset - pw / 2
        y0 = fy * size - ph / 2
        # shadow
        sh = Image.new("RGBA", (size, size), (0, 0, 0, 0))
        ImageDraw.Draw(sh).rounded_rectangle(
            [x0, y0 + size * 0.02, x0 + pw, y0 + ph + size * 0.02],
            int(ph * 0.22), fill=(2, 24, 38, 150))
        img.alpha_composite(sh.filter(ImageFilter.GaussianBlur(size // 60)))
        d = ImageDraw.Draw(img)
        d.rounded_rectangle([x0, y0, x0 + pw, y0 + ph], int(ph * 0.22),
                            fill=(8, 58, 78, 235) if hot else (8, 44, 66, 215),
                            outline=MINT_DEEP + (255,) if hot else (127, 231, 210, 200),
                            width=max(3, size // 90) if hot else max(2, size // 140))
        # little glyph dot row + label
        gy = y0 + ph * 0.25
        d.ellipse([x0 + pw / 2 - ph * 0.11, gy - ph * 0.11,
                   x0 + pw / 2 + ph * 0.11, gy + ph * 0.11],
                  outline=MINT + (255,), width=max(2, size // 130))
        if font is not None:
            d.text((x0 + pw / 2, y0 + ph * 0.86), label, font=font,
                   fill=WHITE + (255,), anchor="ms")

    # gaze cursor: ring + centre dot + dwell arc
    d = ImageDraw.Draw(img)
    r = size * 0.045
    d.ellipse([cx - r, size * 0.34 - r, cx + r, size * 0.34 + r],
              outline=(255, 255, 255, 235), width=max(3, size // 110))
    d.arc([cx - r * 1.35, size * 0.34 - r * 1.35, cx + r * 1.35, size * 0.34 + r * 1.35],
          start=-90, end=70, fill=MINT_DEEP + (255,), width=max(3, size // 100))
    d.ellipse([cx - 4, size * 0.34 - 4, cx + 4, size * 0.34 + 4], fill=WHITE + (255,))

    mask = Image.new("L", (size, size), 0)
    ImageDraw.Draw(mask).ellipse([0, 0, size - 1, size - 1], fill=255)
    img.putalpha(mask)
    return img


def main() -> None:
    w, h = W * SS, H * SS
    img = diagonal_gradient(w, h, (3, 34, 56), BG_TOP, (9, 104, 92))
    d = ImageDraw.Draw(img)

    # faint decorative wind swirls across the backdrop
    tapered_line(img, cubic((60 * SS, 150 * SS), (330 * SS, 40 * SS),
                            (760 * SS, 30 * SS), (1080 * SS, 130 * SS)),
                 13 * SS, MINT, alpha=70)
    tapered_line(img, cubic((150 * SS, 640 * SS), (480 * SS, 720 * SS),
                            (880 * SS, 700 * SS), (1200 * SS, 580 * SS)),
                 13 * SS, MINT, alpha=60)
    d = ImageDraw.Draw(img)
    for (x, y, r, a) in [(90, 90, 5, 170), (560, 70, 4, 150), (1180, 90, 5, 170),
                         (640, 640, 4, 140), (70, 560, 4, 150), (1210, 470, 4, 150)]:
        d.ellipse([(x - r) * SS, (y - r) * SS, (x + r) * SS, (y + r) * SS],
                  fill=MINT + (a,))

    font_bn_big, font_path = bengali_font(84 * SS, bold=True)
    has_bn = font_bn_big is not None

    # ---------------- left: logo + name + tagline -----------------------
    logo = icon_image(300 * SS)
    img.alpha_composite(logo, (140 * SS, 62 * SS))
    d = ImageDraw.Draw(img)
    cx = 290 * SS
    if has_bn:
        draw_mixed(d, cx, 452 * SS,
                   [("বাতাস", font_bn_big, WHITE + (255,)),
                    (" VR", latin_font(78 * SS, bold=True), MINT + (255,))])
        tag_bn = bengali_font(33 * SS, bold=False)[0]
        tag_en = latin_font(31 * SS, bold=False)
        tag_col = (214, 242, 236, 255)
        draw_mixed(d, cx, 512 * SS,
                   [("VR Box ", tag_en, tag_col), ("ও ", tag_bn, tag_col),
                    ("Cardboard", tag_en, tag_col), ("-এর জন্য", tag_bn, tag_col)])
        draw_mixed(d, cx, 558 * SS,
                   [("বাংলা ভাষায় সহজ ", tag_bn, tag_col), ("VR", tag_en, tag_col),
                    (" অভিজ্ঞতা", tag_bn, tag_col)])
    else:
        d.text((cx, 452 * SS), "Batash VR", font=latin_font(80 * SS, bold=True),
               fill=WHITE + (255,), anchor="ms")
        d.text((cx, 520 * SS), "Simple VR for VR Box & Cardboard",
               font=latin_font(30 * SS, bold=False), fill=(214, 242, 236, 255), anchor="ms")
    d.text((cx, 606 * SS), "Md Rakibul  ·  Rakib Friend Group",
           font=latin_font(25 * SS, bold=False), fill=(160, 216, 205, 255), anchor="ms")

    # divider
    d.line([(592 * SS, 90 * SS), (592 * SS, 560 * SS)], fill=(127, 231, 210, 90),
           width=2 * SS)

    # ---------------- right: stereo lens mock ---------------------------
    labels = ("ঘড়ি", "সিনেমা", "সেটিংস") if has_bn else ("Clock", "Cinema", "Settings")
    lens_px = 318 * SS
    for i, lx in enumerate((640, 958)):
        # drop shadow
        sh = Image.new("RGBA", (w, h), (0, 0, 0, 0))
        ImageDraw.Draw(sh).ellipse([lx * SS, 150 * SS, (lx + 318) * SS, 468 * SS],
                                   fill=(2, 22, 36, 170))
        img.alpha_composite(sh.filter(ImageFilter.GaussianBlur(16 * SS)))
        view = lens_view(lens_px, eye_offset=int((-7 if i == 0 else 7) * SS), labels=labels)
        img.alpha_composite(view, (lx * SS, 141 * SS))
        d = ImageDraw.Draw(img)
        d.ellipse([lx * SS, 141 * SS, (lx + 318) * SS, 459 * SS],
                  outline=(214, 242, 236, 255), width=5 * SS)
        d.ellipse([(lx + 9) * SS, 150 * SS, (lx + 309) * SS, 450 * SS],
                  outline=(46, 230, 168, 160), width=2 * SS)

    # small caption under the lenses
    d = ImageDraw.Draw(img)
    if has_bn:
        cap_bn = bengali_font(27 * SS, bold=False)[0]
        cap_en = latin_font(25 * SS, bold=False)
        cap_col = (190, 232, 222, 255)
        draw_mixed(d, 958 * SS, 512 * SS,
                   [("দুই চোখের ", cap_bn, cap_col), ("stereo", cap_en, cap_col),
                    (" দৃশ্য (আঁকা নমুনা)", cap_bn, cap_col)])
    else:
        d.text((958 * SS, 512 * SS), "Stereo view for both eyes (drawn mock)",
               font=latin_font(25 * SS, bold=False), fill=(190, 232, 222, 255), anchor="ms")

    # ---------------- honest preview label (pill, bottom centre) --------
    if has_bn:
        lbl_bn = bengali_font(31 * SS, bold=True)[0]
        lbl_en = latin_font(30 * SS, bold=True)
        label_segments = [("Preview — ", lbl_en, MINT + (255,)),
                          ("আসল ", lbl_bn, WHITE + (255,)),
                          ("in-game", lbl_en, WHITE + (255,)),
                          (" ছবি নয়", lbl_bn, WHITE + (255,))]
    else:
        label_segments = [("Preview, not in-game screenshot",
                           latin_font(30 * SS, bold=True), WHITE + (255,))]
    probe = ImageDraw.Draw(Image.new("RGBA", (10, 10)))
    text_w = sum(probe.textlength(t, font=f) for t, f, _ in label_segments)
    pill_w = text_w + 64 * SS
    pill_x0 = (w - pill_w) / 2
    pill_y0, pill_y1 = 622 * SS, 686 * SS
    d.rounded_rectangle([pill_x0, pill_y0, pill_x0 + pill_w, pill_y1], 32 * SS,
                        fill=(3, 30, 46, 238), outline=MINT_DEEP + (255,), width=3 * SS)
    draw_mixed(d, w / 2, 668 * SS, label_segments)

    out = img.resize((W, H), Image.LANCZOS).convert("RGB")
    out_path = ROOT / "preview.png"
    out.save(out_path)
    print(f"Bengali font: {font_path or 'NOT FOUND (English labels used)'}")
    print(f"  {out_path.relative_to(ROOT)}  {out.size[0]}x{out.size[1]}  "
          f"({out_path.stat().st_size} bytes)")


if __name__ == "__main__":
    main()
