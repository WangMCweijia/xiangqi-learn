from PIL import Image, ImageDraw, ImageFont
import os

S = 1024
OUT = "/workspace/.icon-candidates/pil"
CANDIDATES = [
    "/usr/share/fonts/opentype/noto/NotoSerifCJK-Bold.ttc",
    "/usr/share/fonts/opentype/noto/NotoSerifCJK-SemiBold.ttc",
    "/usr/share/fonts/opentype/noto/NotoSerifCJK-Medium.ttc",
    "/usr/share/fonts/opentype/noto-cjk-otf/NotoSerifCJKsc-Regular.otf",
]
SERIF = next(p for p in CANDIDATES if os.path.exists(p))

RED = (176, 58, 46)
IVORY = (246, 241, 231)
PAPER = (215, 205, 189)
INK = (23, 22, 26)


def canvas(bg):
    img = Image.new("RGB", (S, S), bg)
    return img, ImageDraw.Draw(img)


def fit_char(d, ch, cx, cy, target_h, fill):
    lo, hi = 10, 1000
    for _ in range(22):
        mid = (lo + hi) // 2
        f = ImageFont.truetype(SERIF, mid)
        b = d.textbbox((0, 0), ch, font=f)
        if (b[3] - b[1]) < target_h:
            lo = mid
        else:
            hi = mid
    f = ImageFont.truetype(SERIF, lo)
    b = d.textbbox((0, 0), ch, font=f)
    w, h = b[2] - b[0], b[3] - b[1]
    d.text((cx - w / 2 - b[0], cy - h / 2 - b[1]), ch, font=f, fill=fill)


def piece(d, cx, cy, r, body, line, ring_ratio=0.83, ring_w=13):
    d.ellipse([cx - r, cy - r, cx + r, cy + r], fill=body)
    ri = int(r * ring_ratio)
    d.ellipse([cx - ri, cy - ri, cx + ri, cy + ri], outline=line, width=ring_w)


# B 纸白底：一本合着的红封棋书 + 墨色棋子压在上面
img, d = canvas(IVORY)
d.rounded_rectangle([148, 706, 876, 902], radius=10, fill=RED)
d.line([214, 720, 214, 888], fill=IVORY, width=11)
d.line([148, 862, 876, 862], fill=(150, 46, 36), width=7)
piece(d, 520, 556, 240, INK, IVORY, 0.83, 9)
fit_char(d, "兵", 520, 556, 238, IVORY)
img.save(f"{OUT}/B_book.png")

names = ["A_piece", "B_book", "D_steps"]
tile = 512
sheet = Image.new("RGB", (tile * 3, tile), (255, 255, 255))
mask = Image.new("L", (tile, tile), 0)
ImageDraw.Draw(mask).rounded_rectangle([0, 0, tile - 1, tile - 1], radius=110, fill=255)
for i, n in enumerate(names):
    im = Image.open(f"{OUT}/{n}.png").resize((tile, tile), Image.LANCZOS)
    sheet.paste(im, (i * tile, 0), mask)
sheet.save("/workspace/icon-options.png")
print("ok")
