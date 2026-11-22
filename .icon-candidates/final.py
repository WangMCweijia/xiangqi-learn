from PIL import Image, ImageDraw, ImageFont, ImageFilter
import os

S = 1024
OUT = "/workspace/.icon-candidates/final"
os.makedirs(OUT, exist_ok=True)

CANDIDATES = [
    "/usr/share/fonts/opentype/noto/NotoSerifCJK-Black.ttc",
    "/usr/share/fonts/opentype/noto/NotoSerifCJK-Bold.ttc",
    "/usr/share/fonts/opentype/noto/NotoSerifCJK-SemiBold.ttc",
]
SERIF = next(p for p in CANDIDATES if os.path.exists(p))


def radial(size, inner, outer, cx=None, cy=None):
    """中心亮、边缘暗的径向渐变。"""
    cx = size // 2 if cx is None else cx
    cy = size // 2 if cy is None else cy
    big = size * 2
    g = Image.radial_gradient("L").resize((big, big), Image.LANCZOS)
    left = int(big / 2 - cx)
    top = int(big / 2 - cy)
    g = g.crop((left, top, left + size, top + size))
    from PIL import ImageOps
    return ImageOps.colorize(g, black=inner, white=outer).convert("RGB")


def fit_char(ch, target_h):
    probe = ImageDraw.Draw(Image.new("RGB", (10, 10)))
    lo, hi = 10, 1000
    for _ in range(22):
        mid = (lo + hi) // 2
        f = ImageFont.truetype(SERIF, mid)
        b = probe.textbbox((0, 0), ch, font=f)
        if (b[3] - b[1]) < target_h:
            lo = mid
        else:
            hi = mid
    return ImageFont.truetype(SERIF, lo)


def draw_char(layer, ch, cx, cy, target_h, fill, shadow=None, highlight=None):
    f = fit_char(ch, target_h)
    d = ImageDraw.Draw(layer)
    b = d.textbbox((0, 0), ch, font=f)
    w, h = b[2] - b[0], b[3] - b[1]
    x, y = cx - w / 2 - b[0], cy - h / 2 - b[1]
    if shadow:
        sc, off, blur = shadow
        sh = Image.new("RGBA", layer.size, (0, 0, 0, 0))
        ImageDraw.Draw(sh).text((x + off[0], y + off[1]), ch, font=f, fill=sc)
        layer.alpha_composite(sh.filter(ImageFilter.GaussianBlur(blur)))
    if highlight:
        hc, off, blur = highlight
        hl = Image.new("RGBA", layer.size, (0, 0, 0, 0))
        ImageDraw.Draw(hl).text((x + off[0], y + off[1]), ch, font=f, fill=hc)
        layer.alpha_composite(hl.filter(ImageFilter.GaussianBlur(blur)))
    d.text((x, y), ch, font=f, fill=fill)


