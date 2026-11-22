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


# C 墨底：两本棋书叠放 + 红子
img, d = canvas(INK)
d.rounded_rectangle([146, 806, 878, 908], radius=14, fill=IVORY)
d.line([196, 830, 196, 884], fill=PAPER, width=10)
d.line([196, 857, 828, 857], fill=PAPER, width=6)
d.rounded_rectangle([210, 704, 814, 806], radius=14, fill=IVORY)
d.line([258, 728, 258, 782], fill=PAPER, width=10)
d.line([258, 755, 766, 755], fill=PAPER, width=6)
piece(d, 512, 452, 226, RED, IVORY, 0.82, 10)
fit_char(d, "兵", 512, 452, 224, IVORY)
img.save(f"{OUT}/C_book_stack.png")

names = ["A_piece", "B_book", "C_book_stack", "D_steps"]
tile = S // 2
sheet = Image.new("RGB", (S, S), (255, 255, 255))
mask = Image.new("L", (tile, tile), 0)
ImageDraw.Draw(mask).rounded_rectangle([0, 0, tile - 1, tile - 1], radius=110, fill=255)
for i, n in enumerate(names):
    im = Image.open(f"{OUT}/{n}.png").resize((tile, tile), Image.LANCZOS)
    sheet.paste(im, ((i % 2) * tile, (i // 2) * tile), mask)
sheet.save("/workspace/icon-options.png")
print("ok")
