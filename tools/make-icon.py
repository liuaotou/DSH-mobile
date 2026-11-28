# make-icon.py — 生成「咕叽DSH」应用图标（PNG 多尺寸 + ICO + SVG）
# 用法：python tools/make-icon.py
# 输出：assets/branding/guji-dsh-{1024,512,256,128,64,32}.png、guji-dsh.ico、guji-dsh.svg

import os
import math
from PIL import Image, ImageDraw, ImageFont, ImageFilter

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
OUT = os.path.join(ROOT, "assets", "branding")
os.makedirs(OUT, exist_ok=True)

S = 1024  # 画布边长
FONT = r"C:\Windows\Fonts\msyhbd.ttc"
GLYPH = "咕"

# ── 调色板 ─────────────────────────────────────────────
C1 = (99, 102, 241)     # indigo-500
C2 = (56, 189, 248)     # sky-400
C3 = (34, 211, 238)     # cyan-400


def lerp(a, b, t):
    return tuple(round(a[i] + (b[i] - a[i]) * t) for i in range(3))


def gradient(size, c1, c2, c3):
    """左上 → 右下的三段对角渐变。"""
    img = Image.new("RGB", (size, size))
    px = img.load()
    for y in range(size):
        for x in range(size):
            t = (x + y) / (2 * (size - 1))
            if t < 0.5:
                px[x, y] = lerp(c1, c2, t / 0.5)
            else:
                px[x, y] = lerp(c2, c3, (t - 0.5) / 0.5)
    return img


def rounded_mask(size, radius):
    m = Image.new("L", (size * 4, size * 4), 0)
    d = ImageDraw.Draw(m)
    d.rounded_rectangle([0, 0, size * 4 - 1, size * 4 - 1], radius=radius * 4, fill=255)
    return m.resize((size, size), Image.LANCZOS)


def draw_icon(size=1024, compact=False):
    canvas = Image.new("RGBA", (size, size), (0, 0, 0, 0))
    s = size / 1024.0  # 缩放系数
    k = 1.06 if compact else 1.0          # 小尺寸放大主体，提升可辨识度
    anchor = (512 * s, 452 * s)           # 气泡中心

    def zb(box):
        return [
            anchor[0] + (box[0] - anchor[0]) * k,
            anchor[1] + (box[1] - anchor[1]) * k,
            anchor[0] + (box[2] - anchor[0]) * k,
            anchor[1] + (box[3] - anchor[1]) * k,
        ]

    # 1) 渐变底
    bg = gradient(size, C1, C2, C3).convert("RGBA")

    # 2) 左上柔光
    glow = Image.new("L", (size, size), 0)
    gd = ImageDraw.Draw(glow)
    gd.ellipse([-size * 0.35, -size * 0.45, size * 0.75, size * 0.55], fill=70)
    glow = glow.filter(ImageFilter.GaussianBlur(size * 0.12))
    white = Image.new("RGBA", (size, size), (255, 255, 255, 255))
    bg = Image.composite(white, bg, glow)

    # 3) 圆角
    bg.putalpha(rounded_mask(size, round(228 * s)))
    canvas.alpha_composite(bg)

    # 4) 气泡阴影
    bubble_box = zb([176 * s, 214 * s, 848 * s, 690 * s])
    shadow = Image.new("RGBA", (size, size), (0, 0, 0, 0))
    sd = ImageDraw.Draw(shadow)
    sd.rounded_rectangle(zb([176 * s, 232 * s, 848 * s, 706 * s]), radius=148 * s * k, fill=(15, 23, 42, 90))
    shadow = shadow.filter(ImageFilter.GaussianBlur(26 * s))
    canvas.alpha_composite(shadow)

    # 5) 气泡本体 + 小尾巴
    bubble = Image.new("RGBA", (size, size), (0, 0, 0, 0))
    bd = ImageDraw.Draw(bubble)
    bd.rounded_rectangle(bubble_box, radius=148 * s * k, fill=(255, 255, 255, 255))
    bd.polygon(
        [(300 * s, 690 * s), (268 * s, 828 * s), (430 * s, 700 * s)],
        fill=(255, 255, 255, 255),
    )
    canvas.alpha_composite(bubble)

    # 6) 字：咕（按墨迹包围盒居中，避免视觉偏左）
    font = ImageFont.truetype(FONT, round(348 * s * k))
    ink = Image.new("L", (size, size), 0)
    idr = ImageDraw.Draw(ink)
    idr.text((0, 0), GLYPH, font=font, fill=255)
    bb = ink.getbbox()
    gw, gh = bb[2] - bb[0], bb[3] - bb[1]
    target_cx = size / 2 + 4 * s
    target_cy = (214 * s + 690 * s) / 2
    ox = round(target_cx - gw / 2 - bb[0])
    oy = round(target_cy - gh / 2 - bb[1])

    glyph_mask = Image.new("L", (size, size), 0)
    glyph_mask.paste(ink.crop(bb), (ox + bb[0], oy + bb[1]))
    grad_fill = gradient(size, (79, 70, 229), (59, 130, 246), (14, 165, 233)).convert("RGBA")
    grad_fill.putalpha(glyph_mask)
    canvas.alpha_composite(grad_fill)


    return canvas


def main():
    master = draw_icon(1024)
    sizes = {"1024": 1024, "512": 512, "256": 256, "128": 128, "64": 64, "32": 32}
    for name, sz in sizes.items():
        img = master.resize((sz, sz), Image.LANCZOS) if sz >= 64 else draw_icon(sz, compact=True)
        p = os.path.join(OUT, f"guji-dsh-{name}.png")
        img.save(p)
        print("wrote", p)
    ico = os.path.join(OUT, "guji-dsh.ico")
    frames = []
    for sz in (256, 128, 64, 48, 32, 24, 16):
        frames.append(master.resize((sz, sz), Image.LANCZOS) if sz >= 64 else draw_icon(sz, compact=True))
    frames[0].save(ico, sizes=[(f.width, f.height) for f in frames], append_images=frames[1:])
    print("wrote", ico)

    svg = """<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 1024 1024" width="1024" height="1024">
  <defs>
    <linearGradient id="bg" x1="0" y1="0" x2="1" y2="1">
      <stop offset="0" stop-color="#6366F1"/>
      <stop offset="0.5" stop-color="#38BDF8"/>
      <stop offset="1" stop-color="#22D3EE"/>
    </linearGradient>
    <linearGradient id="fg" x1="0" y1="0" x2="1" y2="1">
      <stop offset="0" stop-color="#4F46E5"/>
      <stop offset="0.55" stop-color="#3B82F6"/>
      <stop offset="1" stop-color="#0EA5E9"/>
    </linearGradient>
  </defs>
  <rect width="1024" height="1024" rx="228" fill="url(#bg)"/>
  <g>
    <rect x="192" y="196" width="640" height="504" rx="150" fill="#ffffff"/>
    <path d="M300 690 L268 828 L430 700 Z" fill="#ffffff"/>
    <text x="512" y="560" font-family="Microsoft YaHei, Noto Sans SC, sans-serif" font-size="392"
          font-weight="700" text-anchor="middle" dominant-baseline="central" fill="url(#fg)">\u5495</text>
    <circle cx="690" cy="168" r="20" fill="#ffffff" opacity="0.92"/>
    <circle cx="768" cy="168" r="20" fill="#ffffff" opacity="0.92"/>
  </g>
</svg>
"""
    p = os.path.join(OUT, "guji-dsh.svg")
    with open(p, "w", encoding="utf-8") as f:
        f.write(svg)
    print("wrote", p)


if __name__ == "__main__":
    main()