def draw_piece(img, cx, cy, r, ch_fill):
    """象牙质感棋子：渐变盘体 + 凹刻内圈 + 浮雕字。"""
    body = radial(S, (255, 253, 246), (219, 200, 170), cx, cy - r // 3)
    mask = Image.new("L", (S, S), 0)
    ImageDraw.Draw(mask).ellipse([cx - r, cy - r, cx + r, cy + r], fill=255)
    img.paste(body, (0, 0), mask)

    layer = Image.new("RGBA", (S, S), (0, 0, 0, 0))
    d = ImageDraw.Draw(layer)

    # 外缘暗边
    d.ellipse([cx - r, cy - r, cx + r, cy + r], outline=(120, 92, 66, 110), width=max(3, r // 40))

    # 内圈凹刻：暗弧在上左，亮弧在下右
    ri = int(r * 0.79)
    d.arc([cx - ri, cy - ri, cx + ri, cy + ri], 150, 330, fill=(150, 120, 88, 170), width=max(4, r // 26))
    d.arc([cx - ri + 2, cy - ri + 2, cx + ri + 2, cy + ri + 2], 330, 150, fill=(255, 255, 255, 150), width=max(3, r // 34))

    # 顶部弧光
    gl = Image.new("RGBA", (S, S), (0, 0, 0, 0))
    ImageDraw.Draw(gl).ellipse(
        [cx - int(r * 0.72), cy - int(r * 0.95), cx + int(r * 0.72), cy - int(r * 0.2)],
        fill=(255, 255, 255, 62),
    )
    layer.alpha_composite(gl.filter(ImageFilter.GaussianBlur(r // 6)))

    draw_char(
        layer, "兵", cx, cy + int(r * 0.02), int(r * 0.92), ch_fill,
        shadow=((70, 40, 25, 110), (0, max(2, r // 30)), max(2, r // 30)),
        highlight=((255, 255, 255, 120), (0, -max(2, r // 34)), max(1, r // 40)),
    )

    # 盘底投影
    sh = Image.new("RGBA", (S, S), (0, 0, 0, 0))
    ImageDraw.Draw(sh).ellipse(
        [cx - int(r * 1.02), cy + int(r * 0.72), cx + int(r * 1.02), cy + int(r * 1.06)],
        fill=(0, 0, 0, 80),
    )
    sh = sh.filter(ImageFilter.GaussianBlur(r // 5))
    img.paste(Image.alpha_composite(img.convert("RGBA"), sh).convert("RGB"), (0, 0))
    img.paste(Image.alpha_composite(img.convert("RGBA"), layer).convert("RGB"), (0, 0))


def build_red(path):
    img = radial(S, (198, 76, 58), (112, 28, 22)).convert("RGBA")
    img = img.convert("RGB")
    draw_piece(img, 512, 500, 360, (163, 44, 30))
    img.save(f"{OUT}/{path}.png")


def build_ink(path):
    img = radial(S, (48, 46, 52), (12, 12, 15)).convert("RGB")
    draw_piece(img, 512, 500, 360, (36, 30, 27))
    img.save(f"{OUT}/{path}.png")


def build_book(path):
    img = radial(S, (198, 76, 58), (108, 26, 20)).convert("RGB")

    # 书：象牙封面 + 页边 + 书脊压痕
    book = Image.new("RGBA", (S, S), (0, 0, 0, 0))
    d = ImageDraw.Draw(book)
    d.rounded_rectangle([150, 690, 874, 900], radius=14, fill=(246, 241, 231, 255))
    d.rounded_rectangle([150, 690, 874, 726], radius=14, fill=(255, 255, 255, 255))
    d.line([210, 736, 210, 880], fill=(206, 194, 176, 255), width=9)
    for y in (892, 900):
        d.line([170, y, 854, y], fill=(214, 203, 186, 255), width=5)
    sh = book.filter(ImageFilter.GaussianBlur(12))
    sh.putalpha(sh.getchannel("A").point(lambda v: int(v * 0.45)))
    img = Image.alpha_composite(img.convert("RGBA"), sh).convert("RGB")

    img = Image.alpha_composite(img.convert("RGBA"), book).convert("RGB")
    draw_piece(img, 520, 520, 300, (36, 30, 27))
    img.save(f"{OUT}/{path}.png")


build_red("E_red")
build_ink("F_ink")
build_book("G_book")

names = ["E_red", "F_ink", "G_book"]
tile = 512
sheet = Image.new("RGB", (tile * 3, tile), (255, 255, 255))
mask = Image.new("L", (tile, tile), 0)
ImageDraw.Draw(mask).rounded_rectangle([0, 0, tile - 1, tile - 1], radius=112, fill=255)
for i, n in enumerate(names):
    im = Image.open(f"{OUT}/{n}.png").resize((tile, tile), Image.LANCZOS)
    sheet.paste(im, (i * tile, 0), mask)
sheet.save("/workspace/icon-final.png")
print("ok")
