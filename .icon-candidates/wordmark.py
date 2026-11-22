from PIL import Image, ImageDraw, ImageFont, ImageFilter
import os

S = 1024
OUT = "/workspace/.icon-candidates/wordmark"
os.makedirs(OUT, exist_ok=True)

FONT = "/usr/share/fonts/opentype/noto/NotoSerifCJK-Black.ttc"
INK = (26, 24, 21)
RED = (169, 58, 43)
PAPER = (247, 241, 230)


def bg(c_top, c_bottom):
    img = Image.new("RGB", (S, S), c_top)
    d = ImageDraw.Draw(img)
    for y in range(S):
        t = y / (S - 1)
        c = tuple(int(c_top[i] + (c_bottom[i] - c_top[i]) * t) for i in range(3))
        d.line([(0, y), (S, y)], fill=c)
    return img


def fit(ch, target_h, font_path=FONT):
    probe = ImageDraw.Draw(Image.new("RGB", (10, 10)))
    lo, hi = 10, 1400
    for _ in range(24):
        mid = (lo + hi) // 2
        f = ImageFont.truetype(font_path, mid)
        b = probe.textbbox((0, 0), ch, font=f)
        if (b[3] - b[1]) < target_h:
            lo = mid
        else:
            hi = mid
    return ImageFont.truetype(font_path, lo)


def put(img, ch, cx, cy, target_h, fill, shadow=None, emboss=None):
    layer = Image.new("RGBA", (S, S), (0, 0, 0, 0))
    f = fit(ch, target_h)
    d = ImageDraw.Draw(layer)
    b = d.textbbox((0, 0), ch, font=f)
    x = cx - (b[2] - b[0]) / 2 - b[0]
    y = cy - (b[3] - b[1]) / 2 - b[1]
    if shadow:
        c, off, blur = shadow
        sh = Image.new("RGBA", (S, S), (0, 0, 0, 0))
        ImageDraw.Draw(sh).text((x + off[0], y + off[1]), ch, font=f, fill=c)
        layer.alpha_composite(sh.filter(ImageFilter.GaussianBlur(blur)))
    if emboss:
        c, off, blur = emboss
        ef = Image.new("RGBA", (S, S), (0, 0, 0, 0))
        ImageDraw.Draw(ef).text((x + off[0], y + off[1]), ch, font=f, fill=c)
        layer.alpha_composite(ef.filter(ImageFilter.GaussianBlur(blur)))
    d.text((x, y), ch, font=f, fill=fill)
    img.paste(Image.alpha_composite(img.convert("RGBA"), layer).convert("RGB"), (0, 0))
    return f


def rule(img, y, color, alpha, x0=196, x1=828, w=3):
    layer = Image.new("RGBA", (S, S), (0, 0, 0, 0))
    ImageDraw.Draw(layer).line([(x0, y), (x1, y)], fill=color + (alpha,), width=w)
    img.paste(Image.alpha_composite(img.convert("RGBA"), layer).convert("RGB"), (0, 0))


# 1 竖排（棋谱样式）
img = bg((252, 248, 241), (239, 231, 216))
put(img, "棋", S // 2, 360, 330, RED)
put(img, "迹", S // 2, 700, 330, RED)
img.save(f"{OUT}/W1_vertical_paper.png")

# 2 横排
img = bg((252, 248, 241), (239, 231, 216))
put(img, "棋", 336, S // 2, 360, RED)
put(img, "迹", 690, S // 2, 360, RED)
img.save(f"{OUT}/W2_horizontal_paper.png")

# 3 红底竖排
img = bg((190, 68, 50), (110, 26, 20))
put(img, "棋", S // 2, 360, 330, (248, 243, 233),
    shadow=((60, 12, 8, 130), (0, 6), 8))
put(img, "迹", S // 2, 700, 330, (248, 243, 233),
    shadow=((60, 12, 8, 130), (0, 6), 8))
img.save(f"{OUT}/W3_vertical_red.png")

# 4 墨底竖排
img = bg((40, 38, 35), (18, 17, 16))
put(img, "棋", S // 2, 360, 330, (240, 233, 220))
put(img, "迹", S // 2, 700, 330, RED)
img.save(f"{OUT}/W4_vertical_ink.png")

names = ["W1_vertical_paper", "W2_horizontal_paper", "W3_vertical_red", "W4_vertical_ink"]
tile = 380
pad = 24
sheet = Image.new("RGB", (tile * 4 + pad * 5, tile + pad * 2), (235, 233, 229))
mask = Image.new("L", (tile, tile), 0)
ImageDraw.Draw(mask).rounded_rectangle([0, 0, tile - 1, tile - 1], radius=84, fill=255)
for i, n in enumerate(names):
    im = Image.open(f"{OUT}/{n}.png").resize((tile, tile), Image.LANCZOS)
    sheet.paste(im, (pad + i * (tile + pad), pad), mask)
sheet.save("/workspace/icon-wordmark.png")
print("ok")
