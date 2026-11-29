"""应用图标生成：方案 B（真实卡通男童头像 + 深青雷达背景）。

素材：tools/avatar_source.png（用户提供的 1024x1024 插画，浅蓝圆底）
产出：
  - mipmap-*/ic_launcher.png           传统方形图标 48dp
  - mipmap-*/ic_launcher_round.png     传统圆形图标 48dp
  - mipmap-*/ic_launcher_foreground.png  Android 8+ 自适应图标 108dp 前景位图
  - ic_launcher_preview.png / _48.png  预览
  - ic_launcher_foreground_preview.png 自适应前景预览

运行：python tools/generate_icon.py
"""
from pathlib import Path
from PIL import Image, ImageDraw, ImageFilter
import math

ROOT = Path(__file__).resolve().parent.parent
TOOLS = ROOT / "tools"
RES = ROOT / "app" / "src" / "main" / "res"
SRC = TOOLS / "avatar_source.png"
WORKSPACE = ROOT.parent

BG = (11, 114, 133, 255)      # 深青雷达底
WARM = (250, 199, 117, 255)   # 锁定环 / 准星
WHITE = (255, 255, 255, 255)
S = 1024
K = S / 100.0

# 传统图标 48dp / 自适应前景 108dp
LEGACY = {"mdpi": 48, "hdpi": 72, "xhdpi": 96, "xxhdpi": 144, "xxxhdpi": 192}
FOREGROUND = {"mdpi": 108, "hdpi": 162, "xhdpi": 216, "xxhdpi": 324, "xxxhdpi": 432}


def p(x, y):
    return x * K, y * K


def ring(cx, cy, r):
    return (*p(cx - r, cy - r), *p(cx + r, cy + r))


def badge_asset():
    """裁出原图的浅蓝圆形区域并做圆形透明遮罩，去掉奶油色四角。"""
    im = Image.open(SRC).convert("RGBA")
    c = im.crop((67, 67, 957, 957)).resize((S, S), Image.LANCZOS)
    m = Image.new("L", (S, S), 0)
    ImageDraw.Draw(m).ellipse((16, 16, 1008, 1008), fill=255)
    c.putalpha(m)
    return c


def draw_wedge(d, cx, cy, angle_end, alpha, radius=56):
    pts = [p(cx, cy)]
    for a in range(0, angle_end + 1, 2):
        rad = math.radians(a)
        pts.append(p(cx + radius * math.sin(rad), cy - radius * math.cos(rad)))
    d.polygon(pts, fill=(255, 255, 255, alpha))


def radar_base(cx=34, cy=66, radii=(18, 32, 46)):
    """方案 B：深青底 + 同心波纹 + 指向右上的扫描扇形 + 中心白点。"""
    bg = Image.new("RGBA", (S, S), BG)
    layer = Image.new("RGBA", (S, S), (0, 0, 0, 0))
    d = ImageDraw.Draw(layer)

    draw_wedge(d, cx, cy, 50, 20)
    draw_wedge(d, cx, cy, 26, 20)
    rad = math.radians(50)
    d.line([p(cx, cy), p(cx + 56 * math.sin(rad), cy - 56 * math.cos(rad))],
           fill=(255, 255, 255, 130), width=max(1, int(1.5 * K)))

    for radius, alpha in zip(radii, (0.42, 0.30, 0.20)):
        d.ellipse(ring(cx, cy, radius),
                  outline=(255, 255, 255, int(255 * alpha)),
                  width=max(1, int(2 * K)))

    for (x1, y1, x2, y2) in ((50, 1, 50, 9), (50, 91, 50, 99),
                             (1, 50, 9, 50), (91, 50, 99, 50)):
        d.line([p(x1, y1), p(x2, y2)],
               fill=(255, 255, 255, 90), width=max(1, int(1.6 * K)))

    d.ellipse(ring(cx, cy, 4.5), fill=WHITE)
    d.ellipse(ring(cx, cy, 8),
              outline=(255, 255, 255, 110), width=max(1, int(1.5 * K)))
    return Image.alpha_composite(bg, layer)


