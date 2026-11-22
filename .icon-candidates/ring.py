from PIL import Image, ImageDraw, ImageFont, ImageFilter, ImageOps
import os, math

S = 1024
OUT = "/workspace/.icon-candidates/ring"
os.makedirs(OUT, exist_ok=True)
SERIF = "/usr/share/fonts/opentype/noto/NotoSerifCJK-Black.ttc"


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

    draw_char(layer, "兵", cx, cy + int(r * 0.02), int(r * 0.92), ch_fill,
              shadow=((60, 35, 20, 120), (0, max(2, r // 30)), max(2, r // 30)),
              highlight=((255, 255, 255, 130), (0, -max(2, r // 34)), max(1, r // 40)))

    sh = Image.new("RGBA", (S, S), (0, 0, 0, 0))
    ImageDraw.Draw(sh).ellipse(
        [cx - int(r * 1.02), cy + int(r * 0.72), cx + int(r * 1.02), cy + int(r * 1.06)],
        fill=(0, 0, 0, shadow_alpha))
    sh = sh.filter(ImageFilter.GaussianBlur(r // 5))
    img.paste(Image.alpha_composite(img.convert("RGBA"), sh).convert("RGB"), (0, 0))
    img.paste(Image.alpha_composite(img.convert("RGBA"), layer).convert("RGB"), (0, 0))


def ring(img, cx, cy, r, color, width, start=90, extent=360, blur=0, alpha=255):
    layer = Image.new("RGBA", (S, S), (0, 0, 0, 0))
    d = ImageDraw.Draw(layer)
    box = [cx - r, cy - r, cx + r, cy + r]
    d.arc(box, start=start, end=start + extent, fill=color + (alpha,), width=width)
    if extent >= 360:
        d.ellipse(box, outline=color + (alpha,), width=width)
    if blur:
        layer = layer.filter(ImageFilter.GaussianBlur(blur))
    img.paste(Image.alpha_composite(img.convert("RGBA"), layer).convert("RGB"), (0, 0))


def dot(img, cx, cy, r, color, alpha=255, blur=0):
    layer = Image.new("RGBA", (S, S), (0, 0, 0, 0))
    ImageDraw.Draw(layer).ellipse([cx - r, cy - r, cx + r, cy + r], fill=color + (alpha,))
    if blur:
        layer = layer.filter(ImageFilter.GaussianBlur(blur))
    img.paste(Image.alpha_composite(img.convert("RGBA"), layer).convert("RGB"), (0, 0))


IVORY = (247, 241, 230)
CRIMSON = (169, 58, 43)
DEEP = (126, 30, 22)

# A 米白底 · 砖红子 + 砖红环
img = radial(S, (250, 246, 238), (228, 218, 202)).convert("RGB")
ring(img, 512, 512, 372, CRIMSON, 20)
draw_piece(img, 512, 512, 262, IVORY, inner=(198, 74, 56), outer=(132, 30, 22),
           edge=(96, 20, 14, 120), dark=(104, 24, 16, 180), light=(255, 190, 170, 130),
           glow=(255, 255, 255, 70), shadow_alpha=60)
img.save(f"{OUT}/R1_paper_full.png")

# B 砖红底 · 象牙子 + 象牙环
img = radial(S, (196, 74, 56), (108, 26, 20)).convert("RGB")
ring(img, 512, 512, 372, IVORY, 20)
draw_piece(img, 512, 512, 262, (163, 44, 30))
img.save(f"{OUT}/R2_red_full.png")

# C 米白底 · 砖红子 + 缺口进度环 + 进度点
img = radial(S, (250, 246, 238), (228, 218, 202)).convert("RGB")
ring(img, 512, 512, 372, CRIMSON, 20, start=-38, extent=330)
ang = math.radians(-38)
dot(img, int(512 + 372 * math.cos(ang)), int(512 - 372 * math.sin(ang)), 30, CRIMSON)
draw_piece(img, 512, 512, 262, IVORY, inner=(198, 74, 56), outer=(132, 30, 22),
           edge=(96, 20, 14, 120), dark=(104, 24, 16, 180), light=(255, 190, 170, 130),
           glow=(255, 255, 255, 70), shadow_alpha=60)
img.save(f"{OUT}/R3_paper_gap.png")

names = ["R1_paper_full", "R2_red_full", "R3_paper_gap"]
tile = 460
pad = 24
sheet = Image.new("RGB", (tile * 3 + pad * 4, tile + pad * 2), (236, 234, 230))
mask = Image.new("L", (tile, tile), 0)
ImageDraw.Draw(mask).rounded_rectangle([0, 0, tile - 1, tile - 1], radius=100, fill=255)
for i, n in enumerate(names):
    im = Image.open(f"{OUT}/{n}.png").resize((tile, tile), Image.LANCZOS)
    sheet.paste(im, (pad + i * (tile + pad), pad), mask)
sheet.save("/workspace/icon-ring.png")
print("ok")
