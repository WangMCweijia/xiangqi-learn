from PIL import Image, ImageDraw, ImageFont, ImageFilter, ImageOps
import os

S = 1024
OUT = "/workspace/.icon-candidates/final"
CANDIDATES = [
    "/usr/share/fonts/opentype/noto/NotoSerifCJK-Black.ttc",
    "/usr/share/fonts/opentype/noto/NotoSerifCJK-Bold.ttc",
]
SERIF = next(p for p in CANDIDATES if os.path.exists(p))


def radial(size, inner, outer, cx=None, cy=None):
    cx = size // 2 if cx is None else cx
    cy = size // 2 if cy is None else cy
    big = size * 2
    g = Image.radial_gradient("L").resize((big, big), Image.LANCZOS)
    g = g.crop((int(big / 2 - cx), int(big / 2 - cy), int(big / 2 - cx) + size, int(big / 2 - cy) + size))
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


def draw_piece(img, cx, cy, r, ch_fill, inner=(255, 253, 246), outer=(219, 200, 170),
               edge=(120, 92, 66, 110), dark=(150, 120, 88, 175), light=(255, 255, 255, 155),
               glow=(255, 255, 255, 62), shadow_alpha=80):
    body = radial(S, inner, outer, cx, cy - r // 3)
    mask = Image.new("L", (S, S), 0)
    ImageDraw.Draw(mask).ellipse([cx - r, cy - r, cx + r, cy + r], fill=255)
    img.paste(body, (0, 0), mask)

    layer = Image.new("RGBA", (S, S), (0, 0, 0, 0))
    d = ImageDraw.Draw(layer)
    d.ellipse([cx - r, cy - r, cx + r, cy + r], outline=edge, width=max(3, r // 40))
    ri = int(r * 0.79)
    d.arc([cx - ri, cy - ri, cx + ri, cy + ri], 150, 330, fill=dark, width=max(4, r // 26))
    d.arc([cx - ri + 2, cy - ri + 2, cx + ri + 2, cy + ri + 2], 330, 150, fill=light, width=max(3, r // 34))

    gl = Image.new("RGBA", (S, S), (0, 0, 0, 0))
    ImageDraw.Draw(gl).ellipse(
        [cx - int(r * 0.72), cy - int(r * 0.95), cx + int(r * 0.72), cy - int(r * 0.2)], fill=glow
    )
    layer.alpha_composite(gl.filter(ImageFilter.GaussianBlur(r // 6)))

    draw_char(
        layer, "兵", cx, cy + int(r * 0.02), int(r * 0.92), ch_fill,
        shadow=((60, 35, 20, 120), (0, max(2, r // 30)), max(2, r // 30)),
        highlight=((255, 255, 255, 130), (0, -max(2, r // 34)), max(1, r // 40)),
    )

    sh = Image.new("RGBA", (S, S), (0, 0, 0, 0))
    ImageDraw.Draw(sh).ellipse(
        [cx - int(r * 1.02), cy + int(r * 0.72), cx + int(r * 1.02), cy + int(r * 1.06)],
        fill=(0, 0, 0, shadow_alpha),
    )
    sh = sh.filter(ImageFilter.GaussianBlur(r // 5))
    img.paste(Image.alpha_composite(img.convert("RGBA"), sh).convert("RGB"), (0, 0))
    img.paste(Image.alpha_composite(img.convert("RGBA"), layer).convert("RGB"), (0, 0))


# E 红底象牙子
img = radial(S, (198, 76, 58), (112, 28, 22)).convert("RGB")
draw_piece(img, 512, 500, 360, (163, 44, 30))
img.save(f"{OUT}/E_red.png")

# F 墨底象牙子
img = radial(S, (48, 46, 52), (12, 12, 15)).convert("RGB")
draw_piece(img, 512, 500, 360, (36, 30, 27))
img.save(f"{OUT}/F_ink.png")

# G 墨底：一本平放的棋书 + 红子坐在书上
img = radial(S, (46, 44, 50), (12, 12, 15)).convert("RGB")

book = Image.new("RGBA", (S, S), (0, 0, 0, 0))
d = ImageDraw.Draw(book)
d.rounded_rectangle([150, 782, 874, 910], radius=16, fill=(238, 229, 213, 255))
d.rounded_rectangle([166, 748, 858, 806], radius=12, fill=(252, 248, 239, 255))
d.line([166, 792, 858, 792], fill=(214, 201, 182, 255), width=6)
d.line([214, 800, 214, 902], fill=(206, 193, 174, 255), width=9)
for y in (826, 852, 878):
    d.line([250, y, 800, y], fill=(220, 208, 190, 255), width=6)
sh = book.filter(ImageFilter.GaussianBlur(16))
sh.putalpha(sh.getchannel("A").point(lambda v: int(v * 0.5)))
img = Image.alpha_composite(img.convert("RGBA"), sh).convert("RGB")
img = Image.alpha_composite(img.convert("RGBA"), book).convert("RGB")

draw_piece(img, 512, 452, 292, (247, 241, 230),
           inner=(216, 86, 66), outer=(148, 34, 24),
           edge=(96, 20, 14, 130), dark=(104, 24, 16, 190), light=(255, 190, 170, 140),
           glow=(255, 255, 255, 70), shadow_alpha=110)
img.save(f"{OUT}/G_book.png")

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