def place_badge(base, asset, cx=65, cy=35, r=29):
    """把圆形头像贴到右上角，外加暖色锁定环与四角准星。"""
    size = int(2 * r * K)
    thumb = asset.resize((size, size), Image.LANCZOS)
    layer = Image.new("RGBA", (S, S), (0, 0, 0, 0))
    layer.paste(thumb, (int(cx * K - r * K), int(cy * K - r * K)), thumb)
    merged = Image.alpha_composite(base, layer)

    ov = Image.new("RGBA", (S, S), (0, 0, 0, 0))
    d = ImageDraw.Draw(ov)
    d.ellipse(ring(cx, cy, r + 2.5),
              outline=(*WARM[:3], 170), width=max(1, int(2 * K)))
    rr = r + 4.5
    for (x1, y1, x2, y2) in (
        (cx, cy - rr - 3, cx, cy - rr + 1),
        (cx, cy + rr - 1, cx, cy + rr + 3),
        (cx - rr - 3, cy, cx - rr + 1, cy),
        (cx + rr - 1, cy, cx + rr + 3, cy),
    ):
        d.line([p(x1, y1), p(x2, y2)],
               fill=WARM, width=max(1, int(1.8 * K)))
    return Image.alpha_composite(merged, ov)


def variant_b(asset, badge_r=29):
    """方案 B 完整构图（不带桌面遮罩）。"""
    return place_badge(radar_base(), asset, 65, 35, badge_r)


def mask_rounded(img):
    out = img.copy()
    m = Image.new("L", (S, S), 0)
    ImageDraw.Draw(m).rounded_rectangle((0, 0, S, S),
                                        radius=int(S * 0.22), fill=255)
    out.putalpha(m)
    return out


def mask_circle(img):
    out = img.copy()
    m = Image.new("L", (S, S), 0)
    ImageDraw.Draw(m).ellipse((0, 0, S, S), fill=255)
    out.putalpha(m)
    return out


def adaptive_foreground(full):
    """108dp 画布：把完整构图收进中央 64dp 安全区，四周透明交给 background 填同色。

    自适应图标的可见安全区是中心 66dp 直径的圆。方案 B 的头像原本贴近右上角，
    若原样铺满 108dp 会被系统遮罩裁掉，所以整体缩到 0.64 并居中。
    """
    canvas = Image.new("RGBA", (1080, 1080), (0, 0, 0, 0))
    inner = int(1080 * 0.64)
    offset = (1080 - inner) // 2
    thumb = full.resize((inner, inner), Image.LANCZOS)
    canvas.paste(thumb, (offset, offset), thumb)
    return canvas


def small_size_variant(asset):
    """小尺寸密度：头像再放大一点，减少 48px 下五官糊成一团的问题。"""
    return variant_b(asset, badge_r=31.5)


def main():
    asset = badge_asset()
    full = variant_b(asset)
    small = small_size_variant(asset)
    square = mask_rounded(full)
    circle = mask_circle(full)
    fg = adaptive_foreground(full)

    # 传统图标
    for dpi, px in LEGACY.items():
        d = RES / f"mipmap-{dpi}"
        d.mkdir(exist_ok=True)
        # 小尺寸用放大头像的版本，并做一次轻微锐化
        src_sq = mask_rounded(small) if px <= 96 else square
        src_rd = mask_circle(small) if px <= 96 else circle
        sq = src_sq.resize((px, px), Image.LANCZOS)
        rd = src_rd.resize((px, px), Image.LANCZOS)
        if px <= 96:
            sq = sq.filter(ImageFilter.UnsharpMask(radius=0.6, percent=70, threshold=2))
            rd = rd.filter(ImageFilter.UnsharpMask(radius=0.6, percent=70, threshold=2))
        sq.save(d / "ic_launcher.png")
        rd.save(d / "ic_launcher_round.png")

    # 自适应前景位图
    for dpi, px in FOREGROUND.items():
        d = RES / f"mipmap-{dpi}"
        d.mkdir(exist_ok=True)
        fg.resize((px, px), Image.LANCZOS).save(d / "ic_launcher_foreground.png")

    # 预览
    square.resize((512, 512), Image.LANCZOS).save(ROOT / "ic_launcher_preview.png")
    square.resize((48, 48), Image.LANCZOS).save(ROOT / "ic_launcher_preview_48.png")
    fg.resize((432, 432), Image.LANCZOS).save(ROOT / "ic_launcher_foreground_preview.png")

    square.resize((512, 512), Image.LANCZOS).save(WORKSPACE / "信标雷达-图标预览.png")
    square.resize((48, 48), Image.LANCZOS).save(WORKSPACE / "信标雷达-图标预览-48px.png")

    print("generated:",
          len(LEGACY) * 2, "legacy icons,",
          len(FOREGROUND), "adaptive foregrounds")
    print("full=100%, adaptive content=64% of 108dp canvas")


if __name__ == "__main__":
    main()
